package app.ninjaarashi3.patches.battlepass

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.8 · **Battle Pass Premium Unlock** — the paid premium track unlocks
 * for free, without contacting Play Billing.
 *
 * Unity 6 / IL2CPP: `BattlePass.BuyPremium()` normally starts the IAP purchase
 * (`IAPController.BuyBattlePass`), and the grant arrives in
 * `BattlePass.RewardBuyBattlePassPremium()`, which sets `isUnlockPremium` (0x68 on arm64, 0x3C on v7a)
 * and hands out the track rewards. The patch rewrites the button entry to tail-call the
 * grant directly on the same object:
 *
 * ```
 * arm64 0x1F5F870 (file 0x1F5B870)  ->  b 0x1F5F920   (RewardBuyBattlePassPremium)
 * v7a   0x1210C78                    ->  b 0x1210D4C   (RewardBuyBattlePassPremium)
 * ```
 *
 * The super-premium track (`BuySuperPremium`, 0x69 / 0x3D) is intentionally **not**
 * touched in 1.8: its grant is inlined differently and has no separate reward method,
 * so it is left to the regular purchase flow.
 *
 * ============================================================================
 * OFFSETS
 * ============================================================================
 * `arm64-v8a`: `fileOffset = rva - 0x4000`. `armeabi-v7a`: `fileOffset = rva`; the lib
 * is **A32, not Thumb**. Both verify windows (the method prologue + class-init byte)
 * occur exactly once per library.
 */
private const val PATCH_NAME = "Ninja Arashi 3 battle pass premium"

private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "BattlePass.BuyPremium -> RewardBuyBattlePassPremium",
        rva = 0x1f5f870,
        fileOffset = 0x1f5b870,
        verifyHex = "fe0f1ef8f44f01a9142901d0f30300aa880e4939",
        // b 0x1f5f920 (RewardBuyBattlePassPremium)
        replacementHex = "2c000014",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "BattlePass.BuyPremium -> RewardBuyBattlePassPremium",
        rva = 0x1210c78,
        fileOffset = 0x1210c78,
        verifyHex = "30482de9b4509fe50040a0e105508fe00000d5e5000050e30400001aa0009fe500009fe71997ebeb",
        // b 0x1210d4c (RewardBuyBattlePassPremium)
        replacementHex = "330000ea",
    ),
)

@Suppress("unused")
val ninjaArashi3BattlePassPremiumPatch = rawResourcePatch(
    name = "Unlock Battle Pass Premium",
    description = "Unlocks the premium Battle Pass track for free: the purchase button " +
        "runs the game's own reward grant instead of starting a Play Billing purchase. " +
        "The super-premium track is unchanged.",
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
            "$PATCH_NAME: BuyPremium now tail-calls RewardBuyBattlePassPremium on every" +
                " shipped ABI (static in-place edit, no launch code).",
        )
    }
}
