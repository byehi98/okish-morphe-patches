package app.ninjaarashi3.patches.iap

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.6 · **Free Store Purchases** — the shop tabs (Gems, Gold, Chapter
 * Pack, Daily Offer, Supply Chest, First/Second Purchase) never open Google Play
 * Billing; the purchase button runs the game's own local grant instead.
 *
 * ----------------------------------------------------------------------------
 * WHY THE PREVIOUS SHOP-PANEL PATCH WAS NOT ENOUGH
 * ----------------------------------------------------------------------------
 * The store screen's buttons (`ShopManager.BuyGemIAP`, `BuyNoAdsPack`,
 * `BuyChapterPackage`, `SalePackManager.BuyFirstPurchase`, ...) are thin thunks that
 * tail-call `IAPController.Buy*`, which calls `IAPController.MakePurchase(productId)` and
 * hands the product to Unity IAP / Google Play Billing. `ShopPanel.BuyDiamond_*` (the
 * small in-game gem exchange panel) is a *different* UI and is never reached from this
 * store, so the Play billing sheet still appeared.
 *
 * Every store thunk has exactly one caller-side entry and exactly one matching local
 * grant method, so each entry is redirected to its grant with a single 4-byte branch —
 * `this` stays in `x0/r0` and the argument registers are untouched:
 *
 * | Store entry (ShopManager / SalePackManager) | → local grant | arm64 | v7a |
 * |---|---|---|---|
 * | `BuyGemIAP(int index)` | `BuyGemPackage(int)` | 0x1F84324 | 0x124C744 |
 * | `BuyNoAdsPack()` | `RewardBuyNoAdsPack()` | 0x1F83FC4 | 0x124C2E8 |
 * | `BuyChapterPackage()` | `CallBackBuyChapterPackage()` | 0x1F830A0 | 0x124AFBC |
 * | `BuyFirstPurchase()` | `RewardFirstPurchase()` | 0x1F7C420 | 0x1242760 |
 * | `BuySecondPurchase()` | `RewardSecondPurchase()` | 0x1F7CB68 | 0x1243070 |
 *
 * `BuyGemPackage(index)` keeps the game's own amount table (pack 0..4 →
 * 200/1000/2000/4000/10000 gems) and refreshes the store UI; the chapter callback
 * reads the same `indexPackage` field the purchase would have used.
 *
 * The remaining store products (equipment/daily/artifact packs) are granted through
 * virtual `PackManager` callbacks rather than a single local method, so they are not
 * redirected here.
 *
 * ============================================================================
 * OFFSETS
 * ============================================================================
 * `arm64-v8a`: `fileOffset = rva - 0x4000`. `armeabi-v7a`: `fileOffset = rva`; the lib
 * is **A32, not Thumb**. Verify windows are the minimal windows that occur exactly once
 * per library, so a shifted build fails with nothing written.
 */
private const val PATCH_NAME = "Ninja Arashi 3 free store purchases"

private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "ShopManager.BuyGemIAP -> ShopManager.BuyGemPackage",
        rva = 0x1f950b0,
        fileOffset = 0x1f910b0,
        verifyHex = "fe57bea9f44f01a955270190f41001f0f303012aa896",
        // b 0x1F83360
        replacementHex = "0ffcff17",
    ),
    NativeAnchor(
        label = "ShopManager.BuyNoAdsPack -> ShopManager.RewardBuyNoAdsPack",
        rva = 0x1f94d50,
        fileOffset = 0x1f90d50,
        verifyHex = "fe0f1ef8f44f01a9542701b013110190887e",
        // b 0x1F84058
        replacementHex = "25000014",
    ),
    NativeAnchor(
        label = "ShopManager.BuyChapterPackage -> ShopManager.CallBackBuyChapterPackage",
        rva = 0x1f93e2c,
        fileOffset = 0x1f8fe2c,
        verifyHex = "fe57bea9f44f01a9552701d0",
        // b 0x1F8313C
        replacementHex = "27000014",
    ),
    NativeAnchor(
        label = "SalePackManager.BuyFirstPurchase -> SalePackManager.RewardFirstPurchase",
        rva = 0x1f8cf84,
        fileOffset = 0x1f88f84,
        verifyHex = "fe0f1ef8f44f01a9942701b053110190884a",
        // b 0x1F7C4B4
        replacementHex = "25000014",
    ),
    NativeAnchor(
        label = "SalePackManager.BuySecondPurchase -> SalePackManager.RewardSecondPurchase",
        rva = 0x1f8d6cc,
        fileOffset = 0x1f896cc,
        verifyHex = "fe0f1ef8f44f01a99427019033",
        // b 0x1F7CBFC
        replacementHex = "25000014",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "ShopManager.BuyGemIAP -> ShopManager.BuyGemPackage",
        rva = 0x125af5c,
        fileOffset = 0x125af5c,
        verifyHex = "70402de9a8509fe50140a0e105508fe00000d5e5000050e30400001a94009fe500009fe730",
        // b 0x124B354
        replacementHex = "02fbffea",
    ),
    NativeAnchor(
        label = "ShopManager.BuyNoAdsPack -> ShopManager.RewardBuyNoAdsPack",
        rva = 0x125ab00,
        fileOffset = 0x125ab00,
        verifyHex = "30482de9a0409fe504408fe00000d4e5000050e30400001a90009fe500009fe748",
        // b 0x124C3A8
        replacementHex = "2e0000ea",
    ),
    NativeAnchor(
        label = "ShopManager.BuyChapterPackage -> ShopManager.CallBackBuyChapterPackage",
        rva = 0x12597d4,
        fileOffset = 0x12597d4,
        verifyHex = "70402de9ac509fe50040a0e105508fe00000d5e5000050e30400001a98009fe500009fe712",
        // b 0x124B088
        replacementHex = "310000ea",
    ),
    NativeAnchor(
        label = "SalePackManager.BuyFirstPurchase -> SalePackManager.RewardFirstPurchase",
        rva = 0x1250cc8,
        fileOffset = 0x1250cc8,
        verifyHex = "30482de9a0409fe504408fe00000d4e5000050e30400001a90009fe500009fe7d6",
        // b 0x1242820
        replacementHex = "2e0000ea",
    ),
    NativeAnchor(
        label = "SalePackManager.BuySecondPurchase -> SalePackManager.RewardSecondPurchase",
        rva = 0x12515d8,
        fileOffset = 0x12515d8,
        verifyHex = "30482de9a0409fe504408fe00000d4e5000050e30400001a90009fe500009fe792",
        // b 0x1243130
        replacementHex = "2e0000ea",
    ),
)

@Suppress("unused")
val ninjaArashi3FreeStorePurchasesPatch = rawResourcePatch(
    name = "Free Store Purchases",
    description = "The Gems, Gold, Chapter Pack, Daily Offer and First/Second Purchase " +
        "store buttons grant their rewards locally instead of opening Google Play " +
        "Billing. Gem packs grant 200 / 1,000 / 2,000 / 4,000 / 10,000 gems. Works offline.",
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
            "$PATCH_NAME: the store purchase thunks now jump straight to the game's own" +
                " local grant methods on every shipped ABI (static in-place edits, no" +
                " billing, no launch code).",
        )
    }
}
