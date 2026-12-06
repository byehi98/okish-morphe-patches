package app.shadowfight.patches.login

import app.morphe.patcher.patch.rawResourcePatch
import app.shadowfight.patches.shared.Constants.COMPATIBILITY_SHADOW_FIGHT_2
import app.shadowfight.patches.shared.NativeSite
import app.shadowfight.patches.shared.applyNativeSites

private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_V7A = "lib/armeabi-v7a/libil2cpp.so"

/**
 * Shadow Fight 2 2.46.0 — **Skip Google Play sign-in** (`libil2cpp.so`, both ABIs).
 *
 * At launch the game runs a startup operation `AGGMBMDDJIO`
 * (`Nekki.SF2.*.ApplicationStartAccountLoginNotify`, TypeDefIndex 2871) that implements
 * `IJIHLBLCJMG`. The startup sequencer `IJCLCKIJJDH.HIDNIOLOJMJ(list)` subscribes to the
 * operation's completion observable (`MFBFOBDKLBC.KBFGMPBOELJ`) **first**, and only then
 * tail-calls its interface slot 2 (`NKLGCNHLBAF`) — see arm64 `0x3530588`.
 *
 * `AGGMBMDDJIO.NKLGCNHLBAF()`:
 *  1. loads Play Games achievements (`GGAFBEMCEIN.GIENGNEGHPJ`),
 *  2. reads the gaming-service login state (`IMAPABEJECG.MEHFGJDCBDP`),
 *  3. when not signed in, registers `GGAFBEMCEIN.LDMPHMGMJAK(APBDPCPHEHJ)`, which starts the
 *     `AuthenticateRoutine` coroutine (`GGAFBEMCEIN.EIBLHJKINEN`) → interactive
 *     `Play Games` sign-in prompt,
 *  4. the auth result handler (`APBDPCPHEHJ` → `FNGGGHDJLDA` → `BIHMDHFALKA`) opens game
 *     dialog **62** with `RetryLogin` / `Continue`, i.e. the "progress will be lost without
 *     Google Play Games" warning.
 *
 * Tapping **Continue** runs `AGGMBMDDJIO.JLJMBIHGFJL(Continue)` which does exactly:
 *
 *     mov w1, #1
 *     mov x2, #0
 *     b   IJIHLBLCJMG.FGNINNOOCCL(this, true)   // OnNext(true) on the completion Subject
 *
 * so the startup operation completes with `true` and the game proceeds to the main menu
 * without an account. This patch overwrites the `NKLGCNHLBAF` prologue with that same
 * three-instruction sequence, so the sign-in prompt, the auth coroutine and the warning
 * dialog never happen, and the operation completes immediately (the subscriber is already
 * attached, so the synchronous `OnNext` is delivered).
 *
 * Signing in later from the in-game settings still works: `SettingsDialog` / `ProfileScene`
 * call `IMAPABEJECG.KJFENNDOBOB` directly and are untouched by this patch.
 *
 * Sites (file offsets):
 *  - arm64: `NKLGCNHLBAF` RVA `0x343B7F4` (file `0x34377F4`); `FGNINNOOCCL` RVA `0x34A5FF4`.
 *  - v7a:   `NKLGCNHLBAF` RVA `0x2A9CB58` (file `0x2A9CB58`); `FGNINNOOCCL` RVA `0x2B21358`.
 *
 * Each verify window occurs exactly once in the shipped library (24-byte windows; the
 * arm64 prologue alone is shared with thousands of methods, so the window includes the
 * first two `adrp`s and the `ldrb`/`ldr` pair to stay unique).
 *
 * The final stub instruction is a direct branch, so get the base right (both ABIs differ):
 *  - A64 `b` is relative to the instruction itself: `0x343B7FC + (0x1A9FE << 2)` = `0x34A5FF4`;
 *    an off-by-one-word here lands on the previous method's `bl <throw NRE>` and the game
 *    aborts with `uncaught exception of type Il2CppExceptionWrapper`.
 *  - A32 `b` is relative to `insn + 8`: `0x2A9CB68 + (0x21200 << 2)` = `0x2B21358`.
 */
@Suppress("unused")
val shadowFight2SkipGamingServiceSignInPatch = rawResourcePatch(
    name = "Skip Google Play sign-in",
    description = "Launches straight into the game as a guest: skips the Play Games sign-in " +
        "prompt and the \"progress will be lost\" cloud-save warning at startup " +
        "(native libil2cpp.so, arm64-v8a + armeabi-v7a). Signing in later from the in-game " +
        "settings still works.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_SHADOW_FIGHT_2)

    execute {
        applyNativeSites(
            patchName = "Skip Google Play sign-in (2.46.0)",
            libs = linkedMapOf(
                LIB_ARM64 to listOf(
                    // AGGMBMDDJIO.NKLGCNHLBAF prologue → complete the startup op as "Continue".
                    NativeSite(
                        label = "ApplicationStartAccountLoginNotify.NKLGCNHLBAF (arm64)",
                        verifyHex = "fe0f1cf8f85f01a9f65702a9f44f03a9758100b0946700f0",
                        replacementHex = "21008052e2031faafea90114",
                    ),
                ),
                LIB_V7A to listOf(
                    // AGGMBMDDJIO.NKLGCNHLBAF prologue → complete the startup op as "Continue".
                    NativeSite(
                        label = "ApplicationStartAccountLoginNotify.NKLGCNHLBAF (v7a)",
                        verifyHex = "f04b2de920439fe50080a0e104408fe00000d4e5000050e3",
                        replacementHex = "0110a0e30020a0e3fc1102ea",
                    ),
                ),
            ),
        )
    }
}
