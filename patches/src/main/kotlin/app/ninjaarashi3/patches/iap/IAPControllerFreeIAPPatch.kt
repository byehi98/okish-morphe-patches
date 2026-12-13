package app.ninjaarashi3.patches.iap

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.8 · **Free IAP Entry Redirects** — every remaining path from the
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
        rva = 0x1ee96e4,
        fileOffset = 0x1ee56e4,
        verifyHex = "fe57bea9f44f01a9b52c01f0f403012af30300aaa8da7839",
        // ShopManager.Instance -> BuyGemPackage(index in w1)
        replacementHex = "481601f008ad46f9080140f9085d40f9000140f947b80214",
    ),
    NativeAnchor(
        label = "IAPController.BuyDailyPackage -> DailyPackageManager.BuyPack",
        rva = 0x1eea2d0,
        fileOffset = 0x1ee62d0,
        verifyHex = "fe57bea9f44f01a9b52c01d0f403012af30300aaa8de7839c8000037601601b0",
        // DailyPackageContainer.Instance; dailyPackage[index] (0x20 + idx*8); b BaseBuyPack
        replacementHex = "681601b008f547f9080140f9085d40f9000140f929100011005869f8347d0214",
    ),
    NativeAnchor(
        label = "IAPController.BuyProductNoAds -> ShopManager.RewardBuyNoAdsPack",
        rva = 0x1eea410,
        fileOffset = 0x1ee6410,
        verifyHex = "fe57bea9f44f01a9b52c01d0741601b0f30300aaa8e27839",
        // ShopManager.Instance -> RewardBuyNoAdsPack()
        replacementHex = "481601d008ad46f9080140f9085d40f9000140f93ab80214",
    ),
    NativeAnchor(
        label = "IAPController.BuyFirstPurchase -> SalePackManager.RewardFirstPurchase",
        rva = 0x1eea470,
        fileOffset = 0x1ee6470,
        verifyHex = "fe57bea9f44f01a9b52c01d0741601b0f30300aaa8e6783994e247f9",
        // ShopManager.Instance.salePackManager (+0x180) -> RewardFirstPurchase()
        replacementHex = "481601d008ad46f9080140f9085d40f9000140f900c040f94b930214",
    ),
    NativeAnchor(
        label = "IAPController.BuySecondPurchase -> SalePackManager.RewardSecondPurchase",
        rva = 0x1eea4d0,
        fileOffset = 0x1ee64d0,
        verifyHex = "fe57bea9f44f01a9b52c01d0741601b0f30300aaa8ea783994e247f9",
        // ShopManager.Instance.salePackManager (+0x180) -> RewardSecondPurchase()
        replacementHex = "481601d008ad46f9080140f9085d40f9000140f900c040f931950214",
    ),
    NativeAnchor(
        label = "IAPController.BuyArtifactFlashSale -> SalePackManager.HandleArtifactFlashSalePurchase",
        rva = 0x1eea530,
        fileOffset = 0x1ee6530,
        verifyHex = "fe57bea9f44f01a9b52c01d0f403012af30300aaa8ee7839",
        // mov w0, w1 (SalePackType) ; b HandleArtifactFlashSalePurchase
        replacementHex = "e003012ac9a90214",
    ),
    NativeAnchor(
        label = "IAPController.BuyBattlePass -> BattlePass.RewardBuyBattlePassPremium",
        rva = 0x1eea82c,
        fileOffset = 0x1ee682c,
        verifyHex = "fe57bea9f44f01a9b52c01d0741601b0f30300aaa8f67839",
        // BattlePass.instance -> RewardBuyBattlePassPremium()
        replacementHex = "681601b008f147f9080140f9085d40f9000140f938d40114",
    ),
    NativeAnchor(
        label = "IAPController.BuyBlueEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1eea88c,
        fileOffset = 0x1ee688c,
        verifyHex = "fe57bea9f44f01a9b52c01d0741601b0f30300aaa8fa783994e247f9",
        // ShopManager.Instance.equipmentPackageManager (+0x190) -> BuyPack()
        replacementHex = "481601d008ad46f9080140f9085d40f9000140f900c840f960810214",
    ),
    NativeAnchor(
        label = "IAPController.BuyEpicEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1eea8ec,
        fileOffset = 0x1ee68ec,
        verifyHex = "fe57bea9f44f01a9b52c01d0741601b0f30300aaa8fe783994e247f9",
        // ShopManager.Instance.equipmentPackageManager (+0x190) -> BuyPack()
        replacementHex = "481601d008ad46f9080140f9085d40f9000140f900c840f948810214",
    ),
    NativeAnchor(
        label = "IAPController.BuyExtraEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1eea94c,
        fileOffset = 0x1ee694c,
        verifyHex = "fe57bea9f44f01a9b52c01d0741601b0f30300aaa802793994e247f9",
        // ShopManager.Instance.equipmentPackageManager (+0x190) -> BuyPack()
        replacementHex = "481601d008ad46f9080140f9085d40f9000140f900c840f930810214",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "IAPController.BuyGemProduct -> ShopManager.BuyGemPackage",
        rva = 0x11789e0,
        fileOffset = 0x11789e0,
        verifyHex = "70402de93c619fe50040a0e10150a0e106608fe00000d6e5000050e30400001a24019fe500009fe7bef7edeb",
        // ShopManager.Instance -> BuyGemPackage(index in r1)
        replacementHex = "10c09fe50cc08fe000c09ce55cc09ce500009ce5369203ea602e7902",
    ),
    NativeAnchor(
        label = "IAPController.BuyDailyPackage -> DailyPackageManager.BuyPack",
        rva = 0x1179844,
        fileOffset = 0x1179844,
        verifyHex = "70402de93c619fe50040a0e10150a0e106608fe00000d6e5000050e30400001a24019fe500009fe725f4edeb",
        // DailyPackageContainer.Instance; dailyPackage[index] (0x10 + idx*4); b BaseBuyPack
        replacementHex = "18c09fe50cc08fe000c09ce55cc09ce500009ce5041081e2010190e74b4503eae8f27802",
    ),
    NativeAnchor(
        label = "IAPController.BuyProductNoAds -> ShopManager.RewardBuyNoAdsPack",
        rva = 0x11799a8,
        fileOffset = 0x11799a8,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7cdf3edeb",
        // ShopManager.Instance -> RewardBuyNoAdsPack()
        replacementHex = "10c09fe50cc08fe000c09ce55cc09ce500009ce5599203ea981e7902",
    ),
    NativeAnchor(
        label = "IAPController.BuyFirstPurchase -> SalePackManager.RewardFirstPurchase",
        rva = 0x1179a18,
        fileOffset = 0x1179a18,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7b1f3edeb",
        // ShopManager.Instance.salePackManager (+0xCC) -> RewardFirstPurchase()
        replacementHex = "14c09fe50cc08fe000c09ce55cc09ce500009ce5cc0090e50b6403ea281e7902",
    ),
    NativeAnchor(
        label = "IAPController.BuySecondPurchase -> SalePackManager.RewardSecondPurchase",
        rva = 0x1179a88,
        fileOffset = 0x1179a88,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe795f3edeb",
        // ShopManager.Instance.salePackManager (+0xCC) -> RewardSecondPurchase()
        replacementHex = "14c09fe50cc08fe000c09ce55cc09ce500009ce5cc0090e5676603eab81d7902",
    ),
    NativeAnchor(
        label = "IAPController.BuyArtifactFlashSale -> SalePackManager.HandleArtifactFlashSalePurchase",
        rva = 0x1179af8,
        fileOffset = 0x1179af8,
        verifyHex = "70402de96c619fe50040a0e10150a0e106608fe00000d6e5000050e30400001a54019fe500009fe778f3edeb",
        // mov r0, r1 (SalePackType) ; b HandleArtifactFlashSalePurchase
        replacementHex = "0100a0e1e57f03ea",
    ),
    NativeAnchor(
        label = "IAPController.BuyBattlePass -> BattlePass.RewardBuyBattlePassPremium",
        rva = 0x1179e44,
        fileOffset = 0x1179e44,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7a6f2edeb",
        // BattlePass.instance -> RewardBuyBattlePassPremium()
        replacementHex = "10c09fe50cc08fe000c09ce55cc09ce500009ce5bb5b02ea6ce57802",
    ),
    NativeAnchor(
        label = "IAPController.BuyBlueEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1179eb4,
        fileOffset = 0x1179eb4,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe78af2edeb",
        // ShopManager.Instance.equipmentPackageManager (+0xD4) -> BuyPack()
        replacementHex = "14c09fe50cc08fe000c09ce55cc09ce500009ce5d40090e5e44b03ea8c197902",
    ),
    NativeAnchor(
        label = "IAPController.BuyEpicEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1179f24,
        fileOffset = 0x1179f24,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe76ef2edeb",
        // ShopManager.Instance.equipmentPackageManager (+0xD4) -> BuyPack()
        replacementHex = "14c09fe50cc08fe000c09ce55cc09ce500009ce5d40090e5c84b03ea1c197902",
    ),
    NativeAnchor(
        label = "IAPController.BuyExtraEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1179f94,
        fileOffset = 0x1179f94,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe752f2edeb",
        // ShopManager.Instance.equipmentPackageManager (+0xD4) -> BuyPack()
        replacementHex = "14c09fe50cc08fe000c09ce55cc09ce500009ce5d40090e5ac4b03eaac187902",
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
