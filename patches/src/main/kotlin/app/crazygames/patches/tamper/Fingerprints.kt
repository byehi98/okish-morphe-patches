package app.crazygames.patches.tamper

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags

// ── Installer-name tamper check (CrazyGames 1.8.1) ───────────────────────────
// CrazyGamesApplication.onCreate() silently kills the process when it was
// installed by a known patching tool. Verified by installing the Morphe Manager
// build on Android 17:
//
//   ApplicationExitInfo: reason=2 (SIGNALED) subreason=0 (UNKNOWN) status=9
//   logcat:              I Process : Sending signal. PID: <pid> SIG: 9
//
// No Java exception and no ANR — the app SIGKILLs itself.
//
// smali: smali/com/crazygames/crazygamesapp/CrazyGamesApplication.smali
//   .method public final onCreate()V
//     sget-object v0, Lj30;->a                          ← blacklist Set
//     invoke-static {p0}, Lv96;->o(Landroid/content/Context;)Ljava/lang/String;
//                                                       ← installer package,
//                                                         InstallSourceInfo /
//                                                         getInstallerPackageName
//     if-nez v0, :cond_1                                ← null installer (adb) → skip
//     const-string v1, "SHA-256"
//     invoke-static {v1}, MessageDigest;->getInstance
//     const-string v3, "ddf3401cac0d92a767306e43ec35eaeb"   ← salt
//     invoke-virtual {v3, v0}, String;->concat(String;)String
//     ... MessageDigest.digest(utf8) → Lmu;->Y hex encode ...
//     sget-object v1, Lj30;->a
//     invoke-interface {v1, v0}, Ljava/util/Set;->contains(Ljava/lang/Object;)Z
//     move-result v0
//   :goto_1
//     if-eqz v0, :cond_3            ← contained → kill path, NOT normal startup
//     ... ActivityManager.getAppTasks() → finishAndRemoveTask() ...
//     const-string p0, "37775f187919783f7b4007"   ← obfuscated "killProcess"
//     invoke-static {p0}, Lfa7;->h → Class.getMethod → Method.invoke
//     :cond_3
//     ... normal startup (Adjust, Capacitor, Suprsend) continues ...
//
// L j30.<clinit> has the same one-element blacklist as 1.7.14:
//   "b5a5c4ad73b440e70092cb6b9aa91e183423ccf4a6a15d3585aa8d36feef4632"
// which is exactly
//   sha256("ddf3401cac0d92a767306e43ec35eaeb" + "app.morphe.manager")
// Only Morphe Manager installs are blacklisted today; adb/morphe-cli installs
// have a null installer and skip the check, which is why the same APK
// "works from CLI, crashes from Manager".
//
// MATCH STRATEGY — 1.8.1 changed the shape of the check:
//   * the installer lookup moved into the obfuscated helper Lv96;->o, so the
//     old `PackageManager.getInstallerPackageName` methodCall anchor is gone;
//   * Process.killProcess is now called reflectively (decode "37775f1879..." →
//     "killProcess"), so the old `Process.killProcess` methodCall anchor is gone;
//   * the blacklist Set moved from Lrr; to Lj30; (both one-element, hash above).
// The two literals below are the stable anchors: the app-authored salt (unique
// across all DEXes, used only in this method) and the SHA-256 algorithm name
// that precedes it. definingClass/name/returnType/accessFlags pin the method.
// Filter list is in EXACT instruction order — "SHA-256" (line 31) comes before
// the salt (line 37).
internal object InstallerTamperFingerprint : Fingerprint(
    definingClass = "Lcom/crazygames/crazygamesapp/CrazyGamesApplication;",
    name = "onCreate",
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    filters = listOf(
        string("SHA-256"),
        string("ddf3401cac0d92a767306e43ec35eaeb"),
    ),
)

// ── Capacitor Utilities.getInstallSource() (live portal blacklist) ───────────
// The current live portal performs the same installer blacklist check in JS, but
// without setting `window.__cgForceUpdateNeeded` / dispatching
// `cg_force_update_needed`. Instead it renders the ForceUpdateScreen directly
// from React state:
//
//   let [info, blacklisted] = await Promise.all([
//     App.getInfo(),
//     (async () => hashMatches((await Utilities.getInstallSource()).source))()
//   ]);
//   blacklisted || !isVersionAtLeast(info.version, "1.7.3")
//     ? renderUpdateScreen()
//     : renderApp();
//
// adb-installed builds have no installer source, so the hash check returns
// false. Morphe Manager installs return `source = "app.morphe.manager"`, whose
// sha256(salt + source) is the blacklist entry, so the app shows "Time to
// update" even after the native onCreate check and the document-start shim are
// patched.
//
// Natively this is implemented in the (unobfuscated) Capacitor plugin
// `com.crazygames.capacitor.utilities.UtilitiesPlugin.getInstallSource`, which
// calls an obfuscated helper for the installer package and puts it into the
// JSON field `source`. Patching the move-result of that helper call to null
// makes the JSON omit `source`, exactly matching an adb install.
//
// smali: smali_classes2/com/crazygames/capacitor/utilities/UtilitiesPlugin.smali
internal object UtilitiesInstallSourceFingerprint : Fingerprint(
    definingClass = "Lcom/crazygames/capacitor/utilities/UtilitiesPlugin;",
    name = "getInstallSource",
    returnType = "V",
    parameters = listOf("Ln73;"),
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    filters = listOf(
        string("source"),
        string("signingCertificateSha256"),
        string("Unable to read the install source"),
    ),
)
