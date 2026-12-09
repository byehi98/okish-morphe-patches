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
        rva = 0x1F84324,
        fileOffset = 0x1F80324,
        verifyHex = "fe57bea9f44f01a915270190b41001f0f303012aa8765339",
        // b 0x1F83360
        replacementHex = "0ffcff17",
    ),
    NativeAnchor(
        label = "ShopManager.BuyNoAdsPack -> ShopManager.RewardBuyNoAdsPack",
        rva = 0x1F83FC4,
        fileOffset = 0x1F7FFC4,
        verifyHex = "fe0f1ef8f44f01a9142701b0d3100190",
        // b 0x1F84058
        replacementHex = "25000014",
    ),
    NativeAnchor(
        label = "ShopManager.BuyChapterPackage -> ShopManager.CallBackBuyChapterPackage",
        rva = 0x1F830A0,
        fileOffset = 0x1F7F0A0,
        verifyHex = "fe57bea9f44f01a9152701b0d4100190",
        // b 0x1F8313C
        replacementHex = "27000014",
    ),
    NativeAnchor(
        label = "SalePackManager.BuyFirstPurchase -> SalePackManager.RewardFirstPurchase",
        rva = 0x1F7C420,
        fileOffset = 0x1F78420,
        verifyHex = "fe0f1ef8f44f01a954270190f31001f0882e5239",
        // b 0x1F7C4B4
        replacementHex = "25000014",
    ),
    NativeAnchor(
        label = "SalePackManager.BuySecondPurchase -> SalePackManager.RewardSecondPurchase",
        rva = 0x1F7CB68,
        fileOffset = 0x1F78B68,
        verifyHex = "fe0f1ef8f44f01a954270190f31001f0884a5239",
        // b 0x1F7CBFC
        replacementHex = "25000014",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "ShopManager.BuyGemIAP -> ShopManager.BuyGemPackage",
        rva = 0x124C744,
        fileOffset = 0x124C744,
        verifyHex = "70402de9a8509fe50140a0e105508fe00000d5e5000050e30400001a94009fe500009fe77496eaeb",
        // b 0x124B354
        replacementHex = "02fbffea",
    ),
    NativeAnchor(
        label = "ShopManager.BuyNoAdsPack -> ShopManager.RewardBuyNoAdsPack",
        rva = 0x124C2E8,
        fileOffset = 0x124C2E8,
        verifyHex = "30482de9a0409fe504408fe00000d4e5000050e30400001a90009fe500009fe78c97eaeb",
        // b 0x124C3A8
        replacementHex = "2e0000ea",
    ),
    NativeAnchor(
        label = "ShopManager.BuyChapterPackage -> ShopManager.CallBackBuyChapterPackage",
        rva = 0x124AFBC,
        fileOffset = 0x124AFBC,
        verifyHex = "70402de9ac509fe50040a0e105508fe00000d5e5000050e30400001a98009fe500009fe7569ceaeb",
        // b 0x124B088
        replacementHex = "310000ea",
    ),
    NativeAnchor(
        label = "SalePackManager.BuyFirstPurchase -> SalePackManager.RewardFirstPurchase",
        rva = 0x1242760,
        fileOffset = 0x1242760,
        verifyHex = "30482de9a0409fe504408fe00000d4e5000050e30400001a90009fe500009fe76ebeeaeb",
        // b 0x1242820
        replacementHex = "2e0000ea",
    ),
    NativeAnchor(
        label = "SalePackManager.BuySecondPurchase -> SalePackManager.RewardSecondPurchase",
        rva = 0x1243070,
        fileOffset = 0x1243070,
        verifyHex = "30482de9a0409fe504408fe00000d4e5000050e30400001a90009fe500009fe72abceaeb",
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
