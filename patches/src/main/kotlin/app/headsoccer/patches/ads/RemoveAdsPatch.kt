package app.headsoccer.patches.ads

import app.headsoccer.patches.shared.AbiEdits
import app.headsoccer.patches.shared.Constants.COMPATIBILITY_HEAD_SOCCER
import app.headsoccer.patches.shared.NativeAnchor
import app.headsoccer.patches.shared.applyNativeEdits
import app.morphe.patcher.patch.rawResourcePatch

/**
 * Head Soccer 8.0.4 · **Remove Ads** — tapping an ad button never loads or plays a video.
 *
 * Unity **6000.6.7f1 / IL2CPP** (`com.dnddream.headsoccer.android`, versionCode 414).
 *
 * ============================================================================
 * HOW THE ADS WORK — and why this patch is a stub, not a "blocker"
 * ============================================================================
 * Every ad in 8.0 is a **rewarded** ad. There is no interstitial to delete; the game only
 * requests a video when the player taps an ad button. The whole flow hangs off
 * `AdsButton.ShowAds()` (`private bool`, 8.0.3: arm64 0x1DC0EE8 / armv7 0xD199C8):
 *
 * ```
 * if (m_iMode == 0 && TouchRelease != null) TouchRelease.Invoke();   // click feedback
 * if (Ads.get_AndroidFlow()) {                                       // 8.0.2 0x1CF5820
 *     Ads.ShowAdver(0);                                              // 8.0.2 0x1CF62B0
 *     return false;                                                  // <- "failed to load" popup
 * }
 * return Ads.showRewardedVideo(this);                                // 8.0.2 0x1CF5CA8 (AdMob)
 * ```
 *
 * Returning `false` from this method makes both callers (`itemForTouch` and `StartAd`) raise the
 * "failed to load advertisement" dialog. Returning `true` instead makes them run their normal
 * post-watch bookkeeping (`m_bEnable = false`, `PauseMusic(true)`, `m_timeFreeElapsed = -1`) and
 * stop — the exact state the button is left in after a video would have finished.
 *
 * ============================================================================
 * WHAT THIS PATCH DOES — and deliberately does not do
 * ============================================================================
 * * The body of `ShowAds()` becomes `return true;`. `Ads.ShowAdver` and
 *   `Ads.showRewardedVideo` are never reached, so no ad request is made, no video is shown and
 *   no failure dialog opens.
 * * It does **not** call `AdsButton.RewardOK()` (8.0.2: arm64 0x1DAA4BC / armv7 0xD130E8). The reward
 *   dispatcher is untouched: the button is consumed, but nothing is granted. This is ad removal,
 *   not a free-reward cheat.
 * * No DEX, no manifest, no `global-metadata.dat`, no other `.so`. The AdMob SDK may still
 *   initialise at startup; suppressing that network traffic is a separate concern.
 *
 * Anchors: arm64 40 B window / 8 B write (`mov w0,#1 ; ret`); armv7 40 B window / 8 B write
 * (`mov r0,#1 ; bx lr`). Both windows were measured to occur exactly once in their `.so`.
 *
 * 8.0.4 (versionCode 414): `ShowAds` bytes are identical to 8.0.2 but the function moved —
 * arm64 RVA 0x1DC0EE8 (file 0x1DBCEE8), armv7 RVA 0xD199C8 (file 0xD199C8).
 */
@Suppress("unused")
val headSoccerRemoveAdsPatch = rawResourcePatch(
    name = "Remove Ads",
    description = "Ad buttons no longer load or play a video — no ad appears and no ad network " +
        "request is made. Rewards are not granted.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_HEAD_SOCCER)

    execute {
        applyNativeEdits(
            "Remove Ads",
            listOf(
                AbiEdits("arm64-v8a", ARM64_ANCHORS),
                AbiEdits("armeabi-v7a", ARMV7_ANCHORS),
            ),
        )
    }
}

// fileOffset = RVA − 0x4000. Replacement = `mov w0,#1 ; ret` — the function returns "ad done"
// immediately, so neither Ads.ShowAdver nor Ads.showRewardedVideo is called.
private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "AdsButton.ShowAds -> return true without loading an ad (arm64)",
        rva = 0x1DC410C,
        fileOffset = 0x1DC010C,
        verifyHex = "fe4fbfa9083440b9f30300aae8000035683240f9a80000b4090d40f9002140f9011540f920013fd6",
        replacementHex = "20008052c0035fd6",
    ),
)

// fileOffset = RVA. Replacement = `mov r0,#1 ; bx lr`.
private val ARMV7_ANCHORS = listOf(
    NativeAnchor(
        label = "AdsButton.ShowAds -> return true without loading an ad (armv7)",
        rva = 0xD1B574,
        fileOffset = 0xD1B574,
        verifyHex = "10402de90040a0e11c0090e5000050e30600001a440094e5000050e30300000a0c2090e5141090e5",
        replacementHex = "0100a0e31eff2fe1",
    ),
)
