package app.morphe.extension.swiftbackup;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Local replacement for Swift Backup's Firebase Realtime Database backend.
 * Keeps the whole tree in memory and mirrors it to a JSON file in the app's files dir.
 * The file is also synced to the root folder of the connected cloud (next to the backups),
 * so the backup list survives a reinstall and is visible to other devices using the same share.
 * Called from smali injected by the "Swift Backup Local Cloud Metadata" patch.
 */
@SuppressWarnings({"unchecked", "rawtypes", "unused"})
public final class LocalDb {
    private static final String TAG = "MorpheLocalDb";
    private static final boolean DEBUG = false;
    private static final String FILE_NAME = "morphe_local_db.json";
    private static final String FALLBACK_DIR = "/data/data/org.swiftapps.swiftbackup/files";

    private static final String STATE_FILE_NAME = "morphe_local_db.state";
    private static final long SYNC_INTERVAL_SECONDS = 20;
    private static final long PULL_INTERVAL_MS = 5 * 60 * 1000;

    private static Map<String, Object> root;
    private static File file;

    // Cloud sync state. syncedRev is the remote revision the local tree was last reconciled with.
    private static long syncedRev;
    private static boolean dirty;
    private static long writeSeq;
    private static boolean stateLoaded;
    private static long lastPull;
    private static int writeLogCount;
    private static ScheduledExecutorService executor;

    // Obfuscated app objects, handed over by the patched code and only used reflectively.
    private static Object repo;
    private static Class<?> helper;
    private static String repoPostMethod;

    private LocalDb() {
    }

    /** Returns the whole tree (plain Maps/Lists/Strings/Longs/Doubles/Booleans). */
    public static synchronized Object load() {
        if (root != null) return root;
        root = new HashMap<>();
        try {
            File f = file();
            if (f.isFile()) {
                Object parsed = fromJson(new JSONObject(new String(readAll(f), "UTF-8")));
                if (parsed instanceof Map) root = (Map<String, Object>) parsed;
            }
            dbg("load: file=" + f + " exists=" + f.isFile() + " size=" + f.length() + " rootKeys=" + root.keySet());
        } catch (Throwable t) {
            log("load failed", t);
        }
        return root;
    }

    /**
     * Applies a put ("p") or merge ("m") at the given path.
     *
     * @return the complete value at the path after the write (null if nothing is left there).
     */
    public static synchronized Object write(String action, List path, Object data) {
        load();
        List<String> segments = new ArrayList<>();
        if (path != null) for (Object o : path) segments.add(String.valueOf(o));
        if (DEBUG && writeLogCount < 20) {
            writeLogCount++;
            dbg("write " + action + " " + segments);
        }
        try {
            if ("m".equals(action) && data instanceof Map) {
                for (Map.Entry<?, ?> e : ((Map<?, ?>) data).entrySet()) {
                    List<String> child = new ArrayList<>(segments);
                    for (String part : String.valueOf(e.getKey()).split("/")) {
                        if (!part.isEmpty()) child.add(part);
                    }
                    put(child, e.getValue());
                }
            } else {
                put(segments, data);
            }
            save();
            loadState();
            writeSeq++;
            if (!dirty) {
                dirty = true;
                saveState();
            }
        } catch (Throwable t) {
            log("write failed", t);
        }
        return get(segments);
    }

    /**
     * Returns the node at the given path (plain Maps/Lists/scalars) or null.
     * Used by the local account export. Never throws.
     */
    public static synchronized Object node(String... path) {
        try {
            load();
            Object node = root;
            for (String key : path) {
                if (key == null || key.isEmpty()) continue;
                if (!(node instanceof Map)) return null;
                node = ((Map<?, ?>) node).get(key);
            }
            return node;
        } catch (Throwable t) {
            log("node failed", t);
            return null;
        }
    }

    /**
     * Merges slash-separated paths into the tree, persists it and pushes it back into the database
     * client. Used by the local account import. Child paths are applied with {@link #put}, so server
     * value placeholders are resolved as usual.
     */
    public static synchronized void importNodes(Map<String, Object> bySlashPath) throws Exception {
        if (bySlashPath == null || bySlashPath.isEmpty()) return;
        load();
        for (Map.Entry<String, Object> entry : bySlashPath.entrySet()) {
            List<String> segments = new ArrayList<>();
            for (String part : String.valueOf(entry.getKey()).split("/")) {
                if (!part.isEmpty()) segments.add(part);
            }
            put(segments, entry.getValue());
        }
        save();
        loadState();
        writeSeq++;
        dirty = true;
        saveState();
        if (repo != null) reseed();
    }

