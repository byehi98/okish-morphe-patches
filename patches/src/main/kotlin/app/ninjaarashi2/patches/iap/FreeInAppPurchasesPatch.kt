package app.ninjaarashi2.patches.iap

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi2.patches.shared.AbiEdits
import app.ninjaarashi2.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_2
import app.ninjaarashi2.patches.shared.NativeAnchor
import app.ninjaarashi2.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 2 2.0 · **Free In-App Purchases** — the five shop buttons grant their
 * item directly, with no Play Billing sheet and no payment.
 *
 * Unity 6 / IL2CPP (`global-metadata.dat` v39): the entire shop is C# compiled into
 * `libil2cpp.so`. 1.9.6's thunks were `b IAPManager.Buy<Product>`; 2.0 routes the same
 * buttons through `IAPManager.BuyRemoveAds` / `IAPManager.BuyDiamond_N` behind a cached
 * instance lookup. Rather than chase that indirection, each thunk's *entry* is rewritten
 * in place with the game's own local grant path — the exact methods a real receipt runs:
 *
 * ```
 * str x30, [sp, #-0x10]!         save the UnityEvent return address
 * bl  MainCanvas.get_Instance    -> x0 = MainCanvas.Instance
 * mov w1, #<index>               -> only for the diamond buttons (1 / 2 / 5 / 10)
 * bl  MainCanvas.Buy<X>Successed -> the exact method a real receipt runs
 * ldr x30, [sp], #0x10           restore the return address
 * ret
 * ```
 *
 * | Button | arm64 RVA / file | armeabi-v7a RVA == file |
 * |---|---|---|
 * | `ShopPanel.BuyRemoveAd`    | `0x1753D68` / `0x174FD68` | `0xC9E238` |
 * | `ShopPanel.BuyDiamond_1`   | `0x1753DBC` / `0x174FDBC` | `0xC9E2A0` |
 * | `ShopPanel.BuyDiamond_2`   | `0x1753E10` / `0x174FE10` | `0xC9E308` |
 * | `ShopPanel.BuyDiamond_5`   | `0x1753E64` / `0x174FE64` | `0xC9E370` |
 * | `ShopPanel.BuyDiamond_10`  | `0x1753EB8` / `0x174FEB8` | `0xC9E3D8` |
 *
 * Branch targets (decoded from the 2.0 dump, not guessed):
 *
 * ```
 *                        arm64        armeabi-v7a
 * MainCanvas.get_Instance  0x17515A4    0xC9AC3C
 * BuyRemoveAdsSuccessed    0x1753154    0xC9D2CC
 * BuyDiamondsSuccessed     0x17531B0    0xC9D334
 * ```
 *
 * ============================================================================
 * WHY THE ENTRY, AND WHY THE RETURN ADDRESS IS SAVED
 * ============================================================================
 * The original thunks open with `str x30,[sp,#-0x20]!` / `push {r4,lr}` and pop that frame
 * before their tail branch to `IAPManager.Buy*`. Rewriting the *entry* means the original
 * prologue and tail branch are never executed, so the rewrite pushes its own 16-byte
 * (arm64) / 8-byte (v7a) frame, *calls* both helpers, restores the return address and
 * returns normally. Stack alignment is preserved (16 on arm64, 8 on v7a) and no
 * callee-saved register is touched — `x19`/`x20` (arm64) and `r4` (v7a) are not clobbered.
 *
 * The grant methods themselves restore their own frames, so a plain call is safe. No code
 * cave and no extra executable memory are needed.
 *
 * `BuyDiamondsSuccessed(int)` accepts only `1, 2, 5, 10` (bitmask `0x213`), which is
 * exactly the four diamond buttons shipped, so the index we pass is always a valid one.
 * The grant path also persists the result (`PlayerPrefs.SetInt` + `Save`) and refreshes the
 * shop UI, so purchases survive a restart exactly like a real one.
 *
 * ============================================================================
 * ARTIFACT SHOP (second entry point — the buttons the shop thunks do not cover)
 * ============================================================================
 * The artifact screen does **not** go through `ShopPanel`: `ArtifactPanel.Click_Buy_Artifact`
 * compares the selected item's `AtfName` (literals `A1`..`A8`) against eight product keys and
 * tail-branches to `IAPManager.BuyRemoveAds` / `IAPManager.BuyArtifact_1..7`, which only call
 * `IAPManager.BuyProductID` — i.e. a real Play Billing purchase. Those eight call sites are
 * rewritten to the method a real receipt would run:
 *
 * ```
 * mov  x0, x19 / mov r0, r4      -> the ArtifactPanel instance (still live in x19/r4)
 * mov  w1, #<arti>              -> the receipt index (2..8 — see the off-by-one below)
 * ldp x20,x19 / pop             -> restore the frame exactly like the original tail call
 * b    ArtifactPanel.BuyArtifactSuccessed_phase2          0x1750C54 / 0xC99F94
 * ```
 *
 * **Index mapping — this was the first device bug, do not "simplify" it.** The method names
 * and receipt indices are offset by one: `IAPManager.BuyArtifact_k` loads
 * `IAPManager + 0x30 + (k-1)*8`, i.e. the product field `item_artifact_{k+1}`, and
 * `IAPManager.ProcessPurchase` maps `item_artifact_N` to `MainCanvas.BuyArtifactSuccessed(N)`
 * (`mov w1,#N`; verified at `0x1745630..0x17458A0`, N = 2..8 for fields +0x30..+0x60). So the
 * click site comparing `AtfName "A{k+1}"` must pass **`arti = k+1`**, not `k`. Passing `k`
 * grants one slot lower — e.g. tapping *Coin of Luck* granted *Meiyo*. `phase2(arti)` does
 * `PlayerPrefs.SetInt("A{arti}C",1)` + `Save` and reveals `AtfList[arti-1]`, so `arti = k+1`
 * is exactly the card that was tapped. The first branch (`AtfName "A1"`, which the game wires
 * to Remove Ads) goes to the already-patched `ShopPanel.BuyRemoveAd` thunk instead.
 *
 * `InappCanvas.BuyGolds` / `InappCanvas.BuyDiamonds` are bare stubs and are deliberately
 * **not** patched (dead code).
 *
 * ============================================================================
 * TWO BUGS THIS REWRITE HAD TO FIX (2.0 regression, crash on shop tap)
 * ============================================================================
 * 1. **Branch encoding.** The first 2.0 attempt encoded every AArch64 `bl` with the A32
 *    pipeline convention (`PC + 8`). AArch64 `B`/`BL` are relative to the instruction's own
 *    address, so all ten calls landed 4 bytes early — the first one jumped into
 *    `0x17515A0` (the tail of the *previous* thunk) instead of `MainCanvas.get_Instance`,
 *    which blew the stack until il2cpp aborted with an uncaught `Il2CppExceptionWrapper`.
 *    Tapping any shop button killed the game. Arm32 was unaffected (it really is PC + 8).
 * 2. **No null guard.** The original thunks null-checked the cached instance before use;
 *    the rewrite did not, so a missing `MainCanvas` would have thrown a managed
 *    `NullReferenceException` out of a UnityEvent callback. Each rewrite now guards the
 *    `get_Instance` result (`cbz x0` / `cmp r0,#0 ; beq`) and simply returns without
 *    granting if the instance is absent.
 *
 * ============================================================================
 * CAVEAT
 * ============================================================================
 * The grant depends on `MainCanvas` being alive — `ShopPanel` only exists in the main-menu
 * scene, where it is, so the guard is a safety net rather than a functional limit.
 *
 * ============================================================================
 * OFFSETS
 * ============================================================================
 * `arm64-v8a`: `fileOffset = rva - 0x4000`. `armeabi-v7a`: `fileOffset = rva`; the lib is
 * **A32, not Thumb**. Every verify window below was checked to occur exactly once in its
 * library, and the helper re-counts at patch time — it writes nothing unless all five
 * anchors of an ABI validate.
 */
