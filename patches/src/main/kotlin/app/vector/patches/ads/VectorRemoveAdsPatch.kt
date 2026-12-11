package app.vector.patches.ads

import app.morphe.patcher.patch.rawResourcePatch
import app.vector.shared.Constants.COMPATIBILITY_VECTOR
import app.vector.shared.RegexTextReplacement
import app.vector.shared.applyRegexTextReplacements
import app.vector.shared.wwwFile

/**
 * Vector 3.1.0 — Remove ads (interstitials and rewarded).
 *
 * `assets/www/level.js` configures the ad platform with two remote switches of
 * the shape `()=><minified>("interstitial")` / `()=><minified>("rewarded")`:
 *
 *     interstitialsOff:()=><minified>("interstitial"),
 *     rewardedOff:()=><minified>("rewarded"),
 *
 * The minified helper name is not stable across 3.1.0 builds — it is `Yh` in
 * version code 5000297 and `Jh` in version code 5000299 — so the anchors are
 * regexes (`interstitialsOff:\(\)=>[\w$.]+\(["']interstitial["']\)`) rather
 * than literals, and only the stable `key:()=>(...args)` skeleton is matched.
 * The unrelated default-config entries `interstitialsOff:r=()=>!1` and
 * `rewardedOff:s=()=>!1` are not matched by these patterns.
 *
 * Forcing both switches to `()=>!0` makes `platform.js` skip every commercial
 * break and every rewarded request even when the FULL edition patch is not
 * selected (FULL already sets `adsDisabled`, so this is the standalone
 * equivalent).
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
        applyRegexTextReplacements(
            file = get(wwwFile("level.js"), true),
            label = "Vector ads",
            replacements = listOf(
                RegexTextReplacement(
                    pattern = Regex("""interstitialsOff:\(\)=>[\w$.]+\(["']interstitial["']\)"""),
                    replacement = "interstitialsOff:()=>!0",
                ),
                RegexTextReplacement(
                    pattern = Regex("""rewardedOff:\(\)=>[\w$.]+\(["']rewarded["']\)"""),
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
