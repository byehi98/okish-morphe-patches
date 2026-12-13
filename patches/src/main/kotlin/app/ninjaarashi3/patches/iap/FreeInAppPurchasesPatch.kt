package app.ninjaarashi3.patches.iap

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.8 · **Free In-App Purchases** — the shop buttons grant their item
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
        rva = 0x1e9df2c,
        fileOffset = 0x1e99f2c,
        verifyHex = "fe0f1ef8f44f01a9132f01f0d418019068aa6f39",
        // str x30,[sp,#-0x10]! ; bl get_Instance ; ldr x30,[sp],#0x10 ; b 0x1e9d408
        replacementHex = "fe0f1ff880f5ff97fe0741f834fdff17",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_1 -> MainCanvas.BuyDiamondsSuccessed(1)",
        rva = 0x1e9df80,
        fileOffset = 0x1e99f80,
        verifyHex = "fe0f1ef8f44f01a9132f01f0d418019068ae6f39",
        // str x30,[sp,#-0x10]! ; bl get_Instance ; mov w1, #1 ; ldr x30,[sp],#0x10 ; b 0x1e9d464
        replacementHex = "fe0f1ff86bf5ff9721008052fe0741f835fdff17",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_2 -> MainCanvas.BuyDiamondsSuccessed(2)",
        rva = 0x1e9dfd4,
        fileOffset = 0x1e99fd4,
        verifyHex = "fe0f1ef8f44f01a9132f01f0d418019068b26f39",
        // str x30,[sp,#-0x10]! ; bl get_Instance ; mov w1, #2 ; ldr x30,[sp],#0x10 ; b 0x1e9d464
        replacementHex = "fe0f1ff856f5ff9741008052fe0741f820fdff17",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_5 -> MainCanvas.BuyDiamondsSuccessed(5)",
        rva = 0x1e9e028,
        fileOffset = 0x1e9a028,
        verifyHex = "fe0f1ef8f44f01a9132f01d0b41801f068b66f39",
        // str x30,[sp,#-0x10]! ; bl get_Instance ; mov w1, #5 ; ldr x30,[sp],#0x10 ; b 0x1e9d464
        replacementHex = "fe0f1ff841f5ff97a1008052fe0741f80bfdff17",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_10 -> MainCanvas.BuyDiamondsSuccessed(10)",
        rva = 0x1e9e07c,
        fileOffset = 0x1e9a07c,
        verifyHex = "fe0f1ef8f44f01a9132f01d0b41801f068ba6f39",
        // str x30,[sp,#-0x10]! ; bl get_Instance ; mov w1, #10 ; ldr x30,[sp],#0x10 ; b 0x1e9d464
        replacementHex = "fe0f1ff82cf5ff9741018052fe0741f8f6fcff17",
    ),
)

// ── armeabi-v7a ─────────────────────────────────────────────────────────────
private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "ShopPanel.BuyRemoveAd -> MainCanvas.BuyRemoveAdsSuccessed",
        rva = 0x1115134,
        fileOffset = 0x1115134,
        verifyHex = "10402de950409fe504408fe00000d4e5000050e30400001a40009fe500009fe7eb85efeb",
        // push {r4,lr} ; bl get_Instance ; pop {r4,lr} ; b 0x1114304
        replacementHex = "10402de9f0f1ffeb1040bde86ffcffea",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_1 -> MainCanvas.BuyDiamondsSuccessed(1)",
        rva = 0x111519c,
        fileOffset = 0x111519c,
        verifyHex = "10402de950409fe504408fe00000d4e5000050e30400001a40009fe500009fe7d185efeb",
        // push {r4,lr} ; bl get_Instance ; mov r1, #1 ; pop {r4,lr} ; b 0x111436c
        replacementHex = "10402de9d6f1ffeb0110a0e31040bde86efcffea",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_2 -> MainCanvas.BuyDiamondsSuccessed(2)",
        rva = 0x1115204,
        fileOffset = 0x1115204,
        verifyHex = "10402de950409fe504408fe00000d4e5000050e30400001a40009fe500009fe7b785efeb",
        // push {r4,lr} ; bl get_Instance ; mov r1, #2 ; pop {r4,lr} ; b 0x111436c
        replacementHex = "10402de9bcf1ffeb0210a0e31040bde854fcffea",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_5 -> MainCanvas.BuyDiamondsSuccessed(5)",
        rva = 0x111526c,
        fileOffset = 0x111526c,
        verifyHex = "10402de950409fe504408fe00000d4e5000050e30400001a40009fe500009fe79d85efeb",
        // push {r4,lr} ; bl get_Instance ; mov r1, #5 ; pop {r4,lr} ; b 0x111436c
        replacementHex = "10402de9a2f1ffeb0510a0e31040bde83afcffea",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_10 -> MainCanvas.BuyDiamondsSuccessed(10)",
        rva = 0x11152d4,
        fileOffset = 0x11152d4,
        verifyHex = "10402de950409fe504408fe00000d4e5000050e30400001a40009fe500009fe78385efeb",
        // push {r4,lr} ; bl get_Instance ; mov r1, #10 ; pop {r4,lr} ; b 0x111436c
        replacementHex = "10402de988f1ffeb0a10a0e31040bde820fcffea",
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