private const val PATCH_NAME = "Ninja Arashi 2 free in-app purchases"

// ── arm64-v8a ───────────────────────────────────────────────────────────────
//
// BRANCH-ENCODING NOTE — read before regenerating any of these.
// AArch64 `B`/`BL` are PC-relative to the address of the branch instruction itself;
// A32 `B`/`BL` are PC-relative to the instruction address + 8 (pipeline offset).
// Using the +8 form for AArch64 silently lands 4 bytes *before* the intended target —
// which is exactly how the first 2.0 build crashed on the shop buttons (it branched into
// `0x17515A0`, the last instruction of the preceding thunk, instead of `0x17515A4`).
// Every word below was verified by disassembling the patched library, not by hand.
private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "ShopPanel.BuyRemoveAd -> MainCanvas.BuyRemoveAdsSuccessed()",
        rva = 0x1753D68,
        fileOffset = 0x174FD68,
        verifyHex = "FE0F1EF8F44F01A953F100F094E000F06872453994FE45F9C800003780E000F0",
        // str x30,[sp,#-0x10]! ; bl 0x17515A4 (get_Instance) ; cbz x0, <restore> ;
        // bl 0x1753154 (BuyRemoveAdsSuccessed) ; ldr x30,[sp],#0x10 ; ret
        replacementHex = "FE0F1FF80EF6FF97400000B4F8FCFF97FE0741F8C0035FD6",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_1 -> MainCanvas.BuyDiamondsSuccessed(1)",
        rva = 0x1753DBC,
        fileOffset = 0x174FDBC,
        verifyHex = "FE0F1EF8F44F01A953F100F094E000F06876453994FE45F9C800003780E000F0",
        // str x30,[sp,#-0x10]! ; bl 0x17515A4 ; cbz x0, <restore> ; mov w1,#1 ;
        // bl 0x17531B0 (BuyDiamondsSuccessed) ; ldr x30,[sp],#0x10 ; ret
        replacementHex = "FE0F1FF8F9F5FF97600000B421008052F9FCFF97FE0741F8C0035FD6",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_2 -> MainCanvas.BuyDiamondsSuccessed(2)",
        rva = 0x1753E10,
        fileOffset = 0x174FE10,
        verifyHex = "FE0F1EF8F44F01A953F100F094E000F0687A453994FE45F9C800003780E000F0",
        // str x30,[sp,#-0x10]! ; bl 0x17515A4 ; cbz x0, <restore> ; mov w1,#2 ;
        // bl 0x17531B0 ; ldr x30,[sp],#0x10 ; ret
        replacementHex = "FE0F1FF8E4F5FF97600000B441008052E4FCFF97FE0741F8C0035FD6",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_5 -> MainCanvas.BuyDiamondsSuccessed(5)",
        rva = 0x1753E64,
        fileOffset = 0x174FE64,
        verifyHex = "FE0F1EF8F44F01A953F100F094E000F0687E453994FE45F9C800003780E000F0",
        // str x30,[sp,#-0x10]! ; bl 0x17515A4 ; cbz x0, <restore> ; mov w1,#5 ;
        // bl 0x17531B0 ; ldr x30,[sp],#0x10 ; ret
        replacementHex = "FE0F1FF8CFF5FF97600000B4A1008052CFFCFF97FE0741F8C0035FD6",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_10 -> MainCanvas.BuyDiamondsSuccessed(10)",
        rva = 0x1753EB8,
        fileOffset = 0x174FEB8,
        verifyHex = "FE0F1EF8F44F01A953F100F094E000F06882453994FE45F9C800003780E000F0",
        // str x30,[sp,#-0x10]! ; bl 0x17515A4 ; cbz x0, <restore> ; mov w1,#10 ;
        // bl 0x17531B0 ; ldr x30,[sp],#0x10 ; ret
        replacementHex = "FE0F1FF8BAF5FF97600000B441018052BAFCFF97FE0741F8C0035FD6",
    ),
)

