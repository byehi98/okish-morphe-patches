package app.shadowfight.patches.dialog

import app.morphe.patcher.patch.rawResourcePatch
import app.shadowfight.patches.shared.Constants.COMPATIBILITY_SHADOW_FIGHT_2
import app.shadowfight.patches.shared.NativeSite
import app.shadowfight.patches.shared.applyNativeSites

private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_V7A = "lib/armeabi-v7a/libil2cpp.so"

/**
 * Shadow Fight 2 2.46.0 — **Suppress the Duel "internet connection" dialog**
 * (`libil2cpp.so`, both ABIs).
 *
 * Tapping **FIGHT** in the Duel panel while offline used to pop a modal
 * `HKMLPEALIII.Simple` dialog (dialog id `340`) titled "DUEL" with the message
 * "You need an internet connection to fight in a Duel." That dialog is built by a **single
 * dedicated factory**, so the whole feature can be switched off without touching the online
 * stack:
 *
 *     JJPNLEPEAFM$$LJMGKILCNBI()   // public static BaseDialog, no parameters
 *
 * The method hard-codes the two localization keys `dlgDuelLockedTitle` /
 * `dlgDuelLockedMessage` (plus the button label strings) and passes `Action<object> = null`
 * to the shared `Simple` dialog builder `JJPNLEPEAFM.OJEGBDGIKGH`. The displayed text is
 * resolved from those keys, so suppressing the code path leaves no stray UI text behind.
 *
 * Because the factory lives in native code and takes no parameters, the cheapest safe
 * suppression is to overwrite its first instruction with an immediate return:
 *
 *  - arm64: `sub sp, sp, #0x70` (`ff c3 01 d1`) → `ret` (`c0 03 5f d6`, word `0xD65F03C0`).
 *  - v7a:   `push {r4, lr}`    (`10 40 2d e9`) → `bx lr` (`1e ff 2f e1`, word `0xE12FFF1E`).
 *
 * Both are safe today because **every caller discards the return value**: in
 * `InfoBattle.OnFightButtonClick` the `bl` is the last statement of the offline branch
 * (arm64 `0x341759C`, v7a `0x2A6EA1C`) and is followed by the epilogue; in
 * `InfoBattle.HAOKGBLOEFC` (panel refresh, arm64 `0x3419374`, v7a `0x2A71358`) the result is
 * ignored and the panel then refreshes through `UpdateBattleInfo`. The callers also zero the
 * return register before the call (`mov x0, xzr` / `mov r0, #0`), so an early `ret` / `bx lr`
 * hands back exactly what the callers already expect — no null deref, no dangling state and no
 * callback (the factory passes a null `Action<object>` to the builder, so the dialog can never
 * have triggered game logic anyway).
 *
 * Site / offset math (code segment mapping differs per ABI, so both are stated explicitly):
 *  - arm64: file offset = RVA − `0x4000` → `LJMGKILCNBI` RVA `0x353173C` = file `0x352D73C`.
 *  - v7a:   file offset = RVA (code is 1:1) → `LJMGKILCNBI` RVA `0x2BCCEAC` = file `0x2BCCEAC`.
 *
 * Verify windows: the 32-byte arm64 window (prologue + the first two `adrp`s, the `ldrb` and the
 * `ldr` pair) occurs exactly once in the arm64 library. On v7a a 32-byte window is **not**
 * unique — three sibling dialog builders share the same `push`/`sub`/`ldr` prologue — so the
 * full 40-byte window is used, which occurs exactly once.
 *
 * **Do not touch**: the internet reachability helper `IEICNBBBNEJ.EHLKEFJNKPA` (arm64
 * `0x1CC9B44`, v7a `0xF63A44`) and `InternetUtils` are shared by ads, cloud saves, quests and
 * the rest of the networking code — patching them would make offline code believe it is online.
 * Likewise the shared builder `JJPNLEPEAFM.OJEGBDGIKGH`, the dialog manager
 * `GCIFMNHADDF.ACDDKABEBAP`, the dialog config ctor `LKEEMMPKJKK..ctor` and dialog id `340`
 * must stay untouched (all are global). Only this one factory's entry is edited.
 *
 * Expected behaviour: the Duel panel still opens and renders normal battle info; pressing
 * FIGHT while offline is a silent no-op instead of popping the dialog. Online play is
 * unchanged (unsupported), every other dialog (connection lost, raid messages, GPGS sign-in,
 * account link, cooldowns) keeps working because only this factory's entry is modified.
 */
@Suppress("unused")
val shadowFight2SuppressDuelLockedDialogPatch = rawResourcePatch(
    name = "Suppress Duel internet dialog",
    description = "Suppresses the Duel popup \"You need an internet connection to fight in a " +
        "Duel\" by making its dialog factory return immediately (native libil2cpp.so, " +
        "arm64-v8a + armeabi-v7a). Online play stays unchanged/unsupported and the rest of " +
        "the game is untouched.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_SHADOW_FIGHT_2)

    execute {
        applyNativeSites(
            patchName = "Suppress Duel internet dialog (2.46.0)",
            libs = linkedMapOf(
                LIB_ARM64 to listOf(
                    // JJPNLEPEAFM.LJMGKILCNBI prologue → immediate ret (null BaseDialog).
                    NativeSite(
                        label = "JJPNLEPEAFM.LJMGKILCNBI (arm64)",
                        verifyHex = "ffc301d1fe5f04a9f65705a9f44f06a9" +
                            "b37900f0546100b0155f00f0b65e0090",
                        replacementHex = "c0035fd6",
                    ),
                ),
                LIB_V7A to listOf(
                    // JJPNLEPEAFM.LJMGKILCNBI prologue → immediate bx lr (null BaseDialog).
                    NativeSite(
                        label = "JJPNLEPEAFM.LJMGKILCNBI (v7a)",
                        verifyHex = "10402de930d04de2b4409fe504408fe0" +
                            "0000d4e5000050e30d00001aa4009fe5" +
                            "00009fe7309185eb",
                        replacementHex = "1eff2fe1",
                    ),
                ),
            ),
        )
    }
}
