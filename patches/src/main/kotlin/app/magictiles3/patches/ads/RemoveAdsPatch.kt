package app.magictiles3.patches.ads

import app.magictiles3.patches.security.signatureBypassPatch
import app.magictiles3.patches.shared.Constants.COMPATIBILITY_MAGICTILES3
import app.morphe.patcher.patch.rawResourcePatch
import app.morphe.patches.all.misc.hex.HexPatchBuilder
import app.morphe.patches.all.misc.hex.hexPatch

/**
 * Magic Tiles 3 13.124.006 — **Remove Ads** (native ad gates stubbed).
 *
 * All ad state lives in IL2CPP (`AdHelper`, `PlayerDataService`, `PlayerDataModel`,
 * `RemoveAds`). Interstitials and banner/force-show paths are gated by a handful of pure
 * predicate getters; this patch makes them report "ads are removed" consistently across
 * both the service, model and helper layers, so no interstitial is requested or shown and
 * the remove-ads entitlement reads as owned without a purchase.
 *
 * ### Sites — stub to `true` / `int 1` (`mov w0,#1 ; ret` / `mov r0,#1 ; bx lr`)
 *
 * | target (`dump.cs` return type) | arm64 RVA / width | armv7 RVA / width |
 * |---|---|---|
 * | `PlayerDataService.GetRemoveAds(bool)` (`bool`) | `0x242FECC` / 32 B | `0x23117FC` / 44 B |
 * | `PlayerDataService.GetRemoveAdsNoLimmit()` (`bool`) | `0x2430018` / 32 B | `0x231196C` / 32 B |
 * | `PlayerDataModel.get_Remove_ads()` (`int`) | `0x21189E4` / 32 B | `0x1F35618` / 32 B |
 * | `RemoveAds.IsRemoveAdsPackage(string)` (`bool`) | `0x3313E74` / 32 B | `0x35BB458` / 40 B |
 * | `AdHelper.IsVip()` (`bool`) | `0x1152784` / 32 B | `0xB649CC` / 36 B |
 *
 * `RemoveAds.IsRemoveAdsPackage(string)` is the common implementation; the
 * `IsRemoveAdsPackage(StorePackage)` overload only converts the enum to a string and calls
 * it, so one stub covers both. `AdHelper.IsVip()` normally calls `GetRemoveAds(true)`, but
 * stubbing it directly also keeps ad gating consistent if the helper path changes.
 *
 * ### Sites — stub to `false` / `int 0` (`mov w0,#0 ; ret` / `mov r0,#0 ; bx lr`)
 *
 * | target (`dump.cs` return type) | arm64 RVA / width | armv7 RVA / width |
 * |---|---|---|
 * | `AdHelper.CheckIfCanShowAds()` (`bool`) | `0x11565CC` / 32 B | `0xB6A3B8` / 32 B |
 * | `AdHelper.IsEnoughMeStartForAds()` (`bool`) | `0x1156964` / 32 B | `0xB6A90C` / 32 B |
 *
 * ### Deliberately NOT patched
 *
 * `AdHelper.ShowFullAds(Action,string)` and `AdHelper.ShowAdsBreakRemoveAds(string)` return
 * `IEnumerator`, and `AdHelper.ShowRewardedVideoAds(...)` / `AdHelper.OnFinishRewardVideo`
 * are void/action methods. Early-stubbing those breaks coroutine callers, so they are gated
 * through the predicates above instead. Rewarded-video flows are owned by the separate
 * [magicTiles3FreeAdRewardsPatch] / *Free Ad Rewards* patch.
 *
 * ### Validation
 *
 * Every anchor is the unique byte window starting at the function entry and occurs exactly
 * once in its `libil2cpp.so`; both libraries have a single RX LOAD at vaddr 0
 * (`file offset == RVA`) and armv7 is A32/ARM (not Thumb). All return types were verified
 * in both `dump.cs` dumps (`GetRemoveAds`, `GetRemoveAdsNoLimmit`, `IsRemoveAdsPackage`,
 * `IsVip`, `CheckIfCanShowAds`, `IsEnoughMeStartForAds` are `bool`; `get_Remove_ads` is
 * `int`). Replacements keep the anchor length, leaving dead bytes behind `ret`/`bx lr`.
 *
 * A re-signed build needs [signatureBypassPatch] (pulled in automatically).
 */
private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_ARM32 = "lib/armeabi-v7a/libil2cpp.so"

/**
 * Native Remove Ads sites for both ABIs, split into "return 1" identities and
 * "return 0" ad-show gates. Every anchor occurs exactly once in its library.
 */
