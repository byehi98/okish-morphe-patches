package app.ninjaarashi3.patches.ads

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.6 · **Remove Ads** — the game behaves as if the no-ads entitlement
 * is owned, so no interstitial, banner or rewarded prompt is ever shown.
 *
 * Unity 6 / IL2CPP: the ad surface is `AdsController` (LevelPlay) compiled into
 * `libil2cpp.so`; DEX only carries the SDKs, so the flag is patched where it is read.
 *
 * ============================================================================
 * EDIT — `AdsController.IsNoAdsActive() -> true`
 * ============================================================================
 * ```
 * arm64 0x1E294F4 (file 0x1E254F4)  -> mov w0, #1 ; ret
 * v7a   0x107C3B4                    -> mov r0, #1 ; bx lr
 * ```
 * The method normally returns `DateTime.Now < GetNoAdsEndTime()`. Forcing it true is
 * the single choke point the game itself uses for the paid no-ads pack:
 *  - `CanShowInterstitial` starts with `if (IsNoAdsActive()) return false`, so every
 *    interstitial call site is suppressed;
 *  - `ShowRewardedAdWithPlacement` starts with `if (IsNoAdsActive())` and then pays the
 *    reward immediately via `RewardNoAdsActive(placement)`, so "watch ad" buttons stop
 *    loading an ad (the dedicated Free Ad Rewards patch makes that unconditional);
 *  - the shop/UI consults it to hide ad prompts.
 *
 * The "Free In-App Purchases" patch's `BuyRemoveAd` runs the game's real grant path
 * (`MainCanvas.BuyRemoveAdsSuccessed`), so the shop also flips to "owned" on its own.
 *
 * ============================================================================
 * OFFSETS
 * ============================================================================
 * `arm64-v8a`: `fileOffset = rva - 0x4000`. `armeabi-v7a`: `fileOffset = rva`; the lib
 * is **A32, not Thumb**. Both verify windows occur exactly once per library and the
 * helper re-validates before writing.
 */
private const val PATCH_NAME = "Ninja Arashi 3 remove ads"

private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "AdsController.IsNoAdsActive -> true",
        rva = 0x1E294F4,
        fileOffset = 0x1E254F4,
        verifyHex = "fe0f1ef8f44f01a9d43101d0731b01f0",
        // mov w0, #1 ; ret
        replacementHex = "20008052c0035fd6",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "AdsController.IsNoAdsActive -> true",
        rva = 0x107C3B4,
        fileOffset = 0x107C3B4,
        verifyHex = "f0412de910d04de2ac409fe504408fe0",
        // mov r0, #1 ; bx lr
        replacementHex = "0100a0e31eff2fe1",
    ),
)

@Suppress("unused")
val ninjaArashi3RemoveAdsPatch = rawResourcePatch(
    name = "Remove Ads",
    description = "The game behaves as if the no-ads pack is owned: interstitial and banner " +
        "ads are suppressed and \"watch ad\" buttons pay out without playing an ad. Works " +
        "offline and needs no purchase.",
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
            "$PATCH_NAME: AdsController.IsNoAdsActive now returns true on every shipped ABI" +
                " (static in-place edit, no launch code).",
        )
    }
}