// ── arm64-v8a · artifact shop ───────────────────────────────────────────────
//
// `ArtifactPanel.Click_Buy_Artifact` (RVA 0x1750958) matches `mainItem.AtfName` against the
// literals `A1`..`A8` (resolved from the GOT/`ScriptString` table). Each matched block ends
// with `ldp x20,x19 ; mov x1,xzr ; ldr x30 ; b IAPManager.BuyArtifact_N`, a tail call that
// only opens Play Billing. The x19 used here is the ArtifactPanel instance (set from x0 in
// the prologue), so the block can call phase-2 directly — the same method
// `MainCanvas.BuyArtifactSuccessed` tail calls after a real receipt.
//
// `A{k+1}` → `IAPManager.BuyArtifact_k` → product field `item_artifact_{k+1}` → receipt
// `arti = k+1` → `AtfList[k]` (the tapped card). So each site passes `w1 = k+1` (2..8), NOT
// `k`; see the index-mapping note at the top of this file.
//
// Every window was verified to occur exactly once; directions were re-derived by decoding
// the ORIGINAL branch word (never by hand):
//   phase 2     0x1750C54   (ArtifactPanel.BuyArtifactSuccessed_phase2)
//   remove-ads  0x1753D68   (patched ShopPanel.BuyRemoveAd thunk)
private val ARM64_ARTIFACT_ANCHORS = listOf(
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A1\" / remove-ads) -> patched grant thunk",
        rva = 0x1750A20,
        fileOffset = 0x174CA20,
        verifyHex = "F44F41A9E1031FAAFE0742F86AD2FF17",
        // mov x0, xzr ; ldp x20,x19,[sp,#0x10] ; ldr x30,[sp],#0x20 ; b 0x1753D68
        replacementHex = "E0031FAAF44F41A9FE0742F8CF0C0014",
    ),
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A2\") -> phase2(2) -> AtfList[1]",
        rva = 0x1750A68,
        fileOffset = 0x174CA68,
        verifyHex = "400F00B4F44F41A9E1031FAAFE0742F859D2FF17",
        // mov x0, x19 ; ldp x20,x19,[sp,#0x10] ; mov w1,#2 ; ldr x30,[sp],#0x20 ;
        // b 0x1750C54
        replacementHex = "E00313AAF44F41A941008052FE0742F877000014",
    ),
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A3\") -> phase2(3) -> AtfList[2]",
        rva = 0x1750AB4,
        fileOffset = 0x174CAB4,
        verifyHex = "E00C00B4F44F41A9E1031FAAFE0742F848D2FF17",
        // mov x0, x19 ; ldp ; mov w1,#3 ; ldr x30 ; b 0x1750C54
        replacementHex = "E00313AAF44F41A961008052FE0742F864000014",
    ),
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A4\") -> phase2(4) -> AtfList[3]",
        rva = 0x1750B00,
        fileOffset = 0x174CB00,
        verifyHex = "800A00B4F44F41A9E1031FAAFE0742F837D2FF17",
        // mov x0, x19 ; ldp ; mov w1,#4 ; ldr x30 ; b 0x1750C54
        replacementHex = "E00313AAF44F41A981008052FE0742F851000014",
    ),
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A5\") -> phase2(5) -> AtfList[4]",
        rva = 0x1750B4C,
        fileOffset = 0x174CB4C,
        verifyHex = "200800B4F44F41A9E1031FAAFE0742F826D2FF17",
        // mov x0, x19 ; ldp ; mov w1,#5 ; ldr x30 ; b 0x1750C54
        replacementHex = "E00313AAF44F41A9A1008052FE0742F83E000014",
    ),
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A6\") -> phase2(6) -> AtfList[5]",
        rva = 0x1750B98,
        fileOffset = 0x174CB98,
        verifyHex = "C00500B4F44F41A9E1031FAAFE0742F815D2FF17",
        // mov x0, x19 ; ldp ; mov w1,#6 ; ldr x30 ; b 0x1750C54
        replacementHex = "E00313AAF44F41A9C1008052FE0742F82B000014",
    ),
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A7\") -> phase2(7) -> AtfList[6]",
        rva = 0x1750BE4,
        fileOffset = 0x174CBE4,
        verifyHex = "600300B4F44F41A9E1031FAAFE0742F804D2FF17",
        // mov x0, x19 ; ldp ; mov w1,#7 ; ldr x30 ; b 0x1750C54
        replacementHex = "E00313AAF44F41A9E1008052FE0742F818000014",
    ),
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A8\") -> phase2(8) -> AtfList[7]",
        rva = 0x1750C30,
        fileOffset = 0x174CC30,
        verifyHex = "000100B4F44F41A9E1031FAAFE0742F8F3D1FF17",
        // mov x0, x19 ; ldp ; mov w1,#8 ; ldr x30 ; b 0x1750C54
        replacementHex = "E00313AAF44F41A901018052FE0742F805000014",
    ),
)

