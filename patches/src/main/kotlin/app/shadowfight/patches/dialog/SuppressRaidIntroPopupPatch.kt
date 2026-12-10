package app.shadowfight.patches.dialog

import app.morphe.patcher.patch.rawResourcePatch
import app.shadowfight.patches.shared.Constants.COMPATIBILITY_SHADOW_FIGHT_2
import app.shadowfight.patches.shared.NativeSite
import app.shadowfight.patches.shared.applyNativeSites

private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_V7A = "lib/armeabi-v7a/libil2cpp.so"

/**
 * Shadow Fight 2 2.46.0 — **Suppress the VOLCANO raid-intro popup** (`libil2cpp.so`, both ABIs).
 *
 * The forced Raids tutorial quest `StartRaidTutorialAndDownloadBundles` opens a `StoryDialog` with
 * the header word key `RAIDBOSS_FIRE` ("VOLCANO") and the text
 * "Are you trying to correct your mistake? You opened the Gates, but only the Eternals can
 * eliminate the Shadow contagion. Not being one of us, you are weak." (word key `dlgRaidIntro1`,
 * single **MORE** button, followed by a 13.42 MB bundle download). The tutorial needs an online
 * session to advance, so on an offline /￼
Shadow Fight 2
￼com.nekki.shadowfight
￼
close
Prepare to fight with shadows! re-signed build it never completes and the popup keeps
 * coming back.
 *
 * Instance logcat (Unity) shows **two independent** quest paths that queue that tutorial:
 *
 * 1. map/boot, through the bundle-installer check:
 *
 *        [Quests] added to stack: StartRaidTutorialAndDownloadBundles
 *          Nekki.SF2.Core.Quests.QuestsManager$$AddActionQuest(List)
 *          ACHLOMELAJE$$PJNFEIMKILE()
 *
 * 2. **fight end**, through a launcher quest that starts the tutorial *by name*:
 *
 *        [Quests] added to stack: RaidTutorialLauncherFightEnd
 *          QuestsManager$$ScheduleQuests
 *          FCJBEKHDLAF$$MGEMOHEBNPF()
 *        Quest RaidTutorialLauncherFightEnd started
 *          FPPKHNNABAD$$IKDPMKOIDMP(...)          <- run quest step
 *          PHLKGOCKIGP$$MAHFCKJGBPP(...)          <- step type "start quest"
 *          PHLKGOCKIGP$$COOGOEJJHMK(String)       <- QuestsManager.ScheduleQuests(quest)
 *          QuestsManager$$AddQuestToStack(...)
 *          ...
 *          [BaseDialog] init. StoryDialog, header = RAIDBOSS_FIRE
 *
 * The dialog itself is fully data-driven (the word keys come from the downloaded quest bundle and
 * the local Word table), so there is no dialog factory to switch off — the tutorial quest has to
 * be stopped before it runs. Both entry paths are therefore closed:
 *
 * - **Path 1**: `ACHLOMELAJE.PJNFEIMKILE` contains the only `QuestsManager.AddActionQuest` call in
 *   the binary (arm64 `0x305AA3C`, v7a `0x25D3B5C`); it is changed to `nop`. Its caller is a void
 *   method that tail-branches into it, so the discarded `bool` cannot leak anywhere.
 * - **Path 2**: `PHLKGOCKIGP.MAHFCKJGBPP` is the quest step type **"start quest by name"**. It runs
 *   the base step execute, then `COOGOEJJHMK(this.name)` — the name is loaded from field `0x68` —
 *   and finally tail-calls the base step-complete (`BOFEMGGNODC.FGNINNOOCCL`). The `bool` result of
 *   `COOGOEJJHMK` is **not used** (the epilogue reloads `x0 = this`), so that single `bl` is changed
 *   to `nop`:
 *     - arm64 `0x3189180` (`bl 0x318919C`, word `0x94000007`).
 *     - v7a  `0x2748760` (`bl 0x2748780`, word `0xEB000006`).
 *
 *   The step still completes normally, the launcher quest simply never starts the tutorial, and the
 *   dialog never gets queued.
 *
 * Side effect (intended, documented): every quest step of this type is inert, so the child quests
 * that display the **starter-pack, "news" and offer/discount popups** (`StarterPackOnRestart`,
 * `StarterPackDialog`, `ShowNews`, `PremiumPackZone1Dialog`, `ShowOfferBuyDialogForJustStartedOffers`,
 * `DiscountRollSuccessLvl5`) are no longer queued either. Their parent quests still run and finish,
 * and story dialogue is unaffected — story `StoryDialog`s (`characterMay`, `characterSensei`, …) are
 * opened directly by the quest *dialog* step (`PFOMHOLCODE`), not by `StartQuest` steps.
 *
 * Site / offset math (code segment mapping differs per ABI):
 *  - arm64: file offset = RVA − `0x4000`.
 *  - v7a:   file offset = RVA.
 *
 * All four verify windows (32 B starting exactly at the edited instruction) occur exactly **once**
 * in the shipped library, so a shifted build aborts before a single byte is written.
 *
 * **Do not touch**: `QuestsManager.AddQuestToStack` / `ScheduleQuests` (shared by every quest),
 * `GCIFMNHADDF.ACDDKABEBAP` / `IEHJBHAHKDJ` (global dialog queue), `PFOMHOLCODE` (quest dialog
 * step), `BaseDialog.GIENGNEGHPJ`, `StoryDialog` / `StrangerDialog`, and the bodies of
 * `ACHLOMELAJE.PJNFEIMKILE` / `PHLKGOCKIGP.MAHFCKJGBPP` other than the two `bl` instructions above.
 */
