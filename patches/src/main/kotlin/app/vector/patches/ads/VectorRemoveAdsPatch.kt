package app.vector.patches.ads

import app.morphe.patcher.patch.rawResourcePatch
import app.vector.shared.Constants.COMPATIBILITY_VECTOR
import app.vector.shared.TextReplacement
import app.vector.shared.applyTextReplacements
import app.vector.shared.wwwFile

/**
 * Vector 3.1.0 — Remove ads (interstitials and rewarded).
 *
 * `assets/www/level.js` configures the ad platform with two remote switches:
 *
 *     interstitialsOff:()=>Yh("interstitial"),
 *     rewardedOff:()=>Yh("rewarded"),
 *
 * Forcing both to `()=>!0` makes `platform.js` skip every commercial break and
 * every rewarded request even when the FULL edition patch is not selected (FULL
 * already sets `adsDisabled`, so this is the standalone equivalent).
 *
 * Trade-off, by design: with rewarded ads off, the ad-backed rewards are no
 * longer obtainable — crate-ad, the ad-unlocked hero (`!L()` gated) and
 * double-coins after a run. This patch exists for users who want no ad traffic
 * without the FULL economy changes; selecting FULL alone already removes ads.
 */
@Suppress("unused")
val vectorRemoveAdsPatch = rawResourcePatch(
    name = "Remove ads",
    description = "Disables interstitial and rewarded ad requests in assets/www/level.js. " +
        "Rewarded-ad rewards (crate ad, ad hero, double coins) become unavailable as a " +
        "consequence. The FULL edition patch already removes ads by itself.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_VECTOR)

    execute {
        applyTextReplacements(
            file = get(wwwFile("level.js"), true),
            label = "Vector ads",
            replacements = listOf(
                TextReplacement(
                    anchor = "interstitialsOff:()=>Yh(\"interstitial\")",
                    replacement = "interstitialsOff:()=>!0",
                ),
                TextReplacement(
                    anchor = "rewardedOff:()=>Yh(\"rewarded\")",
                    replacement = "rewardedOff:()=>!0",
                ),
            ),
            alreadyApplied = listOf(
                "interstitialsOff:()=>!0",
                "rewardedOff:()=>!0",
            ),
        )
    }
}
