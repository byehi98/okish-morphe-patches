package app.headsoccer.patches.shared

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.ResourcePatchContext
import java.io.File
import java.io.RandomAccessFile

/**
 * One guarded native edit inside a shipped `libil2cpp.so`.
 *
 * `verifyHex` and `replacementHex` are **independent axes**: the verify window is
 * how the anchor is *proven unique*, the replacement is how many bytes actually
 * change. The only relationship enforced is that the replacement fits inside the
 * verified window, so every byte that can be touched is covered by the uniqueness
 * proof. When a site sits in the middle of the window, the replacement simply
 * repeats the unchanged surrounding bytes verbatim and swaps only the edited
 * instruction(s) — the write always starts at [fileOffset] (the window start).
 *
 * @property label human-readable site description, echoed into logs and exceptions.
 * @property rva virtual address in the shipped lib (what disassembly shows).
 * @property fileOffset exact on-disk offset (arm64: `rva - 0x4000`; armv7: `rva`).
 * @property verifyHex original bytes at [fileOffset]; must occur exactly once in the lib.
 * @property replacementHex bytes written at [fileOffset].
 */
internal class NativeAnchor(
    val label: String,
    val rva: Long,
    val fileOffset: Long,
    verifyHex: String,
    replacementHex: String,
) {
    val verifyBytes: ByteArray = hexToBytes(verifyHex)
    val replacementBytes: ByteArray = hexToBytes(replacementHex)

    init {
        require(verifyBytes.isNotEmpty()) { "$label: empty verifyHex" }
        require(replacementBytes.isNotEmpty()) { "$label: empty replacementHex" }
        require(replacementBytes.size <= verifyBytes.size) {
            "$label: replacement is ${replacementBytes.size} B but the verify window is " +
                "${verifyBytes.size} B — the write would escape the uniqueness proof"
        }
    }
}

/** One ABI's worth of edits — every anchor is validated before any is written. */
internal class AbiEdits(
    val abi: String,
    val anchors: List<NativeAnchor>,
)

/** The `libil2cpp.so` per-ABI entry inside the APK. */
private const val LIBIL2CPP = "libil2cpp.so"

/** Streaming granularity for the whole-file uniqueness scan (plus needle overlap). */
private const val SCAN_CHUNK = 1 shl 20