@Suppress("unused")
val shadowFight2SuppressRaidIntroPopupPatch = rawResourcePatch(
    name = "Suppress VOLCANO raid popup",
    description = "Stops the VOLCANO raid-intro dialog (\"You opened the Gates…\", MORE button) " +
            "that the forced Raids tutorial re-queues on map load and after every match on an offline " +
            "build. Two native call sites are NOPed in libil2cpp.so (arm64-v8a + armeabi-v7a): the " +
            "tutorial's quest registration and the \"start quest by name\" step. Stories, quests and " +
            "dialogs are otherwise untouched. Side effect: child quests that only show starter-pack, " +
            "news and offer/discount popups are no longer started; raids stay unavailable.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_SHADOW_FIGHT_2)

    execute {
        applyNativeSites(
            patchName = "Suppress VOLCANO raid popup (2.46.0)",
            libs = linkedMapOf(
                LIB_ARM64 to listOf(
                    // ACHLOMELAJE.PJNFEIMKILE → QuestsManager.AddActionQuest → nop (path 1).
                    NativeSite(
                        label = "RaidTutorialCheck.AddActionQuest call (arm64)",
                        verifyHex = "3ab10a94d80200b4e00318aae1031faaf9b10d94f303002ae0031faad1990f94",
                        replacementHex = "1f2003d5",
                    ),
                    // PHLKGOCKIGP.MAHFCKJGBPP → COOGOEJJHMK(quest name) → nop (path 2, fight end).
                    NativeSite(
                        label = "StartQuest step schedule call (arm64)",
                        verifyHex = "07000094e00313aaf44f42a9f65741a9e1031faafe0743f863ef0414fe57bea9",
                        replacementHex = "1f2003d5",
                    ),
                ),
                LIB_V7A to listOf(
                    // ACHLOMELAJE.PJNFEIMKILE → QuestsManager.AddActionQuest → nop (path 1).
                    NativeSite(
                        label = "RaidTutorialCheck.AddActionQuest call (v7a)",
                        verifyHex = "272e0deb000056e33700000a0600a0e10010a0e39cd710eb0040a0e10000a0e3",
                        replacementHex = "0000a0e1",
                    ),
                    // PHLKGOCKIGP.MAHFCKJGBPP → COOGOEJJHMK(quest name) → nop (path 2, fight end).
                    NativeSite(
                        label = "StartQuest step schedule call (v7a)",
                        verifyHex = "060000eb0400a0e10010a0e37040bde8de1906ea204d3001f4411601d0411601",
                        replacementHex = "0000a0e1",
                    ),
                ),
            ),
        )
    }
}