    /** Serialises a plain tree/scalar (as returned by {@link #node} or {@link #parseJson}). */
    public static String toJsonString(Object value) throws Exception {
        Object json = toJson(value);
        return json instanceof JSONObject || json instanceof JSONArray
                ? json.toString()
                : String.valueOf(json);
    }

    /** Parses JSON into the plain Map/List/scalar tree used by the database. */
    public static Object parseJson(String json) throws Exception {
        return fromJson(new JSONObject(json));
    }

    /** The app's files dir, or null when it cannot be resolved. Never throws. */
    public static File filesDir() {
        try {
            return file().getParentFile();
        } catch (Throwable t) {
            log("filesDir failed", t);
            return null;
        }
    }

    /** Scratch file for cloud sync transfers that need a real file (Mega). */
    public static File syncTempFile() throws Exception {
        return new File(file().getParentFile(), FILE_NAME + ".sync.tmp");
    }

    /**
     * Called once the database client is set up.
     *
     * @param repo           the Firebase Repo.
     * @param helper         class holding the injected static helpers
     *                       (morpheLocalDbSeed, morpheCloudDownload, morpheCloudUpload).
     * @param repoPostMethod name of the Repo method that posts a Runnable to its run loop.
     */
    public static synchronized void attach(Object repo, Class<?> helper, String repoPostMethod) {
        LocalDb.repo = repo;
        LocalDb.helper = helper;
        LocalDb.repoPostMethod = repoPostMethod;
        dbg("attach: repo=" + (repo == null ? "null" : repo.getClass().getName())
                + " helper=" + (helper == null ? "null" : helper.getName())
                + " post=" + repoPostMethod);
        if (executor == null) {
            executor = Executors.newSingleThreadScheduledExecutor();
            executor.scheduleWithFixedDelay(new Runnable() {
                @Override
                public void run() {
                    try {
                        sync();
                    } catch (Throwable t) {
                        log("sync failed", t);
                    }
                }
            }, 5, SYNC_INTERVAL_SECONDS, TimeUnit.SECONDS);
        }
    }

    /** Reconciles the local tree with the copy stored on the connected cloud. */
    private static void sync() throws Exception {
        long now = System.currentTimeMillis();
        synchronized (LocalDb.class) {
            load();
            loadState();
            if (!dirty && lastPull != 0 && now - lastPull < PULL_INTERVAL_MS) return;
        }
        // null: no usable cloud client. Empty: connected, but no remote copy yet.
        Object client = null;
        Object path = null;
        try {
            Method mc = helper.getMethod("morpheCloudClient");
            dbg("sync: helper method=" + mc + " decl=" + mc.getDeclaringClass().getName());
            client = mc.invoke(null);
            if (client != null) {
                for (Method m : helper.getMethods()) {
                    if (m.getName().equals("morpheCloudPath") && m.getParameterTypes().length == 1) {
                        path = m.invoke(null, client);
                        break;
                    }
                }
            }
        } catch (Throwable t) {
            dbg("sync: probe failed " + t);
        }
        dbg("sync: client=" + (client == null ? "null" : client.getClass().getName())
                + " path=" + path
                + " dirty=" + dirty + " syncedRev=" + syncedRev
                + " rootKeys=" + (root == null ? "null" : root.keySet().toString()));
        byte[] remote = (byte[]) helper.getMethod("morpheCloudDownload").invoke(null);
        if (remote == null) {
            dbg("sync: download=null (no client or failed)");
            return;
        }
        dbg("sync: download=" + remote.length + " bytes");
        long remoteRev = 0;
        Map<String, Object> remoteData = null;
        if (remote.length > 0) {
            JSONObject o = new JSONObject(new String(remote, "UTF-8"));
            remoteRev = o.optLong("rev", 0);
            Object data = fromJson(o.optJSONObject("data"));
            if (data instanceof Map) remoteData = (Map<String, Object>) data;
        }

        boolean adopted = false;
        byte[] upload = null;
        long uploadSeq;
        synchronized (LocalDb.class) {
            if (remoteData != null && remoteRev != syncedRev) {
                // Another device (or a previous install) changed the remote copy.
                // Unsynced local entries win; everything else comes from the remote.
                root = root.isEmpty() ? remoteData : (Map<String, Object>) merge(remoteData, root);
                syncedRev = remoteRev;
                adopted = true;
                save();
                saveState();
            }
            uploadSeq = writeSeq;
            if (dirty || (remoteData == null && !root.isEmpty())) {
                JSONObject o = new JSONObject();
                o.put("rev", syncedRev + 1);
                o.put("data", toJson(root));
                upload = o.toString().getBytes("UTF-8");
            }
        }
        if (adopted) reseed();
        dbg("sync: adopted=" + adopted + " remoteRev=" + remoteRev + " upload="
                + (upload == null ? "none" : upload.length + " bytes"));
        if (upload != null) {
            Object ok = helper.getMethod("morpheCloudUpload", byte[].class).invoke(null, (Object) upload);
            dbg("sync: upload ok=" + ok);
            if (!Boolean.TRUE.equals(ok)) return;
            synchronized (LocalDb.class) {
                syncedRev++;
                if (writeSeq == uploadSeq) dirty = false;
                saveState();
            }
        }
        lastPull = now;
    }

