package app.ninjaarashi3.patches.ads

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.6 · **Free Ad Rewards** — every "watch an ad" button pays out
 * immediately, without an ad and without a network connection.
 *
 * Unity 6 / IL2CPP: the rewarded flow is `AdsController` compiled into `libil2cpp.so`.
 * `ShowRewardedAdWithPlacement(QuangCaoType)` has a built-in shortcut: when the no-ads
 * entitlement is active it skips the ad and tail-calls `RewardNoAdsActive(placement)`,
 * which is the exact same dispatch the SDK callback would have run (`Free_Gold`,
 * `Free_DM`, `Stamina`, `Reborn`, `Free_Artifact`, double-dungeon, …).
 *
 * This patch makes that shortcut unconditional by replacing the entitlement call with
 * `return true` **at this call site only** — the game's own `IsNoAdsActive()` is left
 * intact, so the ad-suppression patch and this one are independent:
 *
 * ```
 * arm64 0x1E29334 (file 0x1E25334)
 *   mov x0, x19            (this)            <- unchanged
 *   bl  IsNoAdsActive      (replaced)        -> mov w0, #1
 *   tbz w0, #0, <ad path>  (unchanged; now never taken)
 *   ...                    -> RewardNoAdsActive(placement)
 *
 * v7a   0x107C150
 *   mov r0, r4             (this)            <- unchanged
 *   bl  IsNoAdsActive      (replaced)        -> mov r0, #1
 *   cmp r0, #0             (unchanged; now never equal)
 *   beq <ad path>          (unchanged; now never taken)
 * ```
 *
 * The win is a single 4-byte edit per ABI and the flow after the branch is byte-for-byte
 * the path the game already takes for no-ads owners, so no new code runs.
 *
 * ============================================================================
 * CAVEAT
 * ============================================================================
 * Rewards are unbounded once the button is reusable — that is the intended "free
 * rewarded ad" behaviour.
 *
 * ============================================================================
 * OFFSETS
 * ============================================================================
 * `arm64-v8a`: `fileOffset = rva - 0x4000`. `armeabi-v7a`: `fileOffset = rva`; the lib
 * is **A32, not Thumb**. The verify window is the minimal window that occurs exactly
 * once in the library, so a moved/changed build fails loudly with nothing written.
 */
private const val PATCH_NAME = "Ninja Arashi 3 free ad rewards"

private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "AdsController.ShowRewardedAdWithPlacement -> always take the instant-reward path",
        rva = 0x1E29334,
        fileOffset = 0x1E25334,
        verifyHex = "e00313aa6f000094c0000036",
        // mov x0, x19 (keep) ; mov w0, #1 (was: bl IsNoAdsActive) — the following
        // tbz then falls through to the RewardNoAdsActive tail call.
        replacementHex = "e00313aa20008052",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "AdsController.ShowRewardedAdWithPlacement -> always take the instant-reward path",
        rva = 0x107C150,
        fileOffset = 0x107C150,
        verifyHex = "0400a0e1960000eb000050e30200000a",
        // mov r0, r4 (keep) ; mov r0, #1 (was: bl IsNoAdsActive) — cmp/beq then
        // fall through to the RewardNoAdsActive tail call.
        replacementHex = "0400a0e1010000e3",
    ),
)

@Suppress("unused")
val ninjaArashi3FreeAdRewardsPatch = rawResourcePatch(
    name = "Free Ad Rewards",
    description = "Every \"watch an ad\" button grants its reward immediately without " +
        "playing an ad (free gold/diamonds, stamina, revive, artifact chest, dungeon " +
        "doublers). Works offline. Rewards can be claimed repeatedly.",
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
            "$PATCH_NAME: ShowRewardedAdWithPlacement always jumps to RewardNoAdsActive" +
                " (instant reward) on every shipped ABI (static in-place edit, no launch code).",
        )
    }
}
