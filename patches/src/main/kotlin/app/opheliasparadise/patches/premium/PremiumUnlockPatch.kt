package app.opheliasparadise.patches.premium

import app.morphe.patcher.patch.rawResourcePatch
import app.morphe.patches.all.misc.hex.hexPatch
import app.opheliasparadise.patches.pairip.pairipBypassPatch
import app.opheliasparadise.patches.shared.Constants.COMPATIBILITY_OPHELIAS_PARADISE

/**
 * Ophelia's Paradise — permanent "full version" unlock.
 *
 * `PremiumUpgrade.HasPremiumUpgrade()` is a purely offline gate:
 *
 *     return PlayerPrefs.GetInt("full_version_upgrade", 0) == 1;
 *
 * and `PremiumUpgrade.PurchasePremium()` only does
 * `PlayerPrefs.SetInt("full_version_upgrade", 1)` + `Save()` + hides the ad popup
 * GameObject. There is no receipt validation, no server call and no signature check
 * anywhere in the C# assembly — so forcing the predicate to `true` is the entire
 * unlock.
 *
 * 26.12.6 (9005) widened the number of consumers from 3 to 6 — all verified as
 * direct `BL` calls to the method in the arm64 disassembly:
 *   LifeManager.OnEnable+0x40                          — hides the hearts/life UI
 *   MainMenuButtons.Play+0x3c                          — skips the "out of lives" ad popup
 *   BoxDropAnimation.MoveNext+0x238                    — unlocks character/gem selection
 *   WaveLevel.MoveNext+0x110                           — level-flow premium branch
 *   AdsManager.TryShowInterstitial+0x3c                — premium users skip interstitials
 *   AdsManager.CreateInterstitialAd+0xa0               — no interstitial is even built
 *
 * 26.12.15 (9007): RVA shifted slightly; method body is unchanged. Only the two
 * PC-relative `adrp` immediates in the 16-byte prologue changed.
 *
 * Since every consumer goes through the static method, one body replacement covers
 * all of them.
 *
 * Site (arm64, on-disk offset = vaddr - 0x4000):
 *   vaddr 0x29BE0D8 → file 0x29BA0D8, function start
 *     (26.12.15 — was 0x29B9608 / 0x29B5608 in 26.12.6,
 *      0x29B1F24 / 0x29ADF24 in 26.11.15)
 *
 * Verify window (16 bytes, unique in libil2cpp.so — 1 hit on 26.12.15):
 *   FE 0F 1E F8 F4 4F 01 A9 73 A6 01 F0 34 89 01 90
 *     str  x30, [sp, #-0x20]!
 *     stp  x20, x19, [sp, #0x10]
 *     adrp x19, ...   (PlayerPrefs statics / lazy class init)
 *     adrp x20, ...
 *
 * Replacement (same length — the hex patch library zero-pads shorter replacements,
 * so the windows must match):
 *   20 00 80 52   mov w0, #1
 *   C0 03 5F D6   ret
 *   1F 20 03 D5   nop
 *   1F 20 03 D5   nop
 *
 * The skipped class-initialisation in the original prologue is only needed by the
 * body we removed, so returning early is safe.
 */
@Suppress("unused")
val premiumUnlockPatch = rawResourcePatch(
    name = "Unlock full version",
    description = "Makes PremiumUpgrade.HasPremiumUpgrade() always return true, unlocking the " +
        "full version: no lives/energy system, unlocked character and gem selection, no " +
        "out-of-lives ad popup and no interstitial ads for premium users. The check is a local " +
        "PlayerPrefs flag with no server-side validation, so the entitlement persists.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_OPHELIAS_PARADISE)

    // PairIP force-exits any re-signed build before the game code runs.
    dependsOn(pairipBypassPatch)

    dependsOn(hexPatch(block = {
        // PremiumUpgrade.HasPremiumUpgrade() @ vaddr 0x29BE0D8 (file 0x29BA0D8)
        "FE 0F 1E F8 F4 4F 01 A9 73 A6 01 F0 34 89 01 90" asPatternTo
            "20 00 80 52 C0 03 5F D6 1F 20 03 D5 1F 20 03 D5" inFile
            "lib/arm64-v8a/libil2cpp.so"
    }))
}