    /** Pushes the current tree into the database client again, on its run loop. */
    private static void reseed() throws Exception {
        final Object repo = LocalDb.repo;
        dbg("reseed: repo=" + (repo == null ? "null" : repo.getClass().getName()) + " post=" + repoPostMethod);
        repo.getClass().getMethod(repoPostMethod, Runnable.class).invoke(repo, new Runnable() {
            @Override
            public void run() {
                try {
                    helper.getMethod("morpheLocalDbSeed", repo.getClass()).invoke(null, repo);
                } catch (Throwable t) {
                    log("reseed failed", t);
                }
            }
        });
    }

    private static Object merge(Object base, Object overlay) {
        if (!(base instanceof Map) || !(overlay instanceof Map)) return overlay;
        Map<String, Object> out = new HashMap<>((Map<String, Object>) base);
        for (Map.Entry<String, Object> e : ((Map<String, Object>) overlay).entrySet()) {
            Object existing = out.get(e.getKey());
            out.put(e.getKey(), existing == null ? e.getValue() : merge(existing, e.getValue()));
        }
        return out;
    }

    private static void loadState() {
        if (stateLoaded) return;
        stateLoaded = true;
        try {
            File f = new File(file().getParentFile(), STATE_FILE_NAME);
            if (f.isFile()) {
                JSONObject o = new JSONObject(new String(readAll(f), "UTF-8"));
                syncedRev = o.optLong("rev", 0);
                dirty = o.optBoolean("dirty", false);
            } else {
                // Tree from before syncing existed: push it on first contact.
                dirty = root != null && !root.isEmpty();
            }
        } catch (Throwable t) {
            log("loadState failed", t);
        }
    }