// ── armeabi-v7a ─────────────────────────────────────────────────────────────
//
// Same guard as arm64, using `cmp r0,#0` + `beq` (A32 has no CBZ — that is Thumb-only).
// Note `beq` is PC+8 relative, unlike AArch64's branch encoding; see the note above.
private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "ShopPanel.BuyRemoveAd -> MainCanvas.BuyRemoveAdsSuccessed()",
        rva = 0xC9E238,
        fileOffset = 0xC9E238,
        verifyHex = "10402DE950409FE504408FE00000D4E5000050E30400001A40009FE500009FE7" +
            "D14EF6EB",
        // push {r4, lr} ; bl 0xC9AC3C (get_Instance) ; cmp r0,#0 ; beq <restore> ;
        // bl 0xC9D2CC (BuyRemoveAdsSuccessed) ; pop {r4, pc}
        replacementHex = "10402DE97EF2FFEB000050E30000000A1FFCFFEB1080BDE8",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_1 -> MainCanvas.BuyDiamondsSuccessed(1)",
        rva = 0xC9E2A0,
        fileOffset = 0xC9E2A0,
        verifyHex = "10402DE950409FE504408FE00000D4E5000050E30400001A40009FE500009FE7" +
            "B74EF6EB",
        // push {r4, lr} ; bl 0xC9AC3C ; cmp r0,#0 ; beq <restore> ; mov r1,#1 ;
        // bl 0xC9D334 (BuyDiamondsSuccessed) ; pop {r4, pc}
        replacementHex = "10402DE964F2FFEB000050E30100000A0110A0E31EFCFFEB1080BDE8",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_2 -> MainCanvas.BuyDiamondsSuccessed(2)",
        rva = 0xC9E308,
        fileOffset = 0xC9E308,
        verifyHex = "10402DE950409FE504408FE00000D4E5000050E30400001A40009FE500009FE7" +
            "9D4EF6EB",
        // push {r4, lr} ; bl 0xC9AC3C ; cmp r0,#0 ; beq <restore> ; mov r1,#2 ;
        // bl 0xC9D334 ; pop {r4, pc}
        replacementHex = "10402DE94AF2FFEB000050E30100000A0210A0E304FCFFEB1080BDE8",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_5 -> MainCanvas.BuyDiamondsSuccessed(5)",
        rva = 0xC9E370,
        fileOffset = 0xC9E370,
        verifyHex = "10402DE950409FE504408FE00000D4E5000050E30400001A40009FE500009FE7" +
            "834EF6EB",
        // push {r4, lr} ; bl 0xC9AC3C ; cmp r0,#0 ; beq <restore> ; mov r1,#5 ;
        // bl 0xC9D334 ; pop {r4, pc}
        replacementHex = "10402DE930F2FFEB000050E30100000A0510A0E3EAFBFFEB1080BDE8",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_10 -> MainCanvas.BuyDiamondsSuccessed(10)",
        rva = 0xC9E3D8,
        fileOffset = 0xC9E3D8,
        verifyHex = "10402DE950409FE504408FE00000D4E5000050E30400001A40009FE500009FE7" +
            "694EF6EB",
        // push {r4, lr} ; bl 0xC9AC3C ; cmp r0,#0 ; beq <restore> ; mov r1,#10 ;
        // bl 0xC9D334 ; pop {r4, pc}
        replacementHex = "10402DE916F2FFEB000050E30100000A0A10A0E3D0FBFFEB1080BDE8",
    ),
)

