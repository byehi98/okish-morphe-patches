package app.ninjaarashi3.patches.ads

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.8 · **Free Ad Rewards** — every "watch an ad" button pays out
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
 * arm64 0x1E3296C (file 0x1E2E96C)  ->  b 0x1E32CF4  (RewardNoAdsActive)
 * v7a   0x1080880                    ->  b 0x1080CE4  (RewardNoAdsActive)
 * ```
 *
 * The whole entry is replaced by that one branch: `placement` is still in `w1/r1`
 * (`RewardNoAdsActive` takes the same enum as its own parameter), the ad path is never
 * entered, and the flow after the branch is byte-for-byte the path the game already
 * takes for no-ads owners, so no new code runs.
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
        label = "AdsController.ShowRewardedAdWithPlacement -> RewardNoAdsActive",
        rva = 0x1e3296c,
        fileOffset = 0x1e2e96c,
        verifyHex = "fe0f1df8f65701a9f44f02a9753201d0",
        // b 0x1e32cf4 (RewardNoAdsActive)
        replacementHex = "e2000014",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "AdsController.ShowRewardedAdWithPlacement -> RewardNoAdsActive",
        rva = 0x1080880,
        fileOffset = 0x1080880,
        verifyHex = "f0482de910639fe50040a0e10150a0e1",
        // b 0x1080ce4 (RewardNoAdsActive)
        replacementHex = "170100ea",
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
