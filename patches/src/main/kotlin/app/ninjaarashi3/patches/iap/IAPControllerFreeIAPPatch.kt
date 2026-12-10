package app.ninjaarashi3.patches.iap

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.6 · **Free IAP Entry Redirects** — every remaining path from the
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
 * | `BuyDailyPackage(int)` | `DailyPackageContainer.Instance.dailyPackage[index].BuyPack()` | index + 4 selects `dailyPackageOne..Five` |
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
        rva = 0x1ee8894,
        fileOffset = 0x1ee4894,
        verifyHex = "fe57bea9f44f01a9b52c01b0f403012af30300aaa89a4b39",
        // adrp/ldr ShopManager.Instance; b 0x1F83360
        replacementHex = "481601b0083542f9080140f9085d40f9000140f911ae0214",
    ),
    NativeAnchor(
        label = "IAPController.BuyDailyPackage -> DailyPackageManager.BuyPack",
        rva = 0x1ee9480,
        fileOffset = 0x1ee5480,
        verifyHex = "fe57bea9f44f01a9b52c0190f403012af30300aaa89e4b39c8000037401601f0",
        // DailyPackageContainer.Instance; x0 = dailyPackage[index + 4]; b 0x1F770BC
        replacementHex = "481601f0088143f9080140f9085d40f9000140f929100011005869f8e1790214",
    ),
    NativeAnchor(
        label = "IAPController.BuyProductNoAds -> ShopManager.RewardBuyNoAdsPack",
        rva = 0x1ee95c0,
        fileOffset = 0x1ee55c0,
        verifyHex = "fe57bea9f44f01a9b52c0190541601f0f30300aaa8a24b39",
        // adrp/ldr ShopManager.Instance; b 0x1F84058
        replacementHex = "48160190083542f9080140f9085d40f9000140f904ae0214",
    ),
    NativeAnchor(
        label = "IAPController.BuyFirstPurchase -> SalePackManager.RewardFirstPurchase",
        rva = 0x1ee9620,
        fileOffset = 0x1ee5620,
        verifyHex = "fe57bea9f44f01a9b52c0190541601f0f30300aaa8a64b39946e43f9",
        // ShopManager.Instance -> salePackManager (+0x180); b 0x1F7C4B4
        replacementHex = "48160190083542f9080140f9085d40f9000140f900c040f9788e0214",
    ),
    NativeAnchor(
        label = "IAPController.BuySecondPurchase -> SalePackManager.RewardSecondPurchase",
        rva = 0x1ee9680,
        fileOffset = 0x1ee5680,
        verifyHex = "fe57bea9f44f01a9b52c0190541601f0f30300aaa8aa4b39946e43f9",
        // ShopManager.Instance -> salePackManager (+0x180); b 0x1F7CBFC
        replacementHex = "48160190083542f9080140f9085d40f9000140f900c040f932900214",
    ),
    NativeAnchor(
        label = "IAPController.BuyArtifactFlashSale -> SalePackManager.HandleArtifactFlashSalePurchase",
        rva = 0x1ee96e0,
        fileOffset = 0x1ee56e0,
        verifyHex = "fe57bea9f44f01a9b52c0190f403012af30300aaa8ae",
        // mov w0, w1 (SalePackType); b 0x1F80B0C (static)
        replacementHex = "e003012a6aa00214",
    ),
    NativeAnchor(
        label = "IAPController.BuyBattlePass -> BattlePass.RewardBuyBattlePassPremium",
        rva = 0x1ee9914,
        fileOffset = 0x1ee5914,
        verifyHex = "fe57bea9f44f01a9b52c0190541601f0f30300aaa8b64b39",
        // adrp/ldr BattlePass.Instance; b 0x1F4DE58
        replacementHex = "481601f0087d43f9080140f9085d40f9000140f929d40114",
    ),
    NativeAnchor(
        label = "IAPController.BuyBlueEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1ee9974,
        fileOffset = 0x1ee5974,
        verifyHex = "fe57bea9f44f01a9b52c0190541601f0f30300aaa8ba4b39946e43f9",
        // ShopManager.Instance -> equipmentPackageManager (+0x190); b 0x1F78724
        replacementHex = "48160190083542f9080140f9085d40f9000140f900c840f93f7e0214",
    ),
    NativeAnchor(
        label = "IAPController.BuyEpicEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1ee99d4,
        fileOffset = 0x1ee59d4,
        verifyHex = "fe57bea9f44f01a9b52c0190541601f0f30300aaa8be4b39946e43f9",
        // ShopManager.Instance -> equipmentPackageManager (+0x190); b 0x1F78724
        replacementHex = "48160190083542f9080140f9085d40f9000140f900c840f9277e0214",
    ),
    NativeAnchor(
        label = "IAPController.BuyExtraEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1ee9a34,
        fileOffset = 0x1ee5a34,
        verifyHex = "fe57bea9f44f01a9b52c0190541601f0f30300aaa8c24b39946e43f9",
        // ShopManager.Instance -> equipmentPackageManager (+0x190); b 0x1F78724
        replacementHex = "48160190083542f9080140f9085d40f9000140f900c840f90f7e0214",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "IAPController.BuyGemProduct -> ShopManager.BuyGemPackage",
        rva = 0x1178510,
        fileOffset = 0x1178510,
        verifyHex = "70402de93c619fe50040a0e10150a0e106608fe00000d6e5000050e30400001a24019fe500009fe7c2",
        // ldr/add ShopManager.Instance; b 0x124B354
        replacementHex = "10c09fe50cc08fe000c09ce55cc09ce500009ce5908503ea08f27902",
    ),
    NativeAnchor(
        label = "IAPController.BuyDailyPackage -> DailyPackageManager.BuyPack",
        rva = 0x1179374,
        fileOffset = 0x1179374,
        verifyHex = "70402de93c619fe50040a0e10150a0e106608fe00000d6e5000050e30400001a24019fe500009fe729",
        // DailyPackageContainer.Instance; r0 = dailyPackage[index + 4]; b 0x123B2DC
        replacementHex = "18c09fe50cc08fe000c09ce55cc09ce500009ce5041081e2010190e72b4103ea206f7a02",
    ),
    NativeAnchor(
        label = "IAPController.BuyProductNoAds -> ShopManager.RewardBuyNoAdsPack",
        rva = 0x11794d8,
        fileOffset = 0x11794d8,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7d1f3",
        // ldr/add ShopManager.Instance; b 0x124C3A8
        replacementHex = "10c09fe50cc08fe000c09ce55cc09ce500009ce5b38503ea40e27902",
    ),
    NativeAnchor(
        label = "IAPController.BuyFirstPurchase -> SalePackManager.RewardFirstPurchase",
        rva = 0x1179548,
        fileOffset = 0x1179548,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7b5f3",
        // ShopManager.Instance -> salePackManager (+0xCC); b 0x1242820
        replacementHex = "14c09fe50cc08fe000c09ce55cc09ce500009ce5cc0090e5085e03ead0e17902",
    ),
    NativeAnchor(
        label = "IAPController.BuySecondPurchase -> SalePackManager.RewardSecondPurchase",
        rva = 0x11795b8,
        fileOffset = 0x11795b8,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe799f3",
        // ShopManager.Instance -> salePackManager (+0xCC); b 0x1243130
        replacementHex = "14c09fe50cc08fe000c09ce55cc09ce500009ce5cc0090e5306003ea60e17902",
    ),
    NativeAnchor(
        label = "IAPController.BuyArtifactFlashSale -> SalePackManager.HandleArtifactFlashSalePurchase",
        rva = 0x1179628,
        fileOffset = 0x1179628,
        verifyHex = "70402de90c619fe50040a0e10150a0e106608fe00000d6e5000050e30400001af4009fe500009fe77cf3",
        // mov r0, r1 (SalePackType); b 0x1247EE0 (static)
        replacementHex = "0100a0e12e7403ea",
    ),
    NativeAnchor(
        label = "IAPController.BuyBattlePass -> BattlePass.RewardBuyBattlePassPremium",
        rva = 0x117989c,
        fileOffset = 0x117989c,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7e0f2",
        // ldr/add BattlePass.Instance; b 0x12021BC
        replacementHex = "10c09fe50cc08fe000c09ce55cc09ce500009ce5a05b02eaf4697a02",
    ),
    NativeAnchor(
        label = "IAPController.BuyBlueEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x117990c,
        fileOffset = 0x117990c,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7c4",
        // ShopManager.Instance -> equipmentPackageManager (+0xD4); b 0x123D3AC
        replacementHex = "14c09fe50cc08fe000c09ce55cc09ce500009ce5d40090e5fa4703ea0cde7902",
    ),
    NativeAnchor(
        label = "IAPController.BuyEpicEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x117997c,
        fileOffset = 0x117997c,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7a8f2",
        // ShopManager.Instance -> equipmentPackageManager (+0xD4); b 0x123D3AC
        replacementHex = "14c09fe50cc08fe000c09ce55cc09ce500009ce5d40090e5de4703ea9cdd7902",
    ),
    NativeAnchor(
        label = "IAPController.BuyExtraEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x11799ec,
        fileOffset = 0x11799ec,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe78cf2",
        // ShopManager.Instance -> equipmentPackageManager (+0xD4); b 0x123D3AC
        replacementHex = "14c09fe50cc08fe000c09ce55cc09ce500009ce5d40090e5c24703ea2cdd7902",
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
