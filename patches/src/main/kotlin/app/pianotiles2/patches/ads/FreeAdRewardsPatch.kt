package app.pianotiles2.patches.ads

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.returnEarly
import app.pianotiles2.shared.Constants.COMPATIBILITY_PIANO_TILES_2

/**
 * Piano Tiles 2 1.13.8 — **Free ad rewards** (rewarded video grants without watching).
 *
 * ### The bridge
 *
 * `com.kooapps.shared.ads.KaAdsManager` (in `classes7.dex`) and the native ad state machine in
 * `libpiano.so` talk over three JNI callbacks in `KaAdsUtil`:
 *
 * | callback | meaning on the native side |
 * |---|---|
 * | `nativeOnAdHidden(boolean)` | the ad is gone; the flag is the **reward** bit |
 * | `nativeOnRVLoaded()` | a rewarded video is ready to show |
 * | `nativeOnInitialized()` | mediator ready |
 *
 * `showRewardedVideo`'s own "no mediator/activity" branch calls
 * `nativeOnAdHidden(false)` (no reward). When the player actually finishes a video, the
 * mediator's `onAdRewarded` path sets its reward flags (`LevelPlayRewardedSlot.f94056h`,
 * `GoogleAdManager.f93885z`) and the dismissal that follows sends `nativeOnAdHidden(true)`
 * — that `true` is the reward. So the shortest safe imitation is to take that exact path:
 *
 * ```
 * showRewardedVideo(…):V  -> nativeOnAdHidden(true) ; return-void   # grant immediately
 * requestRewardedVideo():V-> nativeOnRVLoaded() ; return-void       # report loaded
 * hasRewardedVideo():Z    -> true                                   # button always available
 * ```
 *
 * No ad SDK request is made for these flows; the native engine sees "loaded" then "hidden with
 * reward" in the same order a real playback would produce and pays out on its next tick.
 *
 * ### Scope
 *
 * `isPlayingAd` / interstitials are owned by the *Remove ads* patch, so this patch never
 * writes the same method. Methods are resolved by exact name + parameter types + return type
 * and throw [PatchException] when missing.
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
    "Free ad rewards: $name(${parameterTypes.joinToString("")})$returnType is no longer" +
        " present in $type — unsupported Piano Tiles 2 version?"
)

@Suppress("unused")
val pianoTiles2FreeAdRewardsPatch = bytecodePatch(
    name = "Free ad rewards",
    description = "Rewarded videos are granted instantly — tap \"watch ad\" for a revive, " +
        "boost or bonus and the reward is paid out without playing a video. The reward " +
        "button is always available.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_PIANO_TILES_2)

    execute {
        val adsManager = mutableClassDefBy(ADS_MANAGER)

        // ── 1. Reward granted instantly (same signal a finished video sends) ────────
        val showRewardedVideo = adsManager.requireMethod(
            name = "showRewardedVideo",
            parameterTypes = listOf(
                "Ljava/lang/String;",
                "I",
                "I",
                "I",
                "Ljava/lang/String;",
                "Ljava/lang/String;",
                "Ljava/lang/String;",
            ),
            returnType = "V",
        )
        // Static method with 7 parameters: `.registers 16` in 1.13.8 (p0..p6 = v9..v15),
        // so v0 is a local. A frame that shrank below 8 would fail dex verification.
        val rewardedRegisters = showRewardedVideo.implementation?.registerCount ?: 0
        if (rewardedRegisters <= 7) {
            throw PatchException(
                "Free ad rewards: showRewardedVideo(7 params)V has .registers" +
                    " $rewardedRegisters, expected more than 7 (v0 is used as a scratch" +
                    " local) — unsupported Piano Tiles 2 version?"
            )
        }
        showRewardedVideo.addInstructions(
            0,
            """
            const/4 v0, 0x1
            invoke-static {v0}, $ADS_UTIL->nativeOnAdHidden(Z)V
            return-void
            """.trimIndent()
        )

        // ── 2. Report a loaded video so the engine's gate opens ────────────────────
        adsManager.requireMethod("requestRewardedVideo", emptyList(), "V").addInstructions(
            0,
            """
            invoke-static {}, $ADS_UTIL->nativeOnRVLoaded()V
            return-void
            """.trimIndent()
        )

        // ── 3. Keep the reward button available ───────────────────────────────────
        adsManager.requireMethod("hasRewardedVideo", emptyList(), "Z").returnEarly(true)
    }
}
