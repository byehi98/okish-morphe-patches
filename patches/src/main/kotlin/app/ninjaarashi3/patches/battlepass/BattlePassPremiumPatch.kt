package app.ninjaarashi3.patches.battlepass

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.6 · **Battle Pass Premium Unlock** — the paid premium track unlocks
 * for free, without contacting Play Billing.
 *
 * Unity 6 / IL2CPP: `BattlePass.BuyPremium()` normally starts the IAP purchase
 * (`IAPController.BuyBattlePass`), and the grant arrives in
 * `BattlePass.RewardBuyBattlePassPremium()`, which sets `isUnlockPremium` (field 0x60)
 * and hands out the track rewards. The patch rewrites the button entry to tail-call the
 * grant directly on the same object:
 *
 * ```
 * arm64 0x1F4DDC4 (file 0x1F49DC4)  ->  b 0x1F4DE58   (RewardBuyBattlePassPremium)
 * v7a   0x12020FC                    ->  b 0x12021BC   (RewardBuyBattlePassPremium)
 * ```
 *
 * The super-premium track (`BuySuperPremium`, field 0x61) is intentionally **not**
 * touched in 1.6: its grant is inlined differently and has no separate reward method,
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
        rva = 0x1F4DDC4,
        fileOffset = 0x1F49DC4,
        verifyHex = "fe0f1ef8f44f01a9b42801f0731201d088ba4c39",
        // b 0x1F4DE58
        replacementHex = "25000014",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "BattlePass.BuyPremium -> RewardBuyBattlePassPremium",
        rva = 0x12020FC,
        fileOffset = 0x12020FC,
        verifyHex = "30482de9a0409fe504408fe00000d4e5000050e30400001a90009fe500009fe707c0ebeb",
        // b 0x12021BC
        replacementHex = "2e0000ea",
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
