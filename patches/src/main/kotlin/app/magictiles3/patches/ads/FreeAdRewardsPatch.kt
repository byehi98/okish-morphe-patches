package app.magictiles3.patches.ads

import app.magictiles3.patches.security.signatureBypassPatch
import app.magictiles3.patches.shared.Constants.COMPATIBILITY_MAGICTILES3
import app.morphe.patcher.patch.rawResourcePatch
import app.morphe.patches.all.misc.hex.HexPatchBuilder
import app.morphe.patches.all.misc.hex.hexPatch

/**
 * Magic Tiles 3 13.124.006 — **Free Ad Rewards** (rewarded videos grant instantly).
 *
 * Every rewarded-video action funnels into `AdHelper.ShowRewardedVideoAds(...)`, which
 * stores the reward context (`placementId`, `typeReward`, song ids) and then checks an
 * `isClicked` double-entry guard before creating a timeout coroutine, showing the loading
 * UI and asking the ad SDK for a video. A real completion eventually calls
 * `AdHelper.OnVideoRewardResult(FINISH_REWARD_ADS)` → `AdHelper.RewardFinishVideoAd(false)`,
 * whose `TypeReward` switch grants the actual reward (rubies, song unlock, endless mode,
 * gift box, VIP pass by day, theme, …).
 *
 * ### The patch
 *
 * This patch replaces the body of `ShowRewardedVideoAds` **after** its `isClicked` guard
 * with a direct call to `AdHelper.RewardFinishVideoAd(false)` followed by an unconditional
 * branch to `ShowRewardedVideoAds`'s epilogue:
 *
 * ```
 * arm64-v8a:
 *   mov w1, #0              ; useAdTicket = false
 *   mov x0, x19             ; AdHelper this
 *   bl  AdHelper.RewardFinishVideoAd(bool)   ; 0x11557A4
 *   b   0x115509C           ; ShowRewardedVideoAds epilogue
 *
 * armeabi-v7a:
 *   mov r0, r10             ; AdHelper this
 *   mov r1, #0              ; useAdTicket = false
 *   bl  AdHelper.RewardFinishVideoAd(bool)   ; 0xB68E2C
 *   b   0xB68154            ; ShowRewardedVideoAds epilogue
 * ```
 *
 * Because the site is after the `isClicked` guard (and after the context fields were
 * stored), double-trigger protection is preserved and `RewardFinishVideoAd` sees the same
 * inputs a completed video would supply — but the timeout coroutine, loading UI, flag
 * writes and `AdsV2.RewardAds_Show` ad request are all skipped. `RewardFinishVideoAd` does
 * not read `isClicked`/`isAllowShowReward`/`isRetry`, so skipping those flag updates does
 * not affect dispatch.
 *
 * ### Sites (`file offset == RVA` in both libraries; armv7 is A32/ARM)
 *
 * | ABI | patch site | anchor | replacement (16 B prefix + 16 B dead tail) |
 * |---|---|---|---|
 * | arm64-v8a | `0x1154EC0` (inside `AdHelper.ShowRewardedVideoAds`) | 32 B | `mov w1,#0; mov x0,x19; bl 0x11557A4; b 0x115509C` |
 * | armeabi-v7a | `0xB680D4` (inside `AdHelper.ShowRewardedVideoAds`) | 32 B | `mov r0,r10; mov r1,#0; bl 0xB68E2C; b 0xB68154` |
 *
 * Branch encodings verified in the disassembly: arm64 `bl 0x11557A4` + `b 0x115509C`;
 * armv7 `bl 0xB68E2C` + `b 0xB68154`. Each 32 B anchor occurs exactly once in its own
 * library, replacements keep the 32 B anchor length (the original trailing 16 bytes stay
 * as unreachable dead code behind the unconditional branch), and neither window overlaps
 * any anchor in the other `magictiles3` patches. `ignoreMissingTargetFiles = true` keeps
 * single-ABI installs working.
 *
 * ### Caveats
 *
 * - **`useAdTicket = false`** matches the normal `OnVideoRewardResult(FINISH_REWARD_ADS)`
 *   path; do not set it true.
 * - **Types > 47** (`ResultSceneReplay`, `try_song`, `remind_life`, `bonus_token` = 51) take
 *   `RewardFinishVideoAd`'s default arm: analytics plus `MessageBus` `2026
 *   VideoAdsRewarded`, with the actual grant handled by existing subscribers (e.g.
 *   `SeasonPassRewardResultUI` for `bonus_token`). Those flows rely on the normal
 *   `MessageBus 2026` subscriber path — validate them in-game.
 * - **Config dependency**: `RewardFinishVideoAd` reads `ConfigManager.get_GameConfigsFrb()`
 *   and `placementId`; an empty placement takes the non-placement path. Works with the
 *   normal initialised game config.
 * - **Server sync**: reward branches mutate local state and may call
 *   `PlayerDataService.ForceSaveData(true)` / `UpdatePlayerData`. Economy state is synced
 *   to Amanotes' backend and may be reconciled or flagged — test on a throwaway account
 *   and avoid excessive repeated grants.
 * - **Do not** also stub the `AdHelper` wrappers (`UnlockSongsWithVideo`,
 *   `WatchRewardAdsToPlayEndless`, `WatchRWToGetExtraToken`, …) or combine with another
 *   shortcut that calls `RewardFinishVideoAd` for the same click; they are void setters and
 *   a second grant path could double-pay or race.
 * - A re-signed build needs [signatureBypassPatch] (pulled in automatically).
 */