/**
 * ============================================================================
 * WHAT THIS EDITS, AND WHY A `rawResourcePatch` IS THE ONLY WAY
 * ============================================================================
 * Head Soccer 8.0.4 (versionCode 414) is a **complete engine rewrite**: 7.x was
 * cocos2d-x with the game logic split between `classes*.dex` and `libgame.so`;
 * 8.0 is Unity **6000.6.7f1 / IL2CPP** (`6000.6.7f1;IL2CPP;Release`), so there is
 * no gameplay Java left to fingerprint at all. The DEX of 8.0 carries only three
 * app-owned classes (`com.dnddream.hs.HSGpgsCloud`, `HSQuitGuard` and `share.R`);
 * every shop, ad and collab routine is C# compiled to native ARM inside
 * `lib/<abi>/libil2cpp.so` (8.0.4 arm64-v8a **88,811,968 B**, armeabi-v7a
 * **79,706,484 B**; the metadata is v108, `0xFAB11BAF`).
 *
 * A `bytecodePatch` cannot touch that: its context is `BytecodePatchContext`, and
 * the file API (`get(path, uncompress)`) exists only on `ResourcePatchContext`.
 * A `rawResourcePatch` sitting anywhere in the graph forces
 * `ResourceMode.RAW_ONLY`, which is what makes the raw-extracted
 * `root/lib/<abi>/libil2cpp.so` exist on disk and be resolvable via `get(...)`.
 *
 * ============================================================================
 * WHY NOT A RUNTIME COMPANION `.so`
 * ============================================================================
 * The shipped lib's `.text` is plaintext on disk and standard-stripped, and
 * **8.0 ships no anti-tamper**: no `libpairipcore.so`, no `com.pairip` DEX
 * classes, no signature/self-hash check, no Play Integrity, no root/emulator/
 * Frida detection, no packer. The bundle is re-signed as one unit and that is
 * sufficient. A static in-place edit therefore needs no NDK build, no
 * `System.loadLibrary` trigger, no `mprotect` dance and no icache flush, and it
 * cannot race Unity's native init because it happens before the lib is ever
 * mapped.
 *
 * ============================================================================
 * RVA → FILE OFFSET (re-derived with the ELF program headers, not assumed)
 * ============================================================================
 * ```
 * arm64-v8a  LOAD(1) off 0x0000000  vaddr 0x0000000     R
 *            LOAD(2) off 0x19c4a80  vaddr 0x19c8a80     R E   <-- executable
 *            LOAD(3) off 0x4ee19f0  vaddr 0x4ee99f0     RW
 *            LOAD(4) off 0x519af90  vaddr 0x51a6f90     RW
 *      =>  fileOffset = RVA - 0x4000
 *
 * armeabi-v7a LOAD(1) off 0x0000000  vaddr 0x0000000     R E   <-- single R E
 *             LOAD(2) off 0x49172c0  vaddr 0x491b2c0     RW
 *             LOAD(3) off 0x4a73ec8  vaddr 0x4a7bec8     RW
 *      =>  fileOffset = RVA  (delta 0)
 * ```
 * The arm64 `+0x4000` exists because IL2CPP's executable LOAD segment starts at
 * file offset `0x19c4a80` but at virtual address `0x19c8a80` — the linker
 * inserted a 16 KiB alignment gap, so every arm64 address is 0x4000 lower on
 * disk than in memory. The armv7 build has a **single** `R E` LOAD at offset 0 /
 * vaddr 0, so its delta is **0**. The armv7 lib is A32, not Thumb.
 *
 * ============================================================================
 * WHY A 32/40-BYTE VERIFY WINDOW WITH A WHOLE-FILE UNIQUENESS CHECK
 * ============================================================================
 * The standard IL2CPP prologue is catastrophically ambiguous. Measured on this
 * 8.0 armv7 lib, for example, the first **32 bytes** of `CheckHeadBoxing` and
 * `CheckBoomTank` are *identical* (3 hits), so a 32-byte window at either site
 * would have two equally valid candidates. Every anchor below therefore carries
 * a window that was measured to occur **exactly once in the entire `.so`**, and
 * the engine re-checks that at patch time: 0 hits means the offset is wrong,
 * >1 means the window is ambiguous, and both abort the patch. `CheckHeadBoxing`
 * and `CheckBoomTank` on armv7 use **40-byte** windows precisely because 36 is
 * the first size at which they become unique.
 *
 * **Replacement length is an INDEPENDENT axis from verify length.** Several
 * edits write fewer bytes than they verify (e.g. the back-end dispatch sites:
 * 16 B written, 32 B verified). [NativeAnchor] models `verifyHex` and
 * `replacementHex` as separate fields and asserts only that the replacement
 * *fits inside* the verified window, so the uniqueness guarantee covers every
 * byte that can be touched.
 *
 * ============================================================================
 * TWO-PHASE RESOLVE-THEN-WRITE (never leave the lib half-patched)
 * ============================================================================
 * [applyNativeEdits] resolves and writes per ABI, and each ABI's edits run in two
 * phases over a single open `RandomAccessFile`:
 *  1. **RESOLVE** — for *every* anchor: bounds-check the window against the file
 *     length, read the window at the offset and compare it byte-for-byte with
 *     `verifyHex`, then stream the **whole file** and count occurrences of
 *     `verifyHex`. Nothing is written.
 *  2. **WRITE** — reached only if phase 1 passed for *all* of that ABI's anchors;
 *     seek and write `replacementHex` in place, then re-assert the file length.
 * Any failure in phase 1 throws [PatchException] naming the ABI, the RVA, the
 * file offset, the expected vs found window hex and the whole-file hit count —
 * so a moved/changed app build fails loudly with **zero bytes written** and
 * never leaves the lib half-patched.
 *
 * Only small byte ranges are ever read and written; the uniqueness scan streams
 * the lib through a 1 MiB + overlap buffer instead of slurping 88 MB into the
 * heap.
 *
 * ============================================================================
 * ABI HANDLING
 * ============================================================================
 * `get("lib/<abi>/libil2cpp.so", true)` resolves inside the RAW_ONLY working dir
 * of the **merged** APK (morphe-cli merges the 8.0 `.apks` bundle —
 * `base.apk` + `split_UnityDataAssetPack` + `split_config.arm64_v8a` +
 * `split_config.armeabi_v7a` — into one APK first, so both libs are present as
 * ordinary `lib/` entries and the entry-listing API cannot be used reliably).
 * Resolve the known path directly; never enumerate `lib/`.
 *
 * An ABI whose lib is simply absent from the APK is skipped with a log line
 * rather than failing the run: `morphe-cli --striplibs arm64-v8a` legitimately
 * removes the unpatched armv7 lib, and there is nothing to patch for an ABI
 * that is not shipped. If *no* targeted ABI is present at all, that is an error
 * and throws.
 *
 * ============================================================================
 * IN-PLACE EDIT ⇒ SAFE ROUND-TRIP
 * ============================================================================
 * Every edit is in place and same-length, so a lib's length never changes. On
 * encode, `detectFileChanges()` re-snapshots the extracted root tree
 * (lastModified + length); our write bumps the mtime, so the file lands in
 * `modifiedBinaryResources`, `getOtherResourceFiles(RAW_ONLY)` returns it, and
 * `ApkUtils.applyTo` overlays it into `rebuilt.apk`, which is then re-signed.
 * DEFLATE re-compression is applied to the edited bytes and the round-trip is
 * byte-lossless for lib content.
 *
 * Because the three 8.0 patches touch **disjoint** offsets of the same file, all
 * can be enabled together in any order.
 *
 * ============================================================================
 * DO NOT — packaging rules this patch set must never violate
 * ============================================================================
 * 1. **NEVER bump `versionCode` (414).** The 8.0.4 bundle's split names and the
 *    off-store install state are tied to it; there is no OBB to rename and the
 *    patches do not need a new code.
 * 2. **NEVER touch `assets/bin/Data/Managed/Metadata/global-metadata.dat`**
 *    (16,669,222 B, magic `0xFAB11BAF`, version 108). Every RVA in these patches
 *    depends on it surviving the round-trip byte-identical.
 * 3. Do not delete or replace `libunity.so`, `libmain.so` or the (vestigial)
 *    `libgame.so`; only `libil2cpp.so` is edited.
 * 4. Do not add a `--striplibs` that drops an ABI you are patching.
 */