    private static void saveState() {
        try {
            JSONObject o = new JSONObject();
            o.put("rev", syncedRev);
            o.put("dirty", dirty);
            File f = new File(file().getParentFile(), STATE_FILE_NAME);
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(o.toString().getBytes("UTF-8"));
            }
        } catch (Throwable t) {
            log("saveState failed", t);
        }
    }

    private static byte[] readAll(File f) throws Exception {
        byte[] bytes = new byte[(int) f.length()];
        try (FileInputStream in = new FileInputStream(f)) {
            int off = 0;
            while (off < bytes.length) {
                int n = in.read(bytes, off, bytes.length - off);
                if (n < 0) break;
                off += n;
            }
        }
        return bytes;
    }

    private static void put(List<String> path, Object value) {
        value = resolve(value, get(path));
        if (path.isEmpty()) {
            root = value instanceof Map ? (Map<String, Object>) value : new HashMap<String, Object>();
            return;
        }
        root = (Map<String, Object>) set(root, path, 0, value);
        if (root == null) root = new HashMap<>();
    }

    /** Returns the node with the value applied, or null if the node became empty. */
    private static Object set(Object node, List<String> path, int index, Object value) {
        if (index == path.size()) return isEmpty(value) ? null : value;
        Map<String, Object> map = asMap(node);
        String key = path.get(index);
        Object child = set(map.get(key), path, index + 1, value);
        if (child == null) map.remove(key);
        else map.put(key, child);
        return map.isEmpty() ? null : map;
    }

    private static Object get(List<String> path) {
        Object node = root;
        for (String key : path) {
            if (node instanceof List) node = asMap(node);
            if (!(node instanceof Map)) return null;
            node = ((Map) node).get(key);
        }
        return node;
    }

    private static Map<String, Object> asMap(Object node) {
        if (node instanceof Map) return (Map<String, Object>) node;
        Map<String, Object> map = new HashMap<>();
        if (node instanceof List) {
            List list = (List) node;
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i) != null) map.put(String.valueOf(i), list.get(i));
            }
        }
        return map;
    }

    private static boolean isEmpty(Object value) {
        return value == null
                || (value instanceof Map && ((Map) value).isEmpty())
                || (value instanceof List && ((List) value).isEmpty());
    }

    /** Resolves server value placeholders and normalises number types. */
    private static Object resolve(Object value, Object existing) {
        if (value instanceof Map) {
            Map<?, ?> in = (Map<?, ?>) value;
            Object sv = in.get(".sv");
            if (sv != null) {
                if ("timestamp".equals(sv)) return System.currentTimeMillis();
                if (sv instanceof Map && ((Map) sv).get("increment") instanceof Number) {
                    Number delta = (Number) ((Map) sv).get("increment");
                    if (existing instanceof Number) {
                        Number current = (Number) existing;
                        if (current instanceof Double || delta instanceof Double) {
                            return current.doubleValue() + delta.doubleValue();
                        }
                        return current.longValue() + delta.longValue();
                    }
                    return delta instanceof Double ? (Object) delta : (Object) delta.longValue();
                }
            }
            Map existingMap = existing instanceof Map ? (Map) existing : null;
            Map<String, Object> out = new HashMap<>();
            for (Map.Entry<?, ?> e : in.entrySet()) {
                String key = String.valueOf(e.getKey());
                Object child = resolve(e.getValue(), existingMap == null ? null : existingMap.get(key));
                if (!isEmpty(child)) out.put(key, child);
            }
            return out;
        }
        if (value instanceof List) {
            List<Object> out = new ArrayList<>();
            for (Object o : (List) value) out.add(resolve(o, null));
            return out;
        }
        if (value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return ((Number) value).longValue();
        }
        if (value instanceof Float) return ((Number) value).doubleValue();
        return value;
    }

    private static void save() throws Exception {
        File f = file();
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(((JSONObject) toJson(root)).toString().getBytes("UTF-8"));
            out.getFD().sync();
        }
        if (!tmp.renameTo(f)) throw new IllegalStateException("rename failed: " + f);
    }

    private static Object toJson(Object value) throws Exception {
        if (value instanceof Map) {
            JSONObject o = new JSONObject();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                o.put(String.valueOf(e.getKey()), toJson(e.getValue()));
            }
            return o;
        }
        if (value instanceof List) {
            JSONArray a = new JSONArray();
            for (Object o : (List) value) a.put(o == null ? JSONObject.NULL : toJson(o));
            return a;
        }
        return value;
    }

    private static Object fromJson(Object value) throws Exception {
        if (value instanceof JSONObject) {
            JSONObject o = (JSONObject) value;
            Map<String, Object> map = new HashMap<>();
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String key = it.next();
                Object child = fromJson(o.get(key));
                if (child != null) map.put(key, child);
            }
            return map;
        }
        if (value instanceof JSONArray) {
            JSONArray a = (JSONArray) value;
            List<Object> list = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) list.add(fromJson(a.get(i)));
            return list;
        }
        if (value == null || value == JSONObject.NULL) return null;
        if (value instanceof Integer) return ((Integer) value).longValue();
        return value;
    }

    private static File file() throws Exception {
        if (file == null) {
            File dir;
            try {
                // No Context is reachable from the Firebase run loop, so ask the framework.
                Object app = Class.forName("android.app.ActivityThread")
                        .getMethod("currentApplication").invoke(null);
                dir = (File) app.getClass().getMethod("getFilesDir").invoke(app);
            } catch (Throwable t) {
                dir = new File(FALLBACK_DIR);
            }
            file = new File(dir, FILE_NAME);
        }
        return file;
    }

    private static void log(String message, Throwable t) {
        Log.e(TAG, message, t);
    }

    private static void dbg(String message) {
        if (DEBUG) Log.i(TAG, message);
    }

    /**
     * Wraps a PersistentConnection request callback so it can be posted to the Repo run loop.
     * The callback type is obfuscated, so it is invoked reflectively: (null, null) means success.
     */
    public static Runnable ack(final Object callback) {
        return new Runnable() {
            @Override
            public void run() {
                try {
                    for (Method m : callback.getClass().getMethods()) {
                        Class<?>[] p = m.getParameterTypes();
                        if (p.length == 2 && p[0] == String.class && p[1] == String.class
                                && m.getReturnType() == void.class) {
                            m.invoke(callback, null, null);
                            return;
                        }
                    }
                    log("ack: no callback method on " + callback.getClass(), null);
                } catch (Throwable t) {
                    log("ack failed", t);
                }
            }
        };
    }

    /** No-op implementation of the (obfuscated) ValueEventListener interface. */
    public static Object noopListener(Class<?> listenerInterface) {
        return Proxy.newProxyInstance(listenerInterface.getClassLoader(),
                new Class<?>[]{listenerInterface}, new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        switch (method.getName()) {
                            case "equals":
                                return proxy == args[0];
                            case "hashCode":
                                return System.identityHashCode(proxy);
                            case "toString":
                                return "MorpheLocalDbListener";
                            default:
                                return null;
                        }
                    }
                });
    }
}
