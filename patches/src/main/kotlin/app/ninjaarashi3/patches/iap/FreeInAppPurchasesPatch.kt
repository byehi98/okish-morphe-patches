package app.ninjaarashi3.patches.iap

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.9 · **Free In-App Purchases** — the shop buttons grant their item
 * directly, with no Play Billing sheet and no payment.
 *
 * Unity 6 / IL2CPP: the shop is `ShopPanel` (UnityEvent button targets) and the grants
 * are `MainCanvas` methods compiled into `libil2cpp.so`. Each `ShopPanel.Buy*` is a
 * ~0x68-byte thunk whose tail calls `IAPManager.Buy*`; every body is rewritten at its
 * entry to run the game's own local grant path instead:
 *
 * | Button | ABI | RVA | local grant |
 * |---|---|---|---|
 * | `BuyRemoveAd` | arm64 | 0x1E9DF2C | `MainCanvas.BuyRemoveAdsSuccessed()` |
 * | `BuyRemoveAd` | v7a   | 0x1115134 | `MainCanvas.BuyRemoveAdsSuccessed()` |
 * | `BuyDiamond_1` | arm64 | 0x1E9DF80 | `MainCanvas.BuyDiamondsSuccessed(1)` |
 * | `BuyDiamond_2` | arm64 | 0x1E9DFD4 | `MainCanvas.BuyDiamondsSuccessed(2)` |
 * | `BuyDiamond_5` | arm64 | 0x1E9E028 | `MainCanvas.BuyDiamondsSuccessed(5)` |
 * | `BuyDiamond_10`| arm64 | 0x1E9E07C | `MainCanvas.BuyDiamondsSuccessed(10)` |
 * | `BuyDiamond_1` | v7a   | 0x111519C | `MainCanvas.BuyDiamondsSuccessed(1)` |
 * | `BuyDiamond_2` | v7a   | 0x1115204 | `MainCanvas.BuyDiamondsSuccessed(2)` |
 * | `BuyDiamond_5` | v7a   | 0x111526C | `MainCanvas.BuyDiamondsSuccessed(5)` |
 * | `BuyDiamond_10`| v7a   | 0x11152D4 | `MainCanvas.BuyDiamondsSuccessed(10)` |
 *
 * `BuyDiamondsSuccessed(valu)` is exactly what `IAPManager.ProcessPurchase` calls for
 * product IDs `gem1000/gem2000/gem5000/gem10000` (the local grant switch converges on
 * `valu` = 1 / 2 / 5 / 10 and a table maps those to 1000 / 2500 / 7500 / 20000 gems).
 * `BuyRemoveAdsSuccessed()` sets the PlayerPrefs no-ads flag and refreshes the shop.
 *
 * The redirect code is:
 * ```
 * arm64: str x30,[sp,#-0x10]! ; bl MainCanvas.get_Instance ; [mov w1,#valu] ;
 *        ldr x30,[sp],#0x10 ; b <grant>
 * v7a:   push {r4,lr} ; bl MainCanvas.get_Instance ; [mov r1,#valu] ;
 *        pop {r4,lr} ; b <grant>
 * ```
 * so the tail call carries the singleton in `x0/r0`, the pack tier in `w1/r1`, and the
 * caller's return address in `x30/lr`.
 *
 * ============================================================================
 * WHAT IS NOT PATCHED
 * ============================================================================
 * Artifact IAPs and the Battle Pass use separate screens (`IAPController`/`BattlePass`),
 * covered by their own patches. `IAPReceiptGuard` never runs because the store is never
 * contacted.
 *
 * ============================================================================
 * OFFSETS
 * ============================================================================
 * `arm64-v8a`: `fileOffset = rva - 0x4000`. `armeabi-v7a`: `fileOffset = rva`; the lib
 * is **A32, not Thumb**. All verify windows occur exactly once per library.
 */
private const val PATCH_NAME = "Ninja Arashi 3 free IAP"

