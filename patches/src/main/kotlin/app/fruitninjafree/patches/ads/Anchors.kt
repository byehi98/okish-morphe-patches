package app.fruitninjafree.patches.ads

import app.fruitninjafree.patches.shared.NativeAnchor

// ── Fruit Ninja Free 3.98.6 (versionCode 90812500) — rewarded-ad reward sites ──
//
// Native anchors for "Free Ad Rewards" (no DEX half, so this file holds anchors
// instead of the usual Fingerprints.kt). Byte sites and their whole-file
// uniqueness proofs come from analysis/fruit-ninja/notes/ad-rewards.md
// (§"TL;DR — the edit set", §"Byte evidence", §"Control-flow safety argument")
// and were re-verified byte-exact against the shipped libs of this build:
//
//   arm64-v8a  lib/arm64-v8a/libil2cpp.so  72,059,600 B  file = RVA - 0x4000
//   armeabi-v7a lib/armeabi-v7a/libil2cpp.so 61,980,084 B  file = RVA (delta 0)
//
// Every window below occurs EXACTLY ONCE in its own lib (non-overlapping
// whole-file scan, mirroring NativeByteEditor.countOccurrences); the engine
// re-counts at patch time and writes nothing unless the count is exactly 1.
//
// Each edit is a SINGLE 4-byte instruction word at the START of a wider verify
// window. `NativeAnchor` asserts the replacement fits inside the window and
// `applyEditsTo` writes exactly `replacementBytes.size` bytes at `fileOffset`
// (`raf.write(anchor.replacementBytes)` in phase 2), so the trailing bytes of
// the wider window are read but never written — they exist only to make the
// match unique. Never "repair" a 0-hit failure by hand-editing an offset: a
// moved site means a different build, and the window must be re-measured.
//
// Only branch DESTINATION / condition is changed at each site — never branch
// width, register operands or stack frame — so LR/SP and every live register
// stay exactly as the shipped code left them.

/**
 * arm64-v8a — 2 anchors, applied as ONE candidate set (both must resolve).
 *
 * `fileOffset = RVA - 0x4000` (RX LOAD vaddr 0x18BB3B4 ↔ offset 0x18B73B4).
 */
internal val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "AdPlacement.CheckIfAdIsReady: availability gate -> game's own ready block",
        rva = 0x2087058,
        fileOffset = 0x2083058,
        // 8 B window (4 B branch + the isEditor `adrp` that follows) —
        // measured 827 hits for the branch word alone, 1 hit for these 8 B.
        verifyHex = "40010037a80701b0",
        // 4 B: `tbnz w0,#0,#0x2087080` -> `b #0x2087080`
        //   original word 0x37000140 (imm14 = 0x0A)
        //   patched  word 0x1400000A (b, imm26 = 0x28/4 = 0x0A)
        replacementHex = "0a000014",
    ),
    NativeAnchor(
        label = "AdPlacement.d__78.MoveNext: no-fill branch -> the game's own " +
            "RewardPlacement() block",
        rva = 0x208C6D8,
        fileOffset = 0x20886D8,
        // 8 B window (the `tbz` + the success path's `adrp`) — 3 hits for the
        // branch word alone, 1 hit for these 8 B.
        verifyHex = "15070036d42101d0",
        // 4 B: `tbz w21,#0,#0x208C7B8` -> `tbz w21,#0,#0x208C790`
        //   original word 0x36000715 (imm14 = (0x208C7B8 - 0x208C6D8)/4 = 0x38)
        //   patched  word 0x360005D5 (imm14 = (0x208C790 - 0x208C6D8)/4 = 0x2E)
        // Same instruction, same condition register; only the destination moves.
        replacementHex = "d5050036",
    ),
)

/**
 * armeabi-v7a — 2 anchors, applied as ONE candidate set (both must resolve).
 *
 * `fileOffset = RVA` (the v7a RX LOAD maps vaddr 0x0 ↔ file 0x0). The v7a lib is
 * a SEPARATE native build in **A32 / ARM state (not Thumb)**; its RVAs and
 * encodings are never extrapolated from the arm64 dump.
 */
internal val V7A_ANCHORS = listOf(
    NativeAnchor(
        label = "AdPlacement.CheckIfAdIsReady: availability gate -> game's own ready block",
        rva = 0x141B584,
        fileOffset = 0x141B584,
        // 16 B window — the branch word alone is 7,197 hits, 8 B and 12 B are
        // still 7, only this 16 B window is unique.
        verifyHex = "0a00001ac4029fe500009fe7000090e5",
        // 4 B: `bne #0x141B5B4` -> `b #0x141B5B4`
        //   original word 0x1A00000A (cond NE, imm24 = 0x0A)
        //   patched  word 0xEA00000A (b, same target, imm24 = 0x0A)
        replacementHex = "0a0000ea",
    ),
    NativeAnchor(
        label = "AdPlacement.d__78.MoveNext: no-fill branch -> the game's own " +
            "RewardPlacement() block",
        rva = 0x14220B8,
        fileOffset = 0x14220B8,
        // 8 B window (the `beq` + the success path's `ldr r5,[pc,…]`) — 1,538
        // hits for the branch word alone, 1 hit for these 8 B.
        verifyHex = "1c00000ac0529fe5",
        // 4 B: `beq #0x1422130` -> `beq #0x1422110`
        //   original word 0x0A00001C (cond EQ, imm24 = (0x1422130 - 0x14220C0)/4 = 0x1C)
        //   patched  word 0x0A000014 (same cond, imm24 = (0x1422110 - 0x14220C0)/4 = 0x14)
        // A32 PC = instruction address + 8, so the same condition is kept and
        // only the destination moves.
        replacementHex = "1400000a",
    ),
)
