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
        rva = 0x1EDE320,
        fileOffset = 0x1EDA320,
        verifyHex = "fe57bea9f44f01a9352c01b0f403012af30300aaa8227d39",
        // adrp/ldr ShopManager.Instance; b 0x1F83360
        replacementHex = "c81501d0080947f9080140f9085d40f9000140f90b940214",
    ),
    NativeAnchor(
        label = "IAPController.BuyDailyPackage -> DailyPackageManager.BuyPack",
        rva = 0x1EDEE30,
        fileOffset = 0x1EDAE30,
        verifyHex = "fe57bea9f44f01a9352c01b0f403012af30300aaa8267d39c8000037e01501b0",
        // DailyPackageContainer.Instance; x0 = dailyPackage[index + 4]; b 0x1F770BC
        replacementHex = "e81501b008c547f9080140f9085d40f9000140f929100011005869f89c600214",
    ),
    NativeAnchor(
        label = "IAPController.BuyProductNoAds -> ShopManager.RewardBuyNoAdsPack",
        rva = 0x1EDEF70,
        fileOffset = 0x1EDAF70,
        verifyHex = "fe57bea9f44f01a9352c01b0f41501b0f30300aaa82a7d39",
        // adrp/ldr ShopManager.Instance; b 0x1F84058
        replacementHex = "c81501d0080947f9080140f9085d40f9000140f935940214",
    ),
    NativeAnchor(
        label = "IAPController.BuyFirstPurchase -> SalePackManager.RewardFirstPurchase",
        rva = 0x1EDEFD0,
        fileOffset = 0x1EDAFD0,
        verifyHex = "fe57bea9f44f01a9352c01b0f41501b0f30300aaa82e7d3994b647f9",
        // ShopManager.Instance -> salePackManager (+0x180); b 0x1F7C4B4
        replacementHex = "c81501d0080947f9080140f9085d40f9000140f900c040f933750214",
    ),
    NativeAnchor(
        label = "IAPController.BuySecondPurchase -> SalePackManager.RewardSecondPurchase",
        rva = 0x1EDF030,
        fileOffset = 0x1EDB030,
        verifyHex = "fe57bea9f44f01a9352c0190f4150190f30300aaa8327d3994b647f9",
        // ShopManager.Instance -> salePackManager (+0x180); b 0x1F7CBFC
        replacementHex = "c81501b0080947f9080140f9085d40f9000140f900c040f9ed760214",
    ),
    NativeAnchor(
        label = "IAPController.BuyArtifactFlashSale -> SalePackManager.HandleArtifactFlashSalePurchase",
        rva = 0x1EDF090,
        fileOffset = 0x1EDB090,
        verifyHex = "fe57bea9f44f01a9352c0190f403012af30300aaa8367d39",
        // mov w0, w1 (SalePackType); b 0x1F80B0C (static)
        replacementHex = "e003012a9e860214",
    ),
    NativeAnchor(
        label = "IAPController.BuyBattlePass -> BattlePass.RewardBuyBattlePassPremium",
        rva = 0x1EDF2C4,
        fileOffset = 0x1EDB2C4,
        verifyHex = "fe57bea9f44f01a9352c0190f4150190f30300aaa83e7d39",
        // adrp/ldr BattlePass.Instance; b 0x1F4DE58
        replacementHex = "e815019008c147f9080140f9085d40f9000140f9e0ba0114",
    ),
    NativeAnchor(
        label = "IAPController.BuyBlueEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1EDF324,
        fileOffset = 0x1EDB324,
        verifyHex = "fe57bea9f44f01a9352c0190f4150190f30300aaa8427d3994b647f9",
        // ShopManager.Instance -> equipmentPackageManager (+0x190); b 0x1F78724
        replacementHex = "c81501b0080947f9080140f9085d40f9000140f900c840f9fa640214",
    ),
    NativeAnchor(
        label = "IAPController.BuyEpicEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1EDF384,
        fileOffset = 0x1EDB384,
        verifyHex = "fe57bea9f44f01a9352c0190f4150190f30300aaa8467d3994b647f9",
        // ShopManager.Instance -> equipmentPackageManager (+0x190); b 0x1F78724
        replacementHex = "c81501b0080947f9080140f9085d40f9000140f900c840f9e2640214",
    ),
    NativeAnchor(
        label = "IAPController.BuyExtraEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1EDF3E4,
        fileOffset = 0x1EDB3E4,
        verifyHex = "fe57bea9f44f01a9352c0190f4150190f30300aaa84a7d3994b647f9",
        // ShopManager.Instance -> equipmentPackageManager (+0x190); b 0x1F78724
        replacementHex = "c81501b0080947f9080140f9085d40f9000140f900c840f9ca640214",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "IAPController.BuyGemProduct -> ShopManager.BuyGemPackage",
        rva = 0x1171B04,
        fileOffset = 0x1171B04,
        verifyHex = "70402de93c619fe50040a0e10150a0e106608fe00000d6e5000050e30400001a24019fe500009fe78301eeeb",
        // ldr/add ShopManager.Instance; b 0x124B354
        replacementHex = "10809fe508808fe0008098e55c8098e5000098e50d6603ea48dd6f02",
    ),
    NativeAnchor(
        label = "IAPController.BuyDailyPackage -> DailyPackageManager.BuyPack",
        rva = 0x1172860,
        fileOffset = 0x1172860,
        verifyHex = "70402de93c619fe50040a0e10150a0e106608fe00000d6e5000050e30400001a24019fe500009fe72cfeedeb",
        // DailyPackageContainer.Instance; r0 = dailyPackage[index + 4]; b 0x123B2DC
        replacementHex = "18809fe508808fe0008098e55c8098e5000098e5041081e2010190e7962203eaa8e86f02",
    ),
    NativeAnchor(
        label = "IAPController.BuyProductNoAds -> ShopManager.RewardBuyNoAdsPack",
        rva = 0x11729C4,
        fileOffset = 0x11729C4,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7d4fdedeb",
        // ldr/add ShopManager.Instance; b 0x124C3A8
        replacementHex = "10809fe508808fe0008098e55c8098e5000098e5726603ea88ce6f02",
    ),
    NativeAnchor(
        label = "IAPController.BuyFirstPurchase -> SalePackManager.RewardFirstPurchase",
        rva = 0x1172A34,
        fileOffset = 0x1172A34,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7b8fdedeb",
        // ShopManager.Instance -> salePackManager (+0xCC); b 0x1242820
        replacementHex = "14809fe508808fe0008098e55c8098e5000098e5cc0090e5733f03ea18ce6f02",
    ),
    NativeAnchor(
        label = "IAPController.BuySecondPurchase -> SalePackManager.RewardSecondPurchase",
        rva = 0x1172AA4,
        fileOffset = 0x1172AA4,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe79cfdedeb",
        // ShopManager.Instance -> salePackManager (+0xCC); b 0x1243130
        replacementHex = "14809fe508808fe0008098e55c8098e5000098e5cc0090e59b4103eaa8cd6f02",
    ),
    NativeAnchor(
        label = "IAPController.BuyArtifactFlashSale -> SalePackManager.HandleArtifactFlashSalePurchase",
        rva = 0x1172B14,
        fileOffset = 0x1172B14,
        verifyHex = "70402de90c619fe50040a0e10150a0e106608fe00000d6e5000050e30400001af4009fe500009fe77ffdedeb",
        // mov r0, r1 (SalePackType); b 0x1247EE0 (static)
        replacementHex = "0100a0e1f05403ea",
    ),
    NativeAnchor(
        label = "IAPController.BuyBattlePass -> BattlePass.RewardBuyBattlePassPremium",
        rva = 0x1172D88,
        fileOffset = 0x1172D88,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7e3fcedeb",
        // ldr/add BattlePass.Instance; b 0x12021BC
        replacementHex = "10809fe508808fe0008098e55c8098e5000098e5063d02ea7ce36f02",
    ),
    NativeAnchor(
        label = "IAPController.BuyBlueEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1172DF8,
        fileOffset = 0x1172DF8,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7c7fcedeb",
        // ShopManager.Instance -> equipmentPackageManager (+0xD4); b 0x123D3AC
        replacementHex = "14809fe508808fe0008098e55c8098e5000098e5d40090e5652903ea54ca6f02",
    ),
    NativeAnchor(
        label = "IAPController.BuyEpicEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1172E68,
        fileOffset = 0x1172E68,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe7abfcedeb",
        // ShopManager.Instance -> equipmentPackageManager (+0xD4); b 0x123D3AC
        replacementHex = "14809fe508808fe0008098e55c8098e5000098e5d40090e5492903eae4c96f02",
    ),
    NativeAnchor(
        label = "IAPController.BuyExtraEquipmentPackage -> EquipmentPackageManager.BuyPack",
        rva = 0x1172ED8,
        fileOffset = 0x1172ED8,
        verifyHex = "30482de958509fe50040a0e105508fe00000d5e5000050e30400001a44009fe500009fe78ffcedeb",
        // ShopManager.Instance -> equipmentPackageManager (+0xD4); b 0x123D3AC
        replacementHex = "14809fe508808fe0008098e55c8098e5000098e5d40090e52d2903ea74c96f02",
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