private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_ARM32 = "lib/armeabi-v7a/libil2cpp.so"

/**
 * Native rewarded-video redirect sites for both ABIs, immediately after the `isClicked`
 * guard inside `AdHelper.ShowRewardedVideoAds`. Each anchor occurs exactly once in its
 * library.
 */
private val freeAdRewardsSites: HexPatchBuilder.() -> Unit = {
    // ── arm64-v8a ─────────────────────────────────────────────────────────────
    // AdHelper.ShowRewardedVideoAds @0x1154EC0 (after isClicked guard):
    //   mov x0,x19 ; bl CheckStopTimeOutRoutine ; mov x0,x19 ; bl TimeOutVideoReward
    // -> mov w1,#0 ; mov x0,x19 ; bl RewardFinishVideoAd (@0x11557A4) ; b 0x115509C
    "E0 03 13 AA 22 F8 FF 97 E0 03 13 AA DD 01 00 94 E1 03 00 AA E0 03 13 AA E2 03 1F AA 42 EF 89 94" asPatternTo
        "01 00 80 52 E0 03 13 AA 37 02 00 94 74 00 00 14 E1 03 00 AA E0 03 13 AA E2 03 1F AA 42 EF 89 94" inFile LIB_ARM64

    // ── armeabi-v7a (A32 / ARM, not Thumb; file offset == RVA) ────────────────
    // AdHelper.ShowRewardedVideoAds @0xB680D4 (after isClicked guard):
    //   mov r5,r10 ; ldr r1,[r5,#0x60]! ; cmp r1,#0 ; beq 0xB68104
    // -> mov r0,r10 ; mov r1,#0 ; bl RewardFinishVideoAd (@0xB68E2C) ; b 0xB68154
    "0A 50 A0 E1 60 10 B5 E5 00 00 51 E3 07 00 00 0A 0A 00 A0 E1 00 20 A0 E3 00 40 A0 E3 98 80 00 EB" asPatternTo
        "0A 00 A0 E1 00 10 A0 E3 52 03 00 EB 1B 00 00 EA 0A 00 A0 E1 00 20 A0 E3 00 40 A0 E3 98 80 00 EB" inFile LIB_ARM32
}

@Suppress("unused")
val magicTiles3FreeAdRewardsPatch = rawResourcePatch(
    name = "Free Ad Rewards",
    description = "Rewarded-video rewards are granted instantly when you tap a \"watch " +
        "ad\" reward action — the game's own AdHelper.RewardFinishVideoAd(false) dispatcher " +
        "runs directly, with no ad playback, loading UI or timeout wait.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_MAGICTILES3)

    // A re-signed build must survive the native signature check first.
    dependsOn(signatureBypassPatch)

    dependsOn(
        hexPatch(
            ignoreMissingTargetFiles = true,
            block = freeAdRewardsSites
        )
    )
}
