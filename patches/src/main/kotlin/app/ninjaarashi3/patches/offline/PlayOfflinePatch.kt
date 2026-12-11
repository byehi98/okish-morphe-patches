package app.ninjaarashi3.patches.offline

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.7 · **Play Offline** — starts the game on the local guest save instead
 * of attempting a Google Play Games login that can never succeed on a re-signed build.
 *
 * The game auto-signs-in to Play Games at launch: `CloudSaving.Start()` is literally
 * `b CloudSaving.LogInButton`. Play Games login is bound to the **original signing
 * certificate**, so any re-signed / modded build gets `Unknown error`, the login
 * coroutine never completes, and `CloudSaving.LoadGameProgress()` is never called.
 * `CampaignManager.InitCampaign()` then copies a **null** `levelProgress` array, so
 * every ACT map slot runs `StageSlot.ResetSlot()`, which shows a padlock, hides the
 * stage number and makes the slot non-interactive — i.e. the campaign looks completely
 * locked even on a fresh install.
 *
 * This patch redirects `CloudSaving.Start` to `CloudSaving.StartGuestGame`, the routine
 * behind the game's own "Play as Guest" button. It switches to the local `guest` save
 * slot, loads/creates `levelProgress` (`stage 1 = -1` playable, everything after `-2`
 * locked), saves it through `CloudSaving.SaveGameProgress`, sets `isInit`, and finally
 * calls `TapToPlayButton`. Clearing a stage then unlocks the next one through the
 * untouched `CloudSaving.CompleteCampaignLevel`, so progression is exactly like the
 * regular game. The `GameTime.synced` no-internet bail-out inside `StartGuestGame` is
 * also skipped, because the login flow that used to fetch network time never runs.
 *
 * `ShowLoginRetry` is additionally redirected to `ShowStartButtons` as a safety net for
 * any other code path that still reaches the failed-login screen.
 *
 * Local progress still works (all `CloudSaving` keys are PlayerPrefs-backed); only
 * cross-device cloud sync is unavailable, which it already was without a valid
 * Play Games session.
 *
 * ============================================================================
 * OFFSETS (1.7 / versionCode 10)
 * ============================================================================
 * `arm64-v8a`: `fileOffset = rva - 0x4000`. `armeabi-v7a`: `fileOffset = rva`; the lib
 * is **A32, not Thumb**. Every verify window occurs exactly once in its lib.
 *
 * ```
 * arm64 0x1EF0300 (file 0x1EEC300)  -> b 0x1EF9B94 (CloudSaving.StartGuestGame)
 * arm64 0x1EF9CC0 (file 0x1EF5CC0)  cbz w8 -> nop (skip no-internet bail-out)
 * arm64 0x1EF17C0 (file 0x1EED7C0)  -> b 0x1EF4210 (CloudSaving.ShowStartButtons)
 * v7a   0x1181230                    -> b 0x118D1C8 (CloudSaving.StartGuestGame)
 * v7a   0x118D30C                    beq   -> nop (skip no-internet bail-out)
 * v7a   0x1182B58                    -> b 0x1186038 (CloudSaving.ShowStartButtons)
 * ```
 */
private const val PATCH_NAME = "Ninja Arashi 3 play offline"

private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "CloudSaving.Start -> CloudSaving.StartGuestGame (guest save, no Play Games)",
        rva = 0x1ef0300,
        fileOffset = 0x1eec300,
        verifyHex = "01000014fe57bea9f44f01a9752c01b0",
        // b 0x1EF9B94
        replacementHex = "25260014fe57bea9f44f01a9752c01b0",
    ),
    NativeAnchor(
        label = "CloudSaving.StartGuestGame: skip the GameTime.synced no-internet bail-out",
        rva = 0x1ef9cc0,
        fileOffset = 0x1ef5cc0,
        verifyHex = "e8130034613a40f9",
        // cbz w8 -> nop
        replacementHex = "1f2003d5613a40f9",
    ),
    NativeAnchor(
        label = "CloudSaving.ShowLoginRetry -> CloudSaving.ShowStartButtons (offline start)",
        rva = 0x1ef17c0,
        fileOffset = 0x1eed7c0,
        verifyHex = "fe0f1df8f65701a9f44f02a9762c0190f51501d0f4",
        // b 0x1EF4210
        replacementHex = "940a0014",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "CloudSaving.Start -> CloudSaving.StartGuestGame (guest save, no Play Games)",
        rva = 0x1181230,
        fileOffset = 0x1181230,
        verifyHex = "ffffffea70402de904529fe50040a0e1",
        // b 0x118D1C8
        replacementHex = "e42f00ea70402de904529fe50040a0e1",
    ),
    NativeAnchor(
        label = "CloudSaving.StartGuestGame: skip the GameTime.synced no-internet bail-out",
        rva = 0x118d30c,
        fileOffset = 0x118d30c,
        verifyHex = "c000000a3c1094e5",
        // beq -> nop
        replacementHex = "0000a0e13c1094e5",
    ),
    NativeAnchor(
        label = "CloudSaving.ShowLoginRetry -> CloudSaving.ShowStartButtons (offline start)",
        rva = 0x1182b58,
        fileOffset = 0x1182b58,
        verifyHex = "70402de99862",
        // b 0x1186038
        replacementHex = "360d00ea",
    ),
)

@Suppress("unused")
val ninjaArashi3PlayOfflinePatch = rawResourcePatch(
    name = "Play Offline",
    description = "Skips the Google Play Games login that can never succeed on a re-signed " +
        "build and starts on the local guest save instead: stage 1 is unlocked and later " +
        "stages unlock one by one as you clear them, exactly like the regular game. The " +
        "title screen shows the game's own \"tap to play\" button instead of a RETRY " +
        "dead-end; local progress is kept, only cloud sync is absent.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_NINJA_ARASHI_3)

    execute {
        applyNativeEdits(
            patchName = PATCH_NAME,
            targets = listOf(
                AbiEdits("arm64-v8a", ARM64_ANCHORS),
                AbiEdits("armeabi-v7a", ARM32_ANCHORS),
            ),
        )
        println(
            "$PATCH_NAME: CloudSaving.Start loads the local guest save instead of Play Games " +
                "and ShowLoginRetry falls back to the start buttons, on every shipped ABI " +
                "(static in-place edits, no launch code).",
        )
    }
}
