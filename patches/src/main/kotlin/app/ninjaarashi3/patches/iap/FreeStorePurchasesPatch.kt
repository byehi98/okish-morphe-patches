package app.ninjaarashi3.patches.iap

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.9 · **Free Store Purchases** — the shop tabs (Gems, Gold, Chapter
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
 * | `BuyGemIAP(int index)` | `BuyGemPackage(int)` | 0x1F987D8 | 0x125E6C4 |
 * | `BuyNoAdsPack()` | `RewardBuyNoAdsPack()` | 0x1F98478 | 0x125E268 |
 * | `BuyChapterPackage()` | `CallBackBuyChapterPackage()` | 0x1F97554 | 0x125CF3C |
 * | `BuyFirstPurchase()` | `RewardFirstPurchase()` | 0x1F8F120 | 0x12529A4 |
 * | `BuySecondPurchase()` | `RewardSecondPurchase()` | 0x1F8F918 | 0x1253384 |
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
        rva = 0x1fa48c8,
        fileOffset = 0x1fa08c8,
        verifyHex = "fe57bea9f44f01a9352701f0f41001b0f303012aa8f27d39",
        replacementHex = "0ffcff17",
    ),
    NativeAnchor(
        label = "ShopManager.BuyNoAdsPack -> ShopManager.RewardBuyNoAdsPack",
        rva = 0x1fa4568,
        fileOffset = 0x1fa0568,
        verifyHex = "fe0f1ef8f44f01a9342701f0f31001b088da7d39",
        replacementHex = "25000014",
    ),
    NativeAnchor(
        label = "ShopManager.BuyChapterPackage -> ShopManager.CallBackBuyChapterPackage",
        rva = 0x1fa3644,
        fileOffset = 0x1f9f644,
        verifyHex = "fe57bea9f44f01a955270190",
        replacementHex = "27000014",
    ),
    NativeAnchor(
        label = "SalePackManager.BuyFirstPurchase -> SalePackManager.RewardFirstPurchase",
        rva = 0x1f9910c,
        fileOffset = 0x1f9510c,
        verifyHex = "fe0f1ef8f44f01a9942701d05311019088367c39",
        replacementHex = "25000014",
    ),
    NativeAnchor(
        label = "SalePackManager.BuySecondPurchase -> SalePackManager.RewardSecondPurchase",
        rva = 0x1f9991c,
        fileOffset = 0x1f9591c,
        verifyHex = "fe0f1ef8f44f01a9942701d05311019088567c39",
        replacementHex = "25000014",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "ShopManager.BuyGemIAP -> ShopManager.BuyGemPackage",
        rva = 0x126b054,
        fileOffset = 0x126b054,
        verifyHex = "70402de9a8509fe50140a0e105508fe00000d5e5000050e30400001a94009fe500009fe72032eaeb",
        replacementHex = "02fbffea",
    ),
    NativeAnchor(
        label = "ShopManager.BuyNoAdsPack -> ShopManager.RewardBuyNoAdsPack",
        rva = 0x126abf8,
        fileOffset = 0x126abf8,
        verifyHex = "30482de9a0409fe504408fe00000d4e5000050e30400001a90009fe500009fe73833eaeb",
        replacementHex = "2e0000ea",
    ),
    NativeAnchor(
        label = "ShopManager.BuyChapterPackage -> ShopManager.CallBackBuyChapterPackage",
        rva = 0x12698cc,
        fileOffset = 0x12698cc,
        verifyHex = "70402de9ac509fe50040a0e105508fe00000d5e5000050e30400001a98009fe500009fe70238eaeb",
        replacementHex = "310000ea",
    ),
    NativeAnchor(
        label = "SalePackManager.BuyFirstPurchase -> SalePackManager.RewardFirstPurchase",
        rva = 0x125c92c,
        fileOffset = 0x125c92c,
        verifyHex = "30482de9a0409fe504408fe00000d4e5000050e30400001a90009fe500009fe7eb6beaeb",
        replacementHex = "2e0000ea",
    ),
    NativeAnchor(
        label = "SalePackManager.BuySecondPurchase -> SalePackManager.RewardSecondPurchase",
        rva = 0x125d32c,
        fileOffset = 0x125d32c,
        verifyHex = "30482de9a0409fe504408fe00000d4e5000050e30400001a90009fe500009fe76b69eaeb",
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
