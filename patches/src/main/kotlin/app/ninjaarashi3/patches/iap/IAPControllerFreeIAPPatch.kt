package app.ninjaarashi3.patches.iap

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.9 · **Free IAP Entry Redirects** — every remaining path from the
 * store into `IAPController.Buy*` (and therefore into `MakePurchase` → Unity IAP →
 * Google Play Billing) runs the game's own local grant instead.
 *
 * ----------------------------------------------------------------------------
 * WHY THIS EXISTS ON TOP OF "FREE STORE PURCHASES"
 * ----------------------------------------------------------------------------
 * `FreeStorePurchasesPatch` rewrites the five shop *wrappers* (Gem, No Ads, Chapter,
 * First/Second Purchase) to their local grant methods. That covers the Gems, Gold,
 * Chapter Pack and First/Second Purchase tabs, but not every UI entry:
 *
 * * **Daily Offer** calls `IAPController.BuyDailyPackage(index)` directly, so the
 *   wrapper-layer patch never sees it and the Play billing sheet still appears.
 * * **Battle Pass**, **artifact flash sale** and the **equipment packs** likewise
 *   reach `IAPController.Buy*` without passing through those five wrappers.
 * * The wrappers themselves are only one indirection away from `IAPController`, so
 *   a future UI path (or a changed call site) re-opens billing. Redirecting the
 *   `IAPController.Buy*` entries closes the layer below the wrappers.
 *
 * Each function is replaced at its first instruction with a position-independent
 * stub that loads the owning singleton (ShopManager / DailyPackageContainer /
 * BattlePass) exactly the way the game's own `OnPurchasePendingHandler` does, then
 * tail-branches to the matching grant. Arguments are preserved unless noted:
 *
 * | `IAPController` entry | → local grant | notes |
 * |---|---|---|
 * | `BuyGemProduct(int)` | `ShopManager.BuyGemPackage(int)` | same index space |
 * | `BuyDailyPackage(int)` | `DailyPackageContainer.Instance.dailyPackage[index].BuyPack()` | `dailyPackageOne..Five` sit at 0x20+8·i (arm64) / 0x10+4·i (v7a) |
 * | `BuyProductNoAds()` | `ShopManager.RewardBuyNoAdsPack()` | |
 * | `BuyFirstPurchase()` | `ShopManager.salePackManager.RewardFirstPurchase()` | |
 * | `BuySecondPurchase()` | `ShopManager.salePackManager.RewardSecondPurchase()` | |
 * | `BuyArtifactFlashSale(SalePackType)` | `SalePackManager.HandleArtifactFlashSalePurchase(type)` | static; type moved from `w1/r1` to `w0/r0` |
 * | `BuyBattlePass()` | `BattlePass.RewardBuyBattlePassPremium()` | |
 * | `BuyBlue/Epic/ExtraEquipmentPackage()` | `ShopManager.equipmentPackageManager.BuyPack()` | grants the variant selected by the manager's own flags |
 *
 * Singleton loads are static-field chains: `klass → static_fields → Instance`. The
 * class pointer is read from the metadata slot instead of calling the class-init
 * helper, which is safe here because every one of these MonoBehaviours assigns
 * `Instance` in `Awake` before any store button can be pressed. `BuyDailyPackage`
 * additionally uses the `DailyPackageManager` instance it receives, whose overridden
 * `BuyPack()` is the same method the game dispatches virtually.
 *
 * The equipment redirect is safe because `EquipmentPackageManager.BuyPack()` itself never
 * calls back into `IAPController`: it grants through the base `PackManager.BuyPack()`
 * reward loop, then disables/saves the pack (`CloudSaving.SetBool/SetInt/SetString`).
 * That is exactly the method the purchase-success handler dispatches virtually, so
 * redirecting the entry produces the same grant with no recursion. The Supply Chest,
 * the other in-game surface for equipment, spends keys/gems and never reaches billing.
 *
 * ============================================================================
 * OFFSETS
 * ============================================================================
 * `arm64-v8a`: `fileOffset = rva - 0x4000`. `armeabi-v7a`: `fileOffset = rva`; the
 * lib is **A32, not Thumb**. `adrp`/literals use link-time addresses, so the stubs
 * are base-independent. Verify windows are the minimal windows that occur exactly
 * once per library, so a shifted build fails with nothing written.
 */