// ── armeabi-v7a · artifact shop ─────────────────────────────────────────────
//
// `this` (the ArtifactPanel) is kept in r4 from the prologue (`mov r4, r0`) and is still r4
// at the START of each matched block; the block itself clobbers it with `ldr r4,[r0,#0x8]`
// (`IAPManager`). We replace the whole block before that load, so `mov r0,r4` captures the
// panel. The `beq` compare chain is untouched — only the matched (would-be purchase) path
// changes. Index is `k+1` (2..8) for the same reason as arm64.
//
//   phase 2     0xC99F94   (ArtifactPanel.BuyArtifactSuccessed_phase2)
//   remove-ads  0xC9E238   (patched ShopPanel.BuyRemoveAd thunk)
private val ARM32_ARTIFACT_ANCHORS = listOf(
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A1\" / remove-ads) -> patched grant thunk",
        rva = 0xC99C5C,
        fileOffset = 0xC99C5C,
        verifyHex = "F4029FE500009FE7000090E55C0090E5084090E5000054E30000001ADF60F6EB" +
            "0400A0E10010A0E33048BDE8E8C5FFEA",
        // mov r0,#0 ; pop {r4,r5,r11,lr} ; b 0xC9E238 ; nop x9
        replacementHex = "0000A0E33048BDE8731100EA0000A0E10000A0E10000A0E10000A0E10000A0E1" +
            "0000A0E10000A0E10000A0E1",
    ),
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A2\") -> phase2(2) -> AtfList[1]",
        rva = 0xC99CBC,
        fileOffset = 0xC99CBC,
        verifyHex = "9C029FE500009FE7000090E55C0090E5084090E5000054E30000001AC760F6EB" +
            "0400A0E10010A0E33048BDE8D2C5FFEA",
        // mov r0,r4 ; mov r1,#2 ; pop {r4,r5,r11,lr} ; b 0xC99F94 ; nop x8
        replacementHex = "0400A0E10210A0E33048BDE8B10000EA0000A0E10000A0E10000A0E10000A0E1" +
            "0000A0E10000A0E10000A0E1",
    ),
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A3\") -> phase2(3) -> AtfList[2]",
        rva = 0xC99D1C,
        fileOffset = 0xC99D1C,
        verifyHex = "44029FE500009FE7000090E55C0090E5084090E5000054E30000001AAF60F6EB" +
            "0400A0E10010A0E33048BDE8BCC5FFEA",
        // mov r0,r4 ; mov r1,#3 ; pop ; b 0xC99F94
        replacementHex = "0400A0E10310A0E33048BDE8990000EA0000A0E10000A0E10000A0E10000A0E1" +
            "0000A0E10000A0E10000A0E1",
    ),
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A4\") -> phase2(4) -> AtfList[3]",
        rva = 0xC99D7C,
        fileOffset = 0xC99D7C,
        verifyHex = "EC019FE500009FE7000090E55C0090E5084090E5000054E30000001A9760F6EB" +
            "0400A0E10010A0E33048BDE8A6C5FFEA",
        // mov r0,r4 ; mov r1,#4 ; pop ; b 0xC99F94
        replacementHex = "0400A0E10410A0E33048BDE8810000EA0000A0E10000A0E10000A0E10000A0E1" +
            "0000A0E10000A0E10000A0E1",
    ),
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A5\") -> phase2(5) -> AtfList[4]",
        rva = 0xC99DDC,
        fileOffset = 0xC99DDC,
        verifyHex = "94019FE500009FE7000090E55C0090E5084090E5000054E30000001A7F60F6EB" +
            "0400A0E10010A0E33048BDE890C5FFEA",
        // mov r0,r4 ; mov r1,#5 ; pop ; b 0xC99F94
        replacementHex = "0400A0E10510A0E33048BDE8690000EA0000A0E10000A0E10000A0E10000A0E1" +
            "0000A0E10000A0E10000A0E1",
    ),
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A6\") -> phase2(6) -> AtfList[5]",
        rva = 0xC99E3C,
        fileOffset = 0xC99E3C,
        verifyHex = "3C019FE500009FE7000090E55C0090E5084090E5000054E30000001A6760F6EB" +
            "0400A0E10010A0E33048BDE87AC5FFEA",
        // mov r0,r4 ; mov r1,#6 ; pop ; b 0xC99F94
        replacementHex = "0400A0E10610A0E33048BDE8510000EA0000A0E10000A0E10000A0E10000A0E1" +
            "0000A0E10000A0E10000A0E1",
    ),
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A7\") -> phase2(7) -> AtfList[6]",
        rva = 0xC99E9C,
        fileOffset = 0xC99E9C,
        verifyHex = "E4009FE500009FE7000090E55C0090E5084090E5000054E30000001A4F60F6EB" +
            "0400A0E10010A0E33048BDE864C5FFEA",
        // mov r0,r4 ; mov r1,#7 ; pop ; b 0xC99F94
        replacementHex = "0400A0E10710A0E33048BDE8390000EA0000A0E10000A0E10000A0E10000A0E1" +
            "0000A0E10000A0E10000A0E1",
    ),
    NativeAnchor(
        label = "ArtifactPanel.Click_Buy_Artifact (\"A8\") -> phase2(8) -> AtfList[7]",
        rva = 0xC99EFC,
        fileOffset = 0xC99EFC,
        verifyHex = "8C009FE500009FE7000090E55C0090E5084090E5000054E30000001A3760F6EB" +
            "0400A0E10010A0E33048BDE84EC5FFEA",
        // mov r0,r4 ; mov r1,#8 ; pop ; b 0xC99F94
        replacementHex = "0400A0E10810A0E33048BDE8210000EA0000A0E10000A0E10000A0E10000A0E1" +
            "0000A0E10000A0E10000A0E1",
    ),
)

