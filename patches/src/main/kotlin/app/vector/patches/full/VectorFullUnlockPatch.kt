package app.vector.patches.full

import app.morphe.patcher.patch.rawResourcePatch
import app.vector.shared.Constants.COMPATIBILITY_VECTOR
import app.vector.shared.TextReplacement
import app.vector.shared.applyTextReplacements
import app.vector.shared.wwwFile

/**
 * Vector 3.1.0 — Unlock FULL edition.
 *
 * The premium state is client-side only: `assets/www/index.html` seeds
 * `window.VECTOR_FEATURES`, and `assets/www/entitlements.js` derives the
 * entitlements from it:
 *
 *     editionSourceFrom(allFeatures).read() -> !!features.premiumBonus
 *     createEntitlements().has(e) === (e === "full" && active)
 *
 * `level.js` builds the edition source from those features (`rY(jx)`), so
 * flipping the one `premiumBonus` boolean is enough — no purchase, no receipt,
 * no server call. `has("full")` then unlocks:
 *
 *   - FULL-only skins, trails and heroes,
 *   - the FULL badge instead of the upsell,
 *   - 2x `race_reward` / `star_reward` coins (`web-progress.js` `Ze`/`Vr`),
 *   - ads disabled (`adsDisabled:()=>!!ht?.fullVersion()`).
 *
 * `VECTOR_EDITION` is intentionally left as `"free"` to avoid changing the
 * analytics `edition` dimension.
 */
@Suppress("unused")
val vectorFullUnlockPatch = rawResourcePatch(
    name = "Unlock FULL edition",
    description = "Unlocks the FULL edition by enabling the client-side \"premiumBonus\" " +
        "feature flag: FULL skins, trails and heroes, the FULL badge, 2x race/star " +
        "coins, and ads disabled. No purchase or server check is involved.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_VECTOR)

    execute {
        applyTextReplacements(
            file = get(wwwFile("index.html"), true),
            label = "Vector FULL",
            replacements = listOf(
                TextReplacement(
                    anchor = "\"premiumBonus\":false",
                    replacement = "\"premiumBonus\":true",
                ),
            ),
            alreadyApplied = listOf("\"premiumBonus\":true"),
        )
    }
}