private const val PATCH_NAME = "Ninja Arashi 3 free IAP entries"

private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "IAPController.BuyGemProduct -> ShopManager.BuyGemPackage",
        rva = 0x1eddf50,
        fileOffset = 0x1ed9f50,
        verifyHex = "fe57bea9f44f01a9752d01d0f403012af30300aaa86e6339",
        replacementHex = "081701d0083940f9080140f9085d40f9000140f968160314",
    ),
    NativeAnchor(
        label = "IAPController.BuyDailyPackage -> DailyPackageManager.BuyPack",
        rva = 0x1edeb80,
        fileOffset = 0x1edab80,
        verifyHex = "fe57bea9f44f01a9752d01b0f403012af30300aaa8726339c8000037001701f0",
        replacementHex = "081701f0087546f9080140f9085d40f9000140f929100011005869f880cf0214",
    ),
    NativeAnchor(
        label = "IAPController.BuyProductNoAds -> ShopManager.RewardBuyNoAdsPack",
        rva = 0x1edecc0,
        fileOffset = 0x1edacc0,
        verifyHex = "fe57bea9f44f01a9752d01b0141701f0f30300aaa8766339",
        replacementHex = "081701b0083940f9080140f9085d40f9000140f94a160314",
    ),
    NativeAnchor(
        label = "IAPController.BuyFirstPurchase -> SalePackManager.RewardFirstPurchase",
        rva = 0x1eded20,
        fileOffset = 0x1edad20,
        verifyHex = "fe57bea9f44f01a9752d01b0141701f0f30300aaa87a6339946246f9",
        replacementHex = "081701b0083940f9080140f9085d40f9000140f900c040f91ae90214",
    ),
    NativeAnchor(
        label = "IAPController.BuySecondPurchase -> SalePackManager.RewardSecondPurchase",
        rva = 0x1eded80,
        fileOffset = 0x1edad80,
        verifyHex = "fe57bea9f44f01a9752d01b0141701f0f30300aaa87e6339946246f9",
        replacementHex = "081701b0083940f9080140f9085d40f9000140f900c040f906eb0214",
    ),
    NativeAnchor(
        label = "IAPController.BuyArtifactFlashSale -> SalePackManager.HandleArtifactFlashSalePurchase",
        rva = 0x1edede0,
        fileOffset = 0x1edade0,
        verifyHex = "fe57bea9f44f01a9752d01b0f403012af30300aaa8826339",
        replacementHex = "e003012ae6040314",
    ),
    NativeAnchor(
        label = "IAPController.BuyBattlePass -> BattlePass.RewardBuyBattlePassPremium",
        rva = 0x1edf148,
        fileOffset = 0x1edb148,
        verifyHex = "fe57bea9f44f01a9752d0190141701d0f30300aaa88a6339",
        replacementHex = "081701d0087146f9080140f9085d40f9000140f9961a0214",
    ),
    NativeAnchor(
        label = "IAPController.BuyBlueEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1edf1a8,
        fileOffset = 0x1edb1a8,
        verifyHex = "fe57bea9f44f01a9752d0190141701d0f30300aaa88e6339946246f9",
        replacementHex = "08170190083940f9080140f9085d40f9000140f900c840f991d30214",
    ),
    NativeAnchor(
        label = "IAPController.BuyEpicEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1edf208,
        fileOffset = 0x1edb208,
        verifyHex = "fe57bea9f44f01a9752d0190141701d0f30300aaa8926339946246f9",
        replacementHex = "08170190083940f9080140f9085d40f9000140f900c840f979d30214",
    ),
    NativeAnchor(
        label = "IAPController.BuyExtraEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1edf268,
        fileOffset = 0x1edb268,
        verifyHex = "fe57bea9f44f01a9752d0190141701d0f30300aaa8966339946246f9",
        replacementHex = "08170190083940f9080140f9085d40f9000140f900c840f961d30214",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "IAPController.BuyGemProduct -> ShopManager.BuyGemPackage",
        rva = 0x1166d88,
        fileOffset = 0x1166d88,
        verifyHex = "70402de93c619fe50040a0e10150a0e106608fe00000d6e5000050e30400001a24019fe500009fe7d242eeeb",
        replacementHex = "10809fe508808fe0008098e55c8098e5000098e5b00b04ea64f37a02",
    ),
    NativeAnchor(
        label = "IAPController.BuyDailyPackage -> DailyPackageManager.BuyPack",
        rva = 0x1167c38,
        fileOffset = 0x1167c38,
        verifyHex = "70402de93c619fe50040a0e10150a0e106608fe00000d6e5000050e30400001a24019fe500009fe7263feeeb",
        replacementHex = "18809fe508808fe0008098e55c8098e5000098e5041081e2010190e7d2af03eaa0b77a02",
    ),
    NativeAnchor(
        label = "IAPController.BuyProductNoAds -> ShopManager.RewardBuyNoAdsPack",
        rva = 0x1167d9c,
        fileOffset = 0x1167d9c,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7ce3eeeeb",
        replacementHex = "10809fe508808fe0008098e55c8098e5000098e5c00b04ea50e37a02",
    ),
    NativeAnchor(
        label = "IAPController.BuyFirstPurchase -> SalePackManager.RewardFirstPurchase",
        rva = 0x1167e0c,
        fileOffset = 0x1167e0c,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7b23eeeeb",
        replacementHex = "14809fe508808fe0008098e55c8098e5000098e5cc0090e5f0d203eae0e27a02",
    ),
    NativeAnchor(
        label = "IAPController.BuySecondPurchase -> SalePackManager.RewardSecondPurchase",
        rva = 0x1167e7c,
        fileOffset = 0x1167e7c,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7963eeeeb",
        replacementHex = "14809fe508808fe0008098e55c8098e5000098e5cc0090e554d503ea70e27a02",
    ),
    NativeAnchor(
        label = "IAPController.BuyArtifactFlashSale -> SalePackManager.HandleArtifactFlashSalePurchase",
        rva = 0x1167eec,
        fileOffset = 0x1167eec,
        verifyHex = "70402de99c619fe50040a0e10150a0e106608fe00000d6e5000050e30400001a",
        replacementHex = "0100a0e1aef503ea",
    ),
    NativeAnchor(
        label = "IAPController.BuyBattlePass -> BattlePass.RewardBuyBattlePassPremium",
        rva = 0x11682a4,
        fileOffset = 0x11682a4,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe78c3deeeb",
        replacementHex = "10809fe508808fe0008098e55c8098e5000098e50fb802eab0a97a02",
    ),
    NativeAnchor(
        label = "IAPController.BuyBlueEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1168314,
        fileOffset = 0x1168314,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7703deeeb",
        replacementHex = "14809fe508808fe0008098e55c8098e5000098e5d40090e550b603ead8dd7a02",
    ),
    NativeAnchor(
        label = "IAPController.BuyEpicEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1168384,
        fileOffset = 0x1168384,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7543deeeb",
        replacementHex = "14809fe508808fe0008098e55c8098e5000098e5d40090e534b603ea68dd7a02",
    ),
    NativeAnchor(
        label = "IAPController.BuyExtraEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x11683f4,
        fileOffset = 0x11683f4,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7383deeeb",
        replacementHex = "14809fe508808fe0008098e55c8098e5000098e5d40090e518b603eaf8dc7a02",
    ),
)

@Suppress("unused")
val ninjaArashi3IapControllerFreeIapPatch = rawResourcePatch(
    name = "Free IAP Entries",
    description = "Daily Offer, Battle Pass, artifact flash-sale and equipment-pack buttons " +
        "grant their rewards locally instead of opening Google Play Billing, and the " +
        "remaining IAPController purchase entries are redirected to the game's own grant " +
        "methods. Works offline.",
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
            "$PATCH_NAME: IAPController purchase entries now jump straight to the" +
                " game's own local grant methods on every shipped ABI (static" +
                " in-place edits, no billing, no launch code).",
        )
    }
}