// ── arm64-v8a ───────────────────────────────────────────────────────────────
private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "ShopPanel.BuyRemoveAd -> MainCanvas.BuyRemoveAdsSuccessed",
        rva = 0x1ea2f90,
        fileOffset = 0x1e9ef90,
        verifyHex = "fe0f1ef8f44f01a9532f01b0f41801b068725c39",
        replacementHex = "fe0f1ff81bfbff17fe0741f807fdff17",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_1 -> MainCanvas.BuyDiamondsSuccessed(1)",
        rva = 0x1ea2fe4,
        fileOffset = 0x1e9efe4,
        verifyHex = "fe0f1ef8f44f01a9532f01b0f41801b068765c39",
        replacementHex = "fe0f1ff806fbff1721008052fe0741f808fdff17",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_2 -> MainCanvas.BuyDiamondsSuccessed(2)",
        rva = 0x1ea3038,
        fileOffset = 0x1e9f038,
        verifyHex = "fe0f1ef8f44f01a9532f0190f4180190687a5c39",
        replacementHex = "fe0f1ff8f1faff1741008052fe0741f8f3fcff17",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_5 -> MainCanvas.BuyDiamondsSuccessed(5)",
        rva = 0x1ea308c,
        fileOffset = 0x1e9f08c,
        verifyHex = "fe0f1ef8f44f01a9532f0190f4180190687e5c39",
        replacementHex = "fe0f1ff8dcfaff17a1008052fe0741f8defcff17",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_10 -> MainCanvas.BuyDiamondsSuccessed(10)",
        rva = 0x1ea30e0,
        fileOffset = 0x1e9f0e0,
        verifyHex = "fe0f1ef8f44f01a9532f0190f418019068825c39",
        replacementHex = "fe0f1ff8c7faff1741018052fe0741f8c9fcff17",
    ),
)

// ── armeabi-v7a ─────────────────────────────────────────────────────────────
private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "ShopPanel.BuyRemoveAd -> MainCanvas.BuyRemoveAdsSuccessed",
        rva = 0x11190fc,
        fileOffset = 0x11190fc,
        verifyHex = "10402de950409fe504408fe00000d4e5000050e30400001a40009fe500009fe7f779efeb",
        replacementHex = "10402de9cef9ffeb1040bde839fcffea",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_1 -> MainCanvas.BuyDiamondsSuccessed(1)",
        rva = 0x1119164,
        fileOffset = 0x1119164,
        verifyHex = "10402de950409fe504408fe00000d4e5000050e30400001a40009fe500009fe7dd79efeb",
        replacementHex = "10402de9b4f9ffeb0110a0e31040bde838fcffea",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_2 -> MainCanvas.BuyDiamondsSuccessed(2)",
        rva = 0x11191cc,
        fileOffset = 0x11191cc,
        verifyHex = "10402de950409fe504408fe00000d4e5000050e30400001a40009fe500009fe7c379efeb",
        replacementHex = "10402de99af9ffeb0210a0e31040bde81efcffea",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_5 -> MainCanvas.BuyDiamondsSuccessed(5)",
        rva = 0x1119234,
        fileOffset = 0x1119234,
        verifyHex = "10402de950409fe504408fe00000d4e5000050e30400001a40009fe500009fe7a979efeb",
        replacementHex = "10402de980f9ffeb0510a0e31040bde804fcffea",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_10 -> MainCanvas.BuyDiamondsSuccessed(10)",
        rva = 0x111929c,
        fileOffset = 0x111929c,
        verifyHex = "10402de950409fe504408fe00000d4e5000050e30400001a40009fe500009fe78f79efeb",
        replacementHex = "10402de966f9ffeb0a10a0e31040bde8eafbffea",
    ),
)

@Suppress("unused")
val ninjaArashi3FreeInAppPurchasesPatch = rawResourcePatch(
    name = "Free In-App Purchases",
    description = "Every shop button grants its item with no Play Billing sheet and no " +
        "payment: remove-ads becomes owned and the four diamond packs pay out 1,000 / 2,500 " +
        "/ 7,500 / 20,000 gems. Works offline.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_NINJA_ARASHI_3)

    execute {
        applyNativeEdits(
            patchName = PATCH_NAME,
            targets = listOf(
                AbiEdits("arm64-v8a", ARM64_ANCHORS),
                AbiEdits("armeabi-v7a", ARM32_ANCHORS),
            ),
        )
        println(
            "$PATCH_NAME: the five ShopPanel buttons now run the game's own" +
                " MainCanvas grant path on every shipped ABI (static in-place edit," +
                " no store contact, no launch code).",
        )
    }
}