private val removeAdsSites: HexPatchBuilder.() -> Unit = {
    // ── arm64-v8a ─────────────────────────────────────────────────────────────
    // PlayerDataService.GetRemoveAds(bool) @0x242FECC -> mov w0,#1 ; ret
    "F6 0F 1D F8 F5 53 01 A9 F3 7B 02 A9 B5 22 01 90 B6 09 01 90 A8 C2 73 39 D6 22 46 F9 F4 03 01 2A" asPatternTo
        "20 00 80 52 C0 03 5F D6 F3 7B 02 A9 B5 22 01 90 B6 09 01 90 A8 C2 73 39 D6 22 46 F9 F4 03 01 2A" inFile LIB_ARM64

    // PlayerDataService.GetRemoveAdsNoLimmit() @0x2430018 -> mov w0,#1 ; ret
    "F3 7B BF A9 F3 03 00 AA 33 00 00 94 60 00 00 36 20 00 80 52 07 00 00 14 E0 03 13 AA 9B D4 FF 97" asPatternTo
        "20 00 80 52 C0 03 5F D6 33 00 00 94 60 00 00 36 20 00 80 52 07 00 00 14 E0 03 13 AA 9B D4 FF 97" inFile LIB_ARM64

    // PlayerDataModel.get_Remove_ads() @0x21189E4 (int getter) -> mov w0,#1 ; ret
    "00 94 42 B9 C0 03 5F D6 E8 03 00 AA 00 98 42 B9 1F 8C 01 71 6C 00 00 54 80 0C 80 52 00 99 02 B9" asPatternTo
        "20 00 80 52 C0 03 5F D6 E8 03 00 AA 00 98 42 B9 1F 8C 01 71 6C 00 00 54 80 0C 80 52 00 99 02 B9" inFile LIB_ARM64

    // RemoveAds.IsRemoveAdsPackage(string) @0x3313E74 -> mov w0,#1 ; ret
    "F5 53 BE A9 F3 7B 01 A9 D4 AB 00 B0 B5 8E 00 D0 88 22 60 39 B5 46 44 F9 F3 03 00 AA 48 02 00 37" asPatternTo
        "20 00 80 52 C0 03 5F D6 D4 AB 00 B0 B5 8E 00 D0 88 22 60 39 B5 46 44 F9 F3 03 00 AA 48 02 00 37" inFile LIB_ARM64

    // AdHelper.IsVip() @0x1152784 -> mov w0,#1 ; ret
    "F4 0F 1E F8 F3 7B 01 A9 33 B9 01 F0 14 9E 01 B0 68 E6 78 39 94 E6 41 F9 C8 00 00 37 00 9E 01 B0" asPatternTo
        "20 00 80 52 C0 03 5F D6 33 B9 01 F0 14 9E 01 B0 68 E6 78 39 94 E6 41 F9 C8 00 00 37 00 9E 01 B0" inFile LIB_ARM64

    // AdHelper.CheckIfCanShowAds() @0x11565CC -> mov w0,#0 ; ret
    "E9 23 BD 6D F5 53 01 A9 F3 7B 02 A9 15 B9 01 F0 74 A0 01 D0 A8 72 79 39 94 E2 40 F9 F3 03 00 AA" asPatternTo
        "00 00 80 52 C0 03 5F D6 F3 7B 02 A9 15 B9 01 F0 74 A0 01 D0 A8 72 79 39 94 E2 40 F9 F3 03 00 AA" inFile LIB_ARM64

    // AdHelper.IsEnoughMeStartForAds() @0x1156964 -> mov w0,#0 ; ret
    "F5 53 BE A9 F3 7B 01 A9 15 B9 01 F0 54 9E 01 90 A8 76 79 39 94 A6 40 F9 F3 03 00 AA 28 01 00 37" asPatternTo
        "00 00 80 52 C0 03 5F D6 15 B9 01 F0 54 9E 01 90 A8 76 79 39 94 A6 40 F9 F3 03 00 AA 28 01 00 37" inFile LIB_ARM64

    // ── armeabi-v7a (A32 / ARM, not Thumb; file offset == RVA) ────────────────
    // PlayerDataService.GetRemoveAds(bool) @0x23117FC -> mov r0,#1 ; bx lr
    "70 40 2D E9 9C 60 9F E5 00 40 A0 E1 01 50 A0 E1 06 60 8F E0 00 00 D6 E5 00 00 50 E3 07 00 00 1A 84 00 9F E5 00 00 9F E7 83 8C 90 EB" asPatternTo
        "01 00 A0 E3 1E FF 2F E1 00 40 A0 E1 01 50 A0 E1 06 60 8F E0 00 00 D6 E5 00 00 50 E3 07 00 00 1A 84 00 9F E5 00 00 9F E7 83 8C 90 EB" inFile LIB_ARM32

    // PlayerDataService.GetRemoveAdsNoLimmit() @0x231196C -> mov r0,#1 ; bx lr
    "30 48 2D E9 00 40 A0 E1 90 00 90 E5 01 50 A0 E3 00 00 50 E3 11 00 00 CA 88 00 D4 E5 00 00 50 E3" asPatternTo
        "01 00 A0 E3 1E FF 2F E1 90 00 90 E5 01 50 A0 E3 00 00 50 E3 11 00 00 CA 88 00 D4 E5 00 00 50 E3" inFile LIB_ARM32

    // PlayerDataModel.get_Remove_ads() @0x1F35618 (int getter) -> mov r0,#1 ; bx lr
    "AC 01 90 E5 1E FF 2F E1 00 10 A0 E1 B0 01 90 E5 63 00 50 E3 64 00 A0 D3 B0 01 81 D5 1E FF 2F E1" asPatternTo
        "01 00 A0 E3 1E FF 2F E1 00 10 A0 E1 B0 01 90 E5 63 00 50 E3 64 00 A0 D3 B0 01 81 D5 1E FF 2F E1" inFile LIB_ARM32

    // RemoveAds.IsRemoveAdsPackage(string) @0x35BB458 -> mov r0,#1 ; bx lr
    "30 48 2D E9 48 51 9F E5 00 40 A0 E1 05 50 8F E0 00 00 D5 E5 00 00 50 E3 10 00 00 1A 34 01 9F E5 00 00 9F E7 2E 2B 03 EB" asPatternTo
        "01 00 A0 E3 1E FF 2F E1 00 40 A0 E1 05 50 8F E0 00 00 D5 E5 00 00 50 E3 10 00 00 1A 34 01 9F E5 00 00 9F E7 2E 2B 03 EB" inFile LIB_ARM32

    // AdHelper.IsVip() @0xB649CC -> mov r0,#1 ; bx lr
    "10 40 2D E9 54 40 9F E5 04 40 8F E0 00 00 D4 E5 00 00 50 E3 04 00 00 1A 44 00 9F E5 00 00 9F E7 11 40 EF EB" asPatternTo
        "01 00 A0 E3 1E FF 2F E1 04 40 8F E0 00 00 D4 E5 00 00 50 E3 04 00 00 1A 44 00 9F E5 00 00 9F E7 11 40 EF EB" inFile LIB_ARM32

    // AdHelper.CheckIfCanShowAds() @0xB6A3B8 -> mov r0,#0 ; bx lr
    "70 40 2D E9 02 8B 2D ED 04 51 9F E5 00 40 A0 E1 05 50 8F E0 00 00 D5 E5 00 00 50 E3 07 00 00 1A" asPatternTo
        "00 00 A0 E3 1E FF 2F E1 04 51 9F E5 00 40 A0 E1 05 50 8F E0 00 00 D5 E5 00 00 50 E3 07 00 00 1A" inFile LIB_ARM32

    // AdHelper.IsEnoughMeStartForAds() @0xB6A90C -> mov r0,#0 ; bx lr
    "F0 48 2D E9 A4 50 9F E5 00 40 A0 E1 05 50 8F E0 00 00 D5 E5 00 00 50 E3 07 00 00 1A 90 00 9F E5" asPatternTo
        "00 00 A0 E3 1E FF 2F E1 00 40 A0 E1 05 50 8F E0 00 00 D5 E5 00 00 50 E3 07 00 00 1A 90 00 9F E5" inFile LIB_ARM32
}

@Suppress("unused")
val magicTiles3RemoveAdsPatch = rawResourcePatch(
    name = "Remove Ads",
    description = "Forces Magic Tiles 3's remove-ads and VIP ad gates on (GetRemoveAds, " +
        "get_Remove_ads, IsRemoveAdsPackage, AdHelper.IsVip) and its ad-show predicates " +
        "off (CheckIfCanShowAds, IsEnoughMeStartForAds), so interstitials never show.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_MAGICTILES3)

    // A re-signed build must survive the native signature check first.
    dependsOn(signatureBypassPatch)

    dependsOn(
        hexPatch(
            ignoreMissingTargetFiles = true,
            block = removeAdsSites
        )
    )
}