@Suppress("unused")
val ninjaArashi2FreeInAppPurchasesPatch = rawResourcePatch(
    name = "Free In-App Purchases",
    description = "Every shop and artifact button grants its item directly instead of opening " +
        "Google Play billing: Remove Ads, the four diamond packs (1 / 2 / 5 / 10) and the " +
        "eight artifact-grid items. No payment sheet appears, the grant runs the game's own " +
        "success handler, and the purchase is saved normally.",
    default = false,
) {
    compatibleWith(COMPATIBILITY_NINJA_ARASHI_2)

    execute {
        applyNativeEdits(
            patchName = PATCH_NAME,
            targets = listOf(
                AbiEdits("arm64-v8a", ARM64_ANCHORS + ARM64_ARTIFACT_ANCHORS),
                AbiEdits("armeabi-v7a", ARM32_ANCHORS + ARM32_ARTIFACT_ANCHORS),
            ),
        )
        println(
            "$PATCH_NAME: ShopPanel.BuyRemoveAd/BuyDiamond_1/2/5/10 now call" +
                " MainCanvas.BuyRemoveAdsSuccessed / BuyDiamondsSuccessed, and" +
                " ArtifactPanel.Click_Buy_Artifact's eight purchase branches now call" +
                " BuyArtifactSuccessed_phase2 (or the patched remove-ads thunk) on every" +
                " shipped ABI (static in-place edit, no launch code).",
        )
    }
}
