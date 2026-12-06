package app.shadowfight.patches.shared

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.ResourcePatchContext
import kotlin.io.readBytes
import kotlin.io.writeBytes

/**
 * One in-place edit of a native library.
 *
 * Shadow Fight 2 is Unity **IL2CPP**: everything this patch touches lives inside
 * `lib/<abi>/libil2cpp.so` (71.6 MB on arm64-v8a, 61.1 MB on armeabi-v7a), so a 4-byte word is
 * worthless as a locator. Every site therefore carries the surrounding instruction window and
 * the engine requires that window to occur **exactly once in the whole file**: 0 hits means the
 * app build moved, >1 means the window is ambiguous, and both abort before a single byte is
 * written.
 *
 * @property label human-readable site description, echoed into logs and exceptions.
 * @property verifyHex file bytes expected at the site (byte order as they appear in the `.so`
 *   on disk).
 * @property replacementHex bytes written at the site; must fit inside [verifyHex] so every
 *   byte that can be touched is covered by the uniqueness proof.
 */
internal class NativeSite(
    val label: String,
    val verifyHex: String,
    replacementHex: String,
) {
    val verifyBytes: ByteArray = hexBytes(verifyHex)
    val replacementBytes: ByteArray = hexBytes(replacementHex)

    init {
        require(verifyBytes.isNotEmpty()) { "$label: empty verify pattern" }
        require(replacementBytes.isNotEmpty()) { "$label: empty replacement" }
        require(replacementBytes.size <= verifyBytes.size) {
            "$label: replacement is ${replacementBytes.size} B but the verify window is " +
                "${verifyBytes.size} B — the write would escape the uniqueness proof"
        }
    }
}

/**
 * Applies per-ABI [NativeSite]s to every library that actually ships in the APK.
 *
 * Morphe Manager's "app optimization" strips the APK down to the device's ABI before the
 * patches run (the log line is `Stripping libs (keeping architectures arm64-v8a)`), so a
 * dual-ABI patch can legitimately be handed an APK that only contains `arm64-v8a` (or only
 * `armeabi-v7a`). A missing ABI is therefore a **skip**, not a failure — the present ABI is
 * patched normally. Patching only aborts when *none* of the supplied libraries exists, which
 * means the input really was a lib-less base-only APK and the patch would silently do
 * nothing.
 *
 * Resolve-then-write per library: every site is located and uniqueness-checked first, then
 * all replacements are written in place. A mismatch therefore aborts with zero bytes written
 * to that library instead of leaving a half-patched one behind.
 *
 * @param libs APK asset path (e.g. `lib/arm64-v8a/libil2cpp.so`) → sites to apply there.
 */
internal fun ResourcePatchContext.applyNativeSites(
    patchName: String,
    libs: Map<String, List<NativeSite>>,
) {
    require(libs.isNotEmpty()) { "$patchName: no native libraries supplied" }

    var patchedLibs = 0
    val skippedAbis = mutableListOf<String>()

    for ((libPath, sites) in libs) {
        require(sites.isNotEmpty()) { "$patchName: $libPath has no native sites" }

        val abi = libPath.split('/').getOrNull(1) ?: libPath
        val lib = runCatching { get(libPath, true) }.getOrNull()
        if (lib == null || !lib.exists() || !lib.isFile) {
            skippedAbis += abi
            println(
                "$patchName: $libPath is not in the APK — skipping $abi " +
                    "(ABI not shipped, e.g. stripped by Morphe Manager's optimization).",
            )
            continue
        }

        applySitesToLib("$patchName [$abi]", libPath, lib, sites)
        patchedLibs++
    }

    if (patchedLibs == 0) {
        throw PatchException(
            "$patchName: none of ${libs.keys.joinToString()} is present in the APK — nothing " +
                "was patched. Feed the full Shadow Fight 2 2.46.0 .apkm (base + " +
                "config.arm64_v8a + config.armeabi_v7a), not a lib-less base-only APK.",
        )
    }

    if (skippedAbis.isNotEmpty()) {
        println(
            "$patchName: patched $patchedLibs of ${libs.size} native libraries; " +
                "skipped ${skippedAbis.joinToString()} (not in this APK).",
        )
    }
}

private fun ResourcePatchContext.applySitesToLib(
    patchName: String,
    libPath: String,
    lib: java.io.File,
    sites: List<NativeSite>,
) {
    val bytes = lib.readBytes()
    println("$patchName: ${lib.name} is ${bytes.size} bytes; resolving ${sites.size} site(s).")

    val resolved = sites.map { site -> site to indexOfUnique(patchName, lib, bytes, site) }

    for ((site, offset) in resolved) {
        site.replacementBytes.copyInto(bytes, offset, 0, site.replacementBytes.size)
        println(
            "$patchName: ${site.label} @ file 0x${offset.toString(16)} — " +
                "wrote ${site.replacementBytes.size} B over a ${site.verifyBytes.size} B " +
                "uniquely-verified window.",
        )
    }

    lib.writeBytes(bytes)
    check(lib.length() == bytes.size.toLong()) {
        "$patchName: ${lib.name} length changed during patching ($libPath) — the edit must " +
            "be in place."
    }
}

/** Returns the single offset of [site]'s verify window, or throws. */
private fun indexOfUnique(
    patchName: String,
    lib: java.io.File,
    haystack: ByteArray,
    site: NativeSite,
): Int {
    var first = -1
    var hits = 0
    val last = haystack.size - site.verifyBytes.size
    var i = 0
    while (i <= last) {
        if (haystack[i] == site.verifyBytes[0] && regionMatches(haystack, i, site.verifyBytes)) {
            hits++
            if (first < 0) first = i
            if (hits > 1) break
        }
        i++
    }

    if (hits != 1) {
        throw PatchException(
            "$patchName: ${site.label} — verify window ${site.verifyHex} occurs " +
                "$hits time(s) in ${lib.name} (${haystack.size} bytes); exactly 1 is required. " +
                "0 hits means this build is not Shadow Fight 2 2.46.0 (or the wrong ABI is being " +
                "patched), >1 means the window is ambiguous — refusing to patch.",
        )
    }
    return first
}

private fun regionMatches(buffer: ByteArray, offset: Int, needle: ByteArray): Boolean {
    for (k in needle.indices) {
        if (buffer[offset + k] != needle[k]) return false
    }
    return true
}

/** Parses a plain hex string (no separators, optional `0x`) into bytes. */
internal fun hexBytes(hex: String): ByteArray {
    val clean = hex.removePrefix("0x").replace(" ", "").replace("\n", "").replace("\t", "")
    require(clean.length % 2 == 0) { "hex string must have an even length: '$hex'" }
    return ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
