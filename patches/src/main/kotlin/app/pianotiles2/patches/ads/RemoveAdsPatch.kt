package app.pianotiles2.patches.ads

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.returnEarly
import app.pianotiles2.shared.Constants.COMPATIBILITY_PIANO_TILES_2

/**
 * Piano Tiles 2 1.13.8 — **Remove ads**.
 *
 * ### Where ads are decided
 *
 * Every interstitial and rewarded video funnels through `com.kooapps.shared.ads.KaAdsManager`
 * (in `classes7.dex`), which delegates to whichever mediator geo-selection picked
 * (`AdMobMediator` or `LevelPlayMediator`). The class is a thin static facade over the ad
 * state machine that lives in `libpiano.so`, so the safest way to remove interstitials is to
 * tell the native side the consistent story it already understands: "the ad was hidden".
 *
 * `KaAdsManager.showInterstitial(String, String, String, String)` already contains that exact
 * branch — when no mediator or no activity exists it calls `KaAdsUtil.nativeOnAdHidden(true)`
 * — so mirroring it here resumes gameplay through the app's own code path instead of
 * inventing a new one:
 *
 * ```
 * showInterstitial(…):V   -> KaAdsUtil.nativeOnAdHidden(true) ; return-void
 * requestInterstitial():V -> return-void
 * hasInterstitial():Z     -> false
 * isPlayingAd():Z         -> false
 * ```
 *
 * `nativeOnAdHidden(true)` is the "interstitial dismissed" callback the native side expects
 * before it restores input and the game loop, so no banner/overlay blocks the player and no
 * ad network request is ever made.
 *
 * ### Scope
 *
 * `showRewardedVideo` is deliberately **not** touched here — it is owned by the
 * *Free ad rewards* patch, which keeps the reward flow. `isPlayingAd` is only patched in this
 * patch so the two listings never write the same method.
 *
 * Methods are resolved by exact name + parameter types + return type and throw
 * [PatchException] when missing, so an app update that renames or re-signs the facade fails
 * the build loudly instead of silently leaving ads in place.
 */
private const val ADS_MANAGER = "Lcom/kooapps/shared/ads/KaAdsManager;"
private const val ADS_UTIL = "Lcom/kooapps/shared/ads/KaAdsUtil;"

private fun MutableClass.requireMethod(
    name: String,
    parameterTypes: List<String>,
    returnType: String,
): MutableMethod = methods.firstOrNull {
    it.name == name &&
        it.parameterTypes.map(CharSequence::toString) == parameterTypes &&
        it.returnType == returnType
} ?: throw PatchException(
    "Remove ads: $name(${parameterTypes.joinToString("")})$returnType is no longer present in" +
        " $type — unsupported Piano Tiles 2 version?"
)

@Suppress("unused")
val pianoTiles2RemoveAdsPatch = bytecodePatch(
    name = "Remove ads",
    description = "Interstitial ads never load, request or show; gameplay resumes through the " +
        "game's own ad-hidden callback. Banner/preload traffic stops as well.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_PIANO_TILES_2)

    execute {
        val adsManager = mutableClassDefBy(ADS_MANAGER)

        // ── 1. Interstitials never show (mirror the app's own "ad unavailable" branch) ──
        val showInterstitial = adsManager.requireMethod(
            name = "showInterstitial",
            parameterTypes = listOf("Ljava/lang/String;", "Ljava/lang/String;", "Ljava/lang/String;", "Ljava/lang/String;"),
            returnType = "V",
        )
        // The injected body uses v0 as a scratch local. Static method with 4 parameters:
        // `.registers 6` in 1.13.8 (p0..p3 = v2..v5), so v0/v1 are locals.
        val interstitialRegisters = showInterstitial.implementation?.registerCount ?: 0
        if (interstitialRegisters <= 4) {
            throw PatchException(
                "Remove ads: showInterstitial(4 refs)V has .registers $interstitialRegisters," +
                    " expected more than 4 (v0 is used as a scratch local) — unsupported" +
                    " Piano Tiles 2 version?"
            )
        }
        showInterstitial.addInstructions(
            0,
            """
            const/4 v0, 0x1
            invoke-static {v0}, $ADS_UTIL->nativeOnAdHidden(Z)V
            return-void
            """.trimIndent()
        )

        // ── 2. Nothing is ever requested or reported as playing ─────────────────────
        adsManager.requireMethod("requestInterstitial", emptyList(), "V").returnEarly()
        adsManager.requireMethod("hasInterstitial", emptyList(), "Z").returnEarly(false)
        adsManager.requireMethod("isPlayingAd", emptyList(), "Z").returnEarly(false)
    }
}