internal fun ResourcePatchContext.applyNativeEdits(
    patchName: String,
    targets: List<AbiEdits>,
) {
    var patchedAbis = 0
    for (target in targets) {
        val path = "lib/${target.abi}/$LIBIL2CPP"
        val lib = runCatching { get(path, true) }.getOrNull()?.takeIf { it.isFile }
        if (lib == null) {
            println(
                "$patchName: $path is not present in this APK — skipping the " +
                    "${target.abi} edits (ABI absent or stripped; nothing to patch for it).",
            )
            continue
        }
        applyEditsTo(patchName, lib, target.abi, target.anchors)
        patchedAbis++
    }
    if (patchedAbis == 0) {
        throw PatchException(
            "$patchName: none of the targeted ABIs " +
                "(${targets.joinToString(", ") { it.abi }}) carries a $LIBIL2CPP in this " +
                "APK — nothing was patched. Unsupported app build?",
        )
    }
}

/**
 * Two-phase (resolve-then-write) application of every [anchor] in one [lib].
 *
 * @param patchName patch name, used as the prefix of every log/exception message.
 * @param lib extracted `libil2cpp.so` on disk (opened `"rw"`, same length after).
 * @param abi ABI label (`arm64-v8a` / `armeabi-v7a`) for messages.
 * @param anchors every edit to apply to this ABI — all are validated first.
 * @throws PatchException on a bounds violation, a window mismatch, or a whole-file
 *   hit count that is not exactly 1. Nothing is written in that case.
 */
