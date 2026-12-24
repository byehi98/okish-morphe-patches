package app.magictiles3.patches.security

import app.magictiles3.patches.shared.Constants.COMPATIBILITY_MAGICTILES3
import app.morphe.patcher.patch.rawResourcePatch
import app.morphe.patches.all.misc.hex.HexPatchBuilder
import app.morphe.patches.all.misc.hex.hexPatch

/**
 * Magic Tiles 3 13.124.006 — **signature-check bypass** (Amanotes native anti-tamper).
 *
 * Required for every other Magic Tiles 3 patch on a re-signed build. This is **not**
 * PairIP (the bundle ships no `libpairipcore.so` / `com.pairip.*`); it is Amanotes' own
 * check, bridged from the Java `com.example.androidsigcheck.SignatureValidation` class
 * (in `classes3.dex`) into IL2CPP:
 *
 *  - `CheckSignature.Process()` (never called directly; a single `b CheckSignature.Check`
 *    in IL2CPP, `void`) runs during loading.
 *  - `CheckSignature.Check()` calls `SignatureValidation.GetSignature()` /
 *    `Decrypt(byte[], byte[])` / `ComputeSignatureMD5()` and compares the result with the
 *    expected hash. On mismatch it logs cheat detection and — when the Firebase remote
 *    flag `ConfigManager.GameConfigsFrb + 0x231` is non-zero — calls
 *    `UnityEngine.Application.Quit()`.
 *
 * Stubbing `Check()` to return immediately neutralises the check for both the direct and
 * the `Process()` path, so no `Application.Quit()` fires on a re-signed / sideloaded APK.
 *
 * ### Sites (one per ABI; `file offset == RVA` in both libraries)
 *
 * Both `libil2cpp.so` files have a single RX LOAD at vaddr `0`, so the RVA is the on-disk
 * offset and no `-0x4000` adjustment is needed. armv7 is **A32 / ARM, not Thumb**.
 *
 * | ABI | function | RVA = file offset | anchor | write |
 * |---|---|---|---|---|
 * | arm64-v8a | `CheckSignature.Check()` (`private void`) | `0x27CF1BC` | 32 B | `ret` (`C0 03 5F D6`) |
 * | armeabi-v7a | `CheckSignature.Check()` (`private void`) | `0x27869C0` | 40 B | `bx lr` (`1E FF 2F E1`) |
 *
 * ### `CheckSignature.Process()` is deliberately NOT patched
 *
 * `Process()` (`0x27CF1B8` / `0x27869BC`) is only 4 bytes before `Check()` in both
 * libraries — it is a bare branch to `Check()` (`01 00 00 14` / `EA FF FF EA`). A second
 * 32/40-byte anchor starting there would overlap `Check()`'s anchor, and the two hex
 * replacements would clobber each other. Patching `Check()` alone is enough because
 * `Process()`'s branch lands on the stubbed entry.
 *
 * Each anchor occurs exactly once per library. Replacements keep the anchor length (the
 * original bytes behind `ret`/`bx lr` stay as unreachable dead code), so no surrounding
 * instruction moves. `hexPatch` throws if an anchor stops matching, and
 * `ignoreMissingTargetFiles = true` keeps a bundle that ships only one ABI split from
 * failing on the other path.
 */
private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_ARM32 = "lib/armeabi-v7a/libil2cpp.so"

/**
 * Native signature-check sites for both ABIs. Every pattern is anchored at the function
 * prologue and occurs exactly once in its library.
 */
private val signatureBypassSites: HexPatchBuilder.() -> Unit = {
    // ── arm64-v8a ─────────────────────────────────────────────────────────────
    // CheckSignature.Check() @0x27CF1BC (void) -> ret
    //   stp x21,x20,[sp,#-0x20]! ; stp x19,x30,[sp,#0x10] ; adrp x20,... ; ...
    "F5 53 BE A9 F3 7B 01 A9 B5 05 01 D0 94 E9 00 B0 A8 7E 5C 39 94 6E 40 F9 F3 03 00 AA A8 02 00 37" asPatternTo
        "C0 03 5F D6 F3 7B 01 A9 B5 05 01 D0 94 E9 00 B0 A8 7E 5C 39 94 6E 40 F9 F3 03 00 AA A8 02 00 37" inFile LIB_ARM64

    // ── armeabi-v7a (A32 / ARM, not Thumb; file offset == RVA) ────────────────
    // CheckSignature.Check() @0x27869C0 (void) -> bx lr
    //   push {r4,r5,r6,lr} ; ldr r1,[pc,#0x1b8] ; mov r0,r4 ; add r5,pc,r0 ; ...
    "70 40 2D E9 B8 51 9F E5 00 40 A0 E1 05 50 8F E0 00 00 D5 E5 00 00 50 E3 13 00 00 1A A4 01 9F E5 00 00 9F E7 1D BE 0C EB" asPatternTo
        "1E FF 2F E1 B8 51 9F E5 00 40 A0 E1 05 50 8F E0 00 00 D5 E5 00 00 50 E3 13 00 00 1A A4 01 9F E5 00 00 9F E7 1D BE 0C EB" inFile LIB_ARM32
}

@Suppress("unused")
val signatureBypassPatch = rawResourcePatch(
    name = "Bypass signature check",
    description = "Neutralises Amanotes' native signature check (CheckSignature.Check returns " +
        "immediately) so a re-signed Magic Tiles 3 build does not log cheat detection or " +
        "call Application.Quit(). Required for every other Magic Tiles 3 patch.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_MAGICTILES3)

    dependsOn(
        hexPatch(
            ignoreMissingTargetFiles = true,
            block = signatureBypassSites
        )
    )
}
