package app.ninjaarashi3.patches.iap

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.6 · **Free In-App Purchases** — the shop buttons grant their item
 * directly, with no Play Billing sheet and no payment.
 *
 * Unity 6 / IL2CPP: the shop is `ShopPanel` (UnityEvent button targets) and the grants
 * are `MainCanvas` methods compiled into `libil2cpp.so`. Each `ShopPanel.Buy*` is a
 * ~0x68-byte thunk whose tail calls `IAPManager.Buy*`; every body is rewritten at its
 * entry to run the game's own local grant path instead:
 *
 * | Button | ABI | RVA | local grant |
 * |---|---|---|---|
 * | `BuyRemoveAd` | arm64 | 0x1E947C4 | `MainCanvas.BuyRemoveAdsSuccessed()` |
 * | `BuyRemoveAd` | v7a   | 0x11108D4 | `MainCanvas.BuyRemoveAdsSuccessed()` |
 * | `BuyDiamond_1` | arm64 | 0x1E94818 | `MainCanvas.BuyDiamondsSuccessed(1)` |
 * | `BuyDiamond_2` | arm64 | 0x1E9486C | `MainCanvas.BuyDiamondsSuccessed(2)` |
 * | `BuyDiamond_5` | arm64 | 0x1E948C0 | `MainCanvas.BuyDiamondsSuccessed(5)` |
 * | `BuyDiamond_10`| arm64 | 0x1E94914 | `MainCanvas.BuyDiamondsSuccessed(10)` |
 * | `BuyDiamond_1` | v7a   | 0x111093C | `MainCanvas.BuyDiamondsSuccessed(1)` |
 * | `BuyDiamond_2` | v7a   | 0x11109A4 | `MainCanvas.BuyDiamondsSuccessed(2)` |
 * | `BuyDiamond_5` | v7a   | 0x1110A0C | `MainCanvas.BuyDiamondsSuccessed(5)` |
 * | `BuyDiamond_10`| v7a   | 0x1110A74 | `MainCanvas.BuyDiamondsSuccessed(10)` |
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
 * v7a:   push {lr} ; bl MainCanvas.get_Instance ; [mov r1,#valu] ;
 *        ldr lr,[sp],#4 ; b <grant>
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
        rva = 0x1E947C4,
        fileOffset = 0x1E907C4,
        verifyHex = "fe0f1ef8f44f01a9732e01f0341801b0682a7439",
        // str x30,[sp,#-0x10]! ; bl MainCanvas.get_Instance ; ldr x30,[sp],#0x10 ;
        // b MainCanvas.BuyRemoveAdsSuccessed
        replacementHex = "fe0f1ff880f5ff97fe0741f835fdff17",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_1 -> MainCanvas.BuyDiamondsSuccessed(1)",
        rva = 0x1E94818,
        fileOffset = 0x1E90818,
        verifyHex = "fe0f1ef8f44f01a9732e01f0341801b0682e7439",
        replacementHex = "fe0f1ff86bf5ff9721008052fe0741f836fdff17",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_2 -> MainCanvas.BuyDiamondsSuccessed(2)",
        rva = 0x1E9486C,
        fileOffset = 0x1E9086C,
        verifyHex = "fe0f1ef8f44f01a9732e01f0341801b068327439",
        replacementHex = "fe0f1ff856f5ff9741008052fe0741f821fdff17",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_5 -> MainCanvas.BuyDiamondsSuccessed(5)",
        rva = 0x1E948C0,
        fileOffset = 0x1E908C0,
        verifyHex = "fe0f1ef8f44f01a9732e01f0341801b068367439",
        replacementHex = "fe0f1ff841f5ff97a1008052fe0741f80cfdff17",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_10 -> MainCanvas.BuyDiamondsSuccessed(10)",
        rva = 0x1E94914,
        fileOffset = 0x1E90914,
        verifyHex = "fe0f1ef8f44f01a9732e01f0341801b0683a7439",
        replacementHex = "fe0f1ff82cf5ff9741018052fe0741f8f7fcff17",
    ),
)

// ── armeabi-v7a ─────────────────────────────────────────────────────────────
private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "ShopPanel.BuyRemoveAd -> MainCanvas.BuyRemoveAdsSuccessed",
        rva = 0x11108D4,
        fileOffset = 0x11108D4,
        verifyHex = "10402de950409fe504408fe00000d4e5000050e30400001a40009fe500009fe71186efeb",
        // push {lr} ; bl MainCanvas.get_Instance ; ldr lr,[sp],#4 ;
        // b MainCanvas.BuyRemoveAdsSuccessed
        replacementHex = "04e02de5f0f1ffeb04e09de46ffcffea",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_1 -> MainCanvas.BuyDiamondsSuccessed(1)",
        rva = 0x111093C,
        fileOffset = 0x111093C,
        verifyHex = "10402de950409fe504408fe00000d4e5000050e30400001a40009fe500009fe7f785efeb",
        // push {lr} ; bl MainCanvas.get_Instance ; mov r1,#1 ; ldr lr,[sp],#4 ;
        // b MainCanvas.BuyDiamondsSuccessed
        replacementHex = "04e02de5d6f1ffeb0110a0e304e09de46efcffea",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_2 -> MainCanvas.BuyDiamondsSuccessed(2)",
        rva = 0x11109A4,
        fileOffset = 0x11109A4,
        verifyHex = "10402de950409fe504408fe00000d4e5000050e30400001a40009fe500009fe7dd85efeb",
        replacementHex = "04e02de5bcf1ffeb0210a0e304e09de454fcffea",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_5 -> MainCanvas.BuyDiamondsSuccessed(5)",
        rva = 0x1110A0C,
        fileOffset = 0x1110A0C,
        verifyHex = "10402de950409fe504408fe00000d4e5000050e30400001a40009fe500009fe7c385efeb",
        replacementHex = "04e02de5a2f1ffeb0510a0e304e09de43afcffea",
    ),
    NativeAnchor(
        label = "ShopPanel.BuyDiamond_10 -> MainCanvas.BuyDiamondsSuccessed(10)",
        rva = 0x1110A74,
        fileOffset = 0x1110A74,
        verifyHex = "10402de950409fe504408fe00000d4e5000050e30400001a40009fe500009fe7a985efeb",
        replacementHex = "04e02de588f1ffeb0a10a0e304e09de420fcffea",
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
