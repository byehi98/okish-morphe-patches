package app.shadowfight.patches.ads

import app.morphe.patcher.patch.rawResourcePatch
import app.shadowfight.patches.shared.Constants.COMPATIBILITY_SHADOW_FIGHT_2
import app.shadowfight.patches.shared.NativeSite
import app.shadowfight.patches.shared.applyNativeSites

private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_V7A = "lib/armeabi-v7a/libil2cpp.so"

/**
 * Shadow Fight 2 2.46.0 — **Remove Ads** (`libil2cpp.so`, both ABIs).
 *
 * The game's single ad manager `MKFAKELPPAC` (TypeDefIndex 2311) keeps a
 * `Dictionary<MPAKDCNMLEG, FCMAKNBEJDA> LIEOHMOLDPA @ +0x50` of *registered* ads.
 * `MPAKDCNMLEG` has **no banner value** in this build (0–17 only: Tapjoy 1–6, rewarded
 * 7–15, `Interstitial = 16`, `InterstitialAfterRaids = 17`), so "remove ads" here means
 * removing the only non-rewarded format that can actually be shown: interstitials.
 * `LevelPlayBannerAd` exists in the bundled IronSource SDK, but the game never registers a
 * banner type and never calls it (verified: no Nekki-side caller of `LevelPlayBannerAd`).
 *
 * Interstitials are registered in exactly one method, `MKFAKELPPAC.INDMMCFHNCF(ad)`:
 * it wires the ad events, adds it for type **16**, then tail-calls `NBGBOMAFCCO`
 * (`set_Item`) for type **17**. `NBGBOMAFCCO` has a single caller (the type-16/17 add),
 * so this is the sole interstitial registration path.
 *
 * This patch leaves rewarded types 7–15 untouched (they are registered by the separate
 * `CLBFBOEOALF`). After the patch, `FEIJLDOKHEE(type, …)` fails its `TryGetValue` for 16/17
 * and takes the ordinary "ad unavailable" abort path — the same thing that already happens
 * when an ad blocker is active. No interstitial is ever shown, and the rewarded path is not
 * broken (though a real rewarded impression is still required to grant its payout).
 *
 * Sites match the byte-verified windows in
 * `analysis/shadow-fight-2/notes/native-targets-currency-energy-ads.md` §5.2:
 *
 * - arm64 window `0x3315680` (file `0x3311680`), 32 B: `+0x00` `bl 0x33159D0` → `nop`;
 *   `+0x18` `b 0x33159D0` → `ret`.
 * - v7a window `0x2931228` (file `0x2931228`), 32 B: `+0x00` `bl 0x2931690` → `mov r0,r0`
 *   (NOP); `+0x14` `b 0x2931690` → `bx lr`.
 *
 * Each 32-byte window occurs exactly **once** in the shipped library.
 */
@Suppress("unused")
val shadowFight2RemoveAdsPatch = rawResourcePatch(
    name = "Remove Ads",
    description = "Stops interstitials from ever being registered, so none can be shown " +
        "(native libil2cpp.so, arm64-v8a + armeabi-v7a). Rewarded ads stay registered for " +
        "in-game rewards; this build has no banner ad type to remove.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_SHADOW_FIGHT_2)

    execute {
        applyNativeSites(
            patchName = "Remove Ads (2.46.0, arm64-v8a)",
            libPath = LIB_ARM64,
            sites = listOf(
                // §5.2 — INDMMCFHNCF: skip both interstitial registrations (types 16 and 17).
                NativeSite(
                    label = "interstitial registration (arm64)",
                    verifyHex = "d4000094e00314aae10313aaf44f41a922028052fe0742f8ce000014fe0f1cf8",
                    replacementHex = "1f2003d5e00314aae10313aaf44f41a922028052fe0742f8c0035fd6fe0f1cf8",
                ),
            ),
        )

        applyNativeSites(
            patchName = "Remove Ads (2.46.0, armeabi-v7a)",
            libPath = LIB_V7A,
            sites = listOf(
                // §5.2 — INDMMCFHNCF: skip both interstitial registrations (types 16 and 17).
                NativeSite(
                    label = "interstitial registration (v7a)",
                    verifyHex = "180100eb0500a0e10410a0e11120a0e33048bde8130100eaf0472de910449fe5",
                    replacementHex = "0000a0e10500a0e10410a0e11120a0e33048bde81eff2fe1f0472de910449fe5",
                ),
            ),
        )
    }
}
