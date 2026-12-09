package app.ninjaarashi3.patches.offline

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.6 · **Play Offline** — the title screen offers "tap to play" instead
 * of getting stuck on the cloud-save login retry button.
 *
 * The game auto-signs-in to Google Play Games at launch (`CloudSaving`). Play Games
 * login is bound to the **original signing certificate**, so any re-signed / modded
 * build gets `Unknown error` and `CloudSaving.ShowLoginRetry("...")` is called, which:
 *  - deactivates `taptoplay` (the offline "tap to play" button),
 *  - deactivates `spinner`,
 *  - activates `buttonLogin` — the "RETRY" button.
 *
 * Tapping RETRY re-opens the Play Games sheet, which fails again, so the game is
 * effectively unplayable offline on a re-signed build. This patch rewrites
 * `ShowLoginRetry` to tail-call the game's own normal start-screen routine,
 * `ShowStartButtons()`, which re-enables "tap to play" and hides the RETRY button:
 *
 * ```
 * arm64 0x1EE7140 (file 0x1EE3140)  -> b 0x1EE91CC (ShowStartButtons)
 * v7a   0x117BFE4                    -> b 0x117E86C (ShowStartButtons)
 * ```
 *
 * Local progress still works (all `CloudSaving` keys are PlayerPrefs-backed); only
 * cross-device cloud sync is unavailable, which it already was without a valid
 * Play Games session.
 *
 * ============================================================================
 * OFFSETS
 * ============================================================================
 * `arm64-v8a`: `fileOffset = rva - 0x4000`. `armeabi-v7a`: `fileOffset = rva`; the lib
 * is **A32, not Thumb**. Both verify windows (method prologues) occur exactly once.
 */
private const val PATCH_NAME = "Ninja Arashi 3 play offline"

private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "CloudSaving.ShowLoginRetry -> CloudSaving.ShowStartButtons (offline start)",
        rva = 0x1EE7140,
        fileOffset = 0x1EE3140,
        verifyHex = "fe0f1df8f65701a9f44f02a9f62b0190",
        // b 0x1EE91CC
        replacementHex = "23080014",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "CloudSaving.ShowLoginRetry -> CloudSaving.ShowStartButtons (offline start)",
        rva = 0x117BFE4,
        fileOffset = 0x117BFE4,
        verifyHex = "70402de9f8619fe50040a0e10150a0e106608fe00000d6e5000050e31000001a",
        // b 0x117E86C
        replacementHex = "200a00ea",
    ),
)

@Suppress("unused")
val ninjaArashi3PlayOfflinePatch = rawResourcePatch(
    name = "Play Offline",
    description = "Skips the Google Play Games cloud-save login that can never succeed on " +
        "a re-signed build: the title screen shows the game's own \"tap to play\" button " +
        "instead of a RETRY dead-end. Local progress is kept; only cloud sync is absent.",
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
            "$PATCH_NAME: CloudSaving.ShowLoginRetry now shows the offline start buttons" +
                " on every shipped ABI (static in-place edit, no launch code).",
        )
    }
}
