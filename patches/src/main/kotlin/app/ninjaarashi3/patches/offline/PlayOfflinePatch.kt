package app.ninjaarashi3.patches.offline

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.8 · **Play Offline** — starts the game on the local guest save instead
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
 * OFFSETS (1.8 / versionCode 11)
 * ============================================================================
 * `arm64-v8a`: `fileOffset = rva - 0x4000`. `armeabi-v7a`: `fileOffset = rva`; the lib
 * is **A32, not Thumb**. Every verify window occurs exactly once in its lib.
 *
 * ```
 * arm64 0x1EF1358 (file 0x1EED358)  -> b 0x1EFAB48 (CloudSaving.StartGuestGame)
 * arm64 0x1EFAC74 (file 0x1EF6C74)  cbz w8 -> nop (skip no-internet bail-out)
 * arm64 0x1EF2818 (file 0x1EEE818)  -> b 0x1EF5268 (CloudSaving.ShowStartButtons)
 * v7a   0x1181930                    -> b 0x118D7F0 (CloudSaving.StartGuestGame)
 * v7a   0x118D934                    beq   -> nop (skip no-internet bail-out)
 * v7a   0x1183258                    -> b 0x1186738 (CloudSaving.ShowStartButtons)
 * ```
 */
private const val PATCH_NAME = "Ninja Arashi 3 play offline"

private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "CloudSaving.Start -> CloudSaving.StartGuestGame (guest save, no Play Games)",
        rva = 0x1ef1358,
        fileOffset = 0x1eed358,
        verifyHex = "01000014fe57bea9f44f01a9752c01f0",
        // b 0x1efab48 (StartGuestGame); prologue bytes kept
        replacementHex = "fc250014fe57bea9f44f01a9752c01f0",
    ),
    NativeAnchor(
        label = "CloudSaving.StartGuestGame: skip the GameTime.synced bail-out",
        rva = 0x1efac74,
        fileOffset = 0x1ef6c74,
        verifyHex = "e8130034613a40f9a10000b4e00313aa",
        // cbz w8 -> nop (keep the synced save, skip the bail-out)
        replacementHex = "1f2003d5",
    ),
    NativeAnchor(
        label = "CloudSaving.ShowLoginRetry -> CloudSaving.ShowStartButtons (offline start)",
        rva = 0x1ef2818,
        fileOffset = 0x1eee818,
        verifyHex = "fe0f1df8f65701a9f44f02a9762c01d015160190f40301aa",
        // b 0x1ef5268 (ShowStartButtons)
        replacementHex = "940a0014",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "CloudSaving.Start -> CloudSaving.StartGuestGame (guest save, no Play Games)",
        rva = 0x1181930,
        fileOffset = 0x1181930,
        verifyHex = "ffffffea70402de904529fe50040a0e1",
        // b 0x118d7f0 (StartGuestGame); prologue bytes kept
        replacementHex = "ae2f00ea70402de904529fe50040a0e1",
    ),
    NativeAnchor(
        label = "CloudSaving.StartGuestGame: skip the GameTime.synced bail-out",
        rva = 0x118d934,
        fileOffset = 0x118d934,
        verifyHex = "c000000a3c1094e5000051e30400000a",
        // beq -> nop (keep the synced save, skip the bail-out)
        replacementHex = "0000a0e1",
    ),
    NativeAnchor(
        label = "CloudSaving.ShowLoginRetry -> CloudSaving.ShowStartButtons (offline start)",
        rva = 0x1183258,
        fileOffset = 0x1183258,
        verifyHex = "70402de998629fe50040a0e10150a0e1",
        // b 0x1186738 (ShowStartButtons)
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
