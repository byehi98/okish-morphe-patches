package app.thebonfire.patches.il2cpp

import app.morphe.patcher.patch.rawResourcePatch
import app.thebonfire.patches.shared.AbiEdits
import app.thebonfire.patches.shared.Constants.COMPATIBILITY_THE_BONFIRE
import app.thebonfire.patches.shared.NativeAnchor
import app.thebonfire.patches.shared.applyNativeEdits

/**
 * The Bonfire: Forsaken Lands 2.8.5 (versionCode 115) — **Full Game Unlock**.
 *
 * Unity 2022.3.62f2 / IL2CPP (metadata v31, plaintext): the whole `unlock.fullgame`
 * ownership gate lives in native C# compiled into `libil2cpp.so`, so there is no
 * DEX/smali target and no `Fingerprint`. This is a static, in-place `rawResourcePatch`
 * byte patch of both `lib/arm64-v8a/libil2cpp.so` and `lib/armeabi-v7a/libil2cpp.so`.
 * No companion `.so`, no `System.loadLibrary`, no DEX change, no ELF size change.
 *
 * ============================================================================
 * WHAT IS PATCHED (three 8-byte prologues per ABI, all `return true`)
 * ============================================================================
 * 1. **Primary** — `Purchaser.CheckIfFullGameIsPurchased` (bool):
 *      arm64 RVA 0x10E39AC -> file 0x10DF9AC   `mov w0, #1 ; ret` = `20 00 80 52 C0 03 5F D6`
 *      v7a   RVA 0x94080C  -> file 0x94080C    `mov r0, #1 ; bx lr` = `01 00 A0 E3 1E FF 2F E1`
 *    The single ownership predicate behind the popup check and the restriction wrapper.
 * 2. **Belt-and-braces** — `RestrictGameUnlessPurchased.CheckIfFullGameIsPurchased`
 *    (bool), the UI wrapper that otherwise tail-branches to `GameUI.ShowBuyFullGame`:
 *      arm64 RVA 0x10E48BC -> file 0x10E08BC
 *      v7a   RVA 0x941998  -> file 0x941998
 * 3. **Defensive guard** — `Purchaser.get_IsPurchased` (bool), the property getter
 *    (zero direct callers found in either ABI — LTO inlined the field reads — kept
 *    as a cheap guard for reflection/unexpected callers):
 *      arm64 RVA 0x10E3AEC -> file 0x10DFAEC
 *      v7a   RVA 0x940980  -> file 0x940980
 *
 * ============================================================================
 * VALIDATION MODEL (see `../shared/NativeByteEditor.kt`)
 * ============================================================================
 * Each site carries the exact on-disk file offset plus a verify window measured to
 * occur **exactly once in the whole lib** (24 B on arm64; 24/32/40 B on armv7 — the
 * 24/32-byte prologue windows at `RestrictGameUnlessPurchased` are ambiguous in the
 * v7a lib, so the 40-byte window is required there). Before writing a single byte the
 * engine bounds-checks the window, byte-compares it at the file offset, and re-counts
 * whole-file occurrences; any mismatch or count != 1 throws [app.morphe.patcher.patch.PatchException]
 * with zero bytes written. Only the 8 leading prologue bytes are overwritten; the
 * rest of the verified window stays untouched, so the ELF length/layout is unchanged.
 *
 * Each ABI is handled independently: a missing `lib/<abi>/libil2cpp.so` (e.g. a
 * single-ABI build or `--striplibs`) is skipped with a log line; if neither ABI is
 * present the patch fails.
 *
 * Verified anchors: `analysis/the-bonfire/notes/fullgame-unlock.md`.
 */
@Suppress("unused")
val theBonfireFullGameUnlockPatch = rawResourcePatch(
    name = "Full Game Unlock",
    description = "Unlocks the full game without buying unlock.fullgame — the ownership " +
        "gate always reports the full game as purchased.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_THE_BONFIRE)

    execute {
        applyNativeEdits(
            "Full Game Unlock",
            listOf(
                AbiEdits("arm64-v8a", ARM64_ANCHORS),
                AbiEdits("armeabi-v7a", ARMV7_ANCHORS),
            ),
        )
    }
}

// RETURN TRUE only: the verify windows below prove the site; these 8 bytes are what is written.
private const val RET_TRUE_ARM64 = "20008052c0035fd6" // mov w0, #1 ; ret
private const val RET_TRUE_ARMV7 = "0100a0e31eff2fe1" // mov r0, #1 ; bx lr

// fileOffset = RVA − 0x4000 (arm64 executable LOAD: file off 0x19c4a80 -> vaddr 0x19c8a80).
private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "Purchaser.CheckIfFullGameIsPurchased -> true (arm64)",
        rva = 0x10E39AC,
        fileOffset = 0x10DF9AC,
        verifyHex = "fe0f1df8f65701a9f44f02a9b5aa0090349e00b0f30300aa",
        replacementHex = RET_TRUE_ARM64,
    ),
    NativeAnchor(
        label = "RestrictGameUnlessPurchased.CheckIfFullGameIsPurchased -> true (arm64)",
        rva = 0x10E48BC,
        fileOffset = 0x10E08BC,
        verifyHex = "fe57bea9f44f01a995aa00f0349e0090f30300aaa8064239",
        replacementHex = RET_TRUE_ARM64,
    ),
    NativeAnchor(
        label = "Purchaser.get_IsPurchased -> true (arm64, defensive guard)",
        rva = 0x10E3AEC,
        fileOffset = 0x10DFAEC,
        verifyHex = "00a04039c0035fd601a00039c0035fd6001040f9c0035fd6",
        replacementHex = RET_TRUE_ARM64,
    ),
)

// fileOffset = RVA (armv7 single R E LOAD: off 0 / vaddr 0; A32 code, not Thumb).
private val ARMV7_ANCHORS = listOf(
    NativeAnchor(
        label = "Purchaser.CheckIfFullGameIsPurchased -> true (armv7)",
        rva = 0x94080C,
        fileOffset = 0x94080C,
        verifyHex = "30482de908d04de2ec509fe50040a0e105508fe00000d5e5000050e30d00001a",
        replacementHex = RET_TRUE_ARMV7,
    ),
    NativeAnchor(
        label = "RestrictGameUnlessPurchased.CheckIfFullGameIsPurchased -> true (armv7)",
        rva = 0x941998,
        fileOffset = 0x941998,
        // 40-byte window required: 24/32-byte windows are ambiguous in the v7a lib.
        verifyHex = "30482de9d8509fe50040a0e105508fe00000d5e5000050e30700001ac4009fe500009fe7b049fbeb",
        replacementHex = RET_TRUE_ARMV7,
    ),
    NativeAnchor(
        label = "Purchaser.get_IsPurchased -> true (armv7, defensive guard)",
        rva = 0x940980,
        fileOffset = 0x940980,
        verifyHex = "1400d0e51eff2fe11410c0e51eff2fe1100090e51eff2fe1",
        replacementHex = RET_TRUE_ARMV7,
    ),
)