private fun applyEditsTo(
    patchName: String,
    lib: File,
    abi: String,
    anchors: List<NativeAnchor>,
) {
    require(anchors.isNotEmpty()) { "$patchName ($abi): no anchors supplied" }
    RandomAccessFile(lib, "rw").use { raf ->
        val size = raf.length()
        println(
            "$patchName ($abi): ${lib.name} is $size bytes; resolving " +
                "${anchors.size} edit(s) before writing any.",
        )

        // ── PHASE 1 — resolve + validate ALL anchors, write NOTHING ─────────────
        for (anchor in anchors) {
            val end = anchor.fileOffset + anchor.verifyBytes.size
            if (anchor.fileOffset < 0 || end > size) {
                throw PatchException(
                    "$patchName ($abi): ${anchor.label} — verify window " +
                        "0x${anchor.fileOffset.toString(16)}..0x${end.toString(16)} " +
                        "(${anchor.verifyBytes.size} B) is outside ${lib.name} " +
                        "(size=$size). Wrong file offset for this build?",
                )
            }
            val actual = readAt(raf, anchor.fileOffset, anchor.verifyBytes.size)
            if (!actual.contentEquals(anchor.verifyBytes)) {
                throw PatchException(
                    "$patchName ($abi): ${anchor.label} — verify window mismatch at " +
                        "RVA 0x${anchor.rva.toString(16)} (file " +
                        "0x${anchor.fileOffset.toString(16)}): expected " +
                        "${toHex(anchor.verifyBytes)} but found ${toHex(actual)}. " +
                        "libil2cpp.so layout changed — unsupported app version?",
                )
            }
            val hits = countOccurrences(raf, anchor.verifyBytes)
            if (hits != 1) {
                throw PatchException(
                    "$patchName ($abi): ${anchor.label} — verify window " +
                        "${toHex(anchor.verifyBytes)} at RVA " +
                        "0x${anchor.rva.toString(16)} (file " +
                        "0x${anchor.fileOffset.toString(16)}) occurs $hits time(s) in " +
                        "${lib.name} ($size bytes); exactly 1 is required. A 0-hit window " +
                        "means the offset is wrong, >1 means the window is ambiguous — " +
                        "refusing to patch.",
                )
            }
        }

        // ── PHASE 2 — all anchors validated, so the write cannot half-apply ─────
        for (anchor in anchors) {
            raf.seek(anchor.fileOffset)
            raf.write(anchor.replacementBytes)
            println(
                "$patchName ($abi): RVA 0x${anchor.rva.toString(16)} (file " +
                    "0x${anchor.fileOffset.toString(16)}): wrote " +
                    "${toHex(anchor.replacementBytes)} over ${anchor.verifyBytes.size} " +
                    "uniquely-verified bytes — ${anchor.label}",
            )
        }
        check(raf.length() == size) {
            "$patchName ($abi): ${lib.name} length changed during patching " +
                "($size -> ${raf.length()}) — the edit must be in place"
        }
    }
}

/** Reads exactly [length] bytes at [offset]. */
private fun readAt(raf: RandomAccessFile, offset: Long, length: Int): ByteArray {
    val out = ByteArray(length)
    raf.seek(offset)
    raf.readFully(out)
    return out
}

/**
 * Counts occurrences of [needle] in the **entire** file, streaming through a
 * [SCAN_CHUNK] buffer with a `needle.size - 1` byte carry so matches spanning a
 * chunk boundary are still found. The lib is never loaded into memory whole.
 */
private fun countOccurrences(raf: RandomAccessFile, needle: ByteArray): Int {
    val overlap = needle.size - 1
    val size = raf.length()
    val buffer = ByteArray(SCAN_CHUNK + overlap)
    val first = needle[0]
    var count = 0
    var carry = 0
    var position = 0L
    while (position < size) {
        raf.seek(position)
        val read = minOf(SCAN_CHUNK.toLong(), size - position).toInt()
        raf.readFully(buffer, carry, read)
        val valid = carry + read
        var i = 0
        while (i <= valid - needle.size) {
            if (buffer[i] == first && regionMatches(buffer, i, needle)) {
                count++
                i += needle.size
            } else {
                i++
            }
        }
        carry = minOf(overlap, valid)
        if (carry > 0) System.arraycopy(buffer, valid - carry, buffer, 0, carry)
        position += read
    }
    return count
}

/** True when [needle] equals [buffer] starting at [offset]. */
private fun regionMatches(buffer: ByteArray, offset: Int, needle: ByteArray): Boolean {
    for (k in needle.indices) {
        if (buffer[offset + k] != needle[k]) return false
    }
    return true
}

/** Parses a plain hex string (no separators, no `0x`) into bytes. */
internal fun hexToBytes(hex: String): ByteArray {
    require(hex.length % 2 == 0) { "hex string must have an even length: '$hex'" }
    return ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

/** "xx xx xx …" formatter for mismatch messages. */
internal fun toHex(bytes: ByteArray): String =
    bytes.joinToString(" ") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
