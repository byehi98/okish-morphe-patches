package app.shadowfight.patches.dialog

import app.morphe.patcher.patch.rawResourcePatch
import app.shadowfight.patches.shared.Constants.COMPATIBILITY_SHADOW_FIGHT_2
import app.shadowfight.patches.shared.NativeSite
import app.shadowfight.patches.shared.applyNativeSites

private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_V7A = "lib/armeabi-v7a/libil2cpp.so"

/**
 * The only quest that must never be queued: the forced Raids tutorial that opens the VOLCANO
 * `StoryDialog` (header word key `RAIDBOSS_FIRE`, text `dlgRaidIntro1`, single **MORE** button),
 * then tries a 13.42 MB bundle download that can never finish on an offline / re-signed build.
 */
private const val RAID_TUTORIAL_QUEST = "StartRaidTutorialAndDownloadBundles"

/**
 * Shadow Fight 2 2.46.0 — **Suppress the VOLCANO raid-intro popup** (`libil2cpp.so`, both ABIs).
 *
 * The forced Raids tutorial quest `StartRaidTutorialAndDownloadBundles` opens a `StoryDialog` with
 * the header word key `RAIDBOSS_FIRE` ("VOLCANO") and the text "Are you trying to correct your
 * mistake? …" (word key `dlgRaidIntro1`). Word keys and quests are data-driven, so there is no
 * dialog factory to switch off — the quest has to be stopped before it runs.
 *
 * Two independent paths queue that quest:
 *
 * 1. **map load / boot** — the bundle-installer check:
 *
 *        [Quests] added to stack: StartRaidTutorialAndDownloadBundles
 *          QuestsManager$$AddActionQuest(List)
 *          ACHLOMELAJE$$PJNFEIMKILE()
 *
 *    `AddActionQuest(List)` has exactly one caller in the whole binary (inside `PJNFEIMKILE`),
 *    and `PJNFEIMKILE` is reached from a void tail-branch (`IGFGOIGJEFE.MCEDBILCHNA`), so the
 *    discarded `bool` cannot leak. NOPing that single `bl` closes path 1 with no other effect.
 *
 * 2. **fight end** — the launcher quest `RaidTutorialLauncherFightEnd` starts the tutorial
 *    *by name*, and the name is **not** a literal:
 *
 *        Quest RaidTutorialLauncherFightEnd started
 *          FPPKHNNABAD$$IKDPMKOIDMP(...)          <- run quest step
 *          MFBNFJGBPBB$$HAKLDDOPIAF(...)          <- resolves the step's quest name at runtime
 *          PHLKGOCKIGP$$COOGOEJJHMK(String)       <- QuestsManager.ScheduleQuests(ACTIVATE)
 *          QuestsManager$$AddQuestToStack(...)
 *          [BaseDialog] init. StoryDialog, header = RAIDBOSS_FIRE
 *
 *    Hook attempt #1 compared the string at `bl PHLKGOCKIGP.COOGOEJJHMK` with
 *    `RAID_TUTORIAL_QUEST` and never matched: `MFBNFJGBPBB.HAKLDDOPIAF` builds the name through
 *    a virtual call, so the argument is a resolved value, not the quest's registered name.
 *
 *    `QUEST_EVENT_ACTIVATE` itself is **shared**: the same step type activates challenge battles,
 *    zone scripts and promo popups. A blanket NOP there removes the challenge battles from the
 *    map (verified on device: `Error: battle with name=Challenge not found`, dead FIGHT button).
 *
 * ## The guard
 *
 * Every quest that reaches the quest list goes through one method:
 * `QuestsManager.AddQuestToStack(FPPKHNNABAD, bool)` — both the boot path and the fight-end path
 * do (the boot path adds through `AddActionQuest`, the fight-end path through `ScheduleQuests`).
 * Its entry is redirected to a stub that **vetoes only** `RAID_TUTORIAL_QUEST`:
 *
 * - The quest's registered name is `[quest + 0x10]` (arm64) / `[quest + 0x8]` (v7a). This is not
 *   guessed: `QuestsManager.LFENGGKOJDO` builds the `[Quests] added to stack: <name>` log line
 *   from exactly that field (`ldr x1, [x20, #0x10]`), and the log prints
 *   `StartRaidTutorialAndDownloadBundles` on the affected build.
 * - `Il2CppString` layout: `length` at `+0x10` (arm64) / `+0x8` (v7a), UTF-16 `chars` at
 *   `+0x14` (arm64) / `+0xC` (v7a) — verified against `System.String.Equals` in the shipped lib.
 * - The stub checks the length (35), compares all 35 UTF-16 code units, and:
 *   - equal → returns immediately, so the quest is never added (the tutorial never runs);
 *   - otherwise → replays the overwritten first instruction and branches back into the original
 *     `AddQuestToStack` body. Every other quest is added exactly as before.
 * - Registers: arm64 only uses caller-saved `x8–x14`; v7a saves/restores `r4–r7` and uses
 *   `r3`/`r12`/`r4–r6`, so `r0–r2` (the call arguments, incl. the `bool`), `sp` and `lr` are
 *   preserved on both paths.
 *
 * The stub is parked at the start of `QuestsManager.LogQuestsEnded`
 * (arm64 `0x330595C`, v7a `0x291D9C8`) — a logging-only method with **zero** direct `bl`
 * callers in either binary, so nothing in the normal game flow can execute the overwritten
 * bytes. Its verify window (code + UTF-16 literal) occurs exactly once in each shipped library.
 *
 * Site / offset math (code segment mapping differs per ABI):
 *  - arm64: file offset = RVA − `0x4000` (`AddQuestToStack` `0x33058B4` → file `0x33018B4`).
 *  - v7a:   file offset = RVA (`0x291D910`).
 *
 * **Do not touch**: `QuestsManager.ScheduleQuests` (shared by every quest), the
 * `COOGOEJJHMK` "start quest by name" step helper, `GCIFMNHADDF.ACDDKABEBAP` /
 * `IEHJBHAHKDJ` (global dialog queue), `PFOMHOLCODE` (quest dialog step), `BaseDialog`,
 * `StoryDialog` / `StrangerDialog`. Challenges, zone scripts, promos and every other dialogue
 * keep working.
 */
@Suppress("unused")
val shadowFight2SuppressRaidIntroPopupPatch = rawResourcePatch(
    name = "Suppress VOLCANO raid popup",
    description = "Stops the VOLCANO raid-intro dialog (\"You opened the Gates…\", MORE button) " +
            "that the forced Raids tutorial re-queues on map load and after every match on an " +
            "offline build. The boot-time quest registration is NOPed, and the shared " +
            "`AddQuestToStack` entry is hooked by a name guard that vetoes only " +
            "\"$RAID_TUTORIAL_QUEST\". Challenges, zone scripts, promos, stories and every " +
            "other dialogue are untouched (native libil2cpp.so, arm64-v8a + armeabi-v7a).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_SHADOW_FIGHT_2)

    execute {
        applyNativeSites(
            patchName = "Suppress VOLCANO raid popup (2.46.0)",
            libs = linkedMapOf(
                LIB_ARM64 to listOf(
                    // ACHLOMELAJE.PJNFEIMKILE → QuestsManager.AddActionQuest → nop (boot path).
                    NativeSite(
                        label = "RaidTutorialCheck.AddActionQuest call (arm64)",
                        verifyHex = "3ab10a94d80200b4e00318aae1031faaf9b10d94f303002ae0031faad1990f94",
                        replacementHex = "1f2003d5",
                    ),
                    // QuestsManager.AddQuestToStack entry → b name-guard stub.
                    NativeSite(
                        label = "AddQuestToStack entry hook (arm64)",
                        verifyHex = "fe57bea9f44f01a9610200b4f50301aa013840f9f403022af30300aae00315aa",
                        replacementHex = "2a000014",
                    ),
                    // Name guard + UTF-16 literal, parked in dead QuestsManager.LogQuestsEnded.
                    NativeSite(
                        label = "AddQuestToStack name guard (arm64)",
                        verifyHex = "fe67bca9f85f01a9f65702a9f44f03a9148b00d0187200f0884a5d3918e746f9" +
                        "f30300aa08030037c07100f000b845f929979e97007200f000e846f926979e97" +
                        "6070009000f840f923979e97007200f000ec46f920979e97007200f000e446f9" +
                        "1d979e97007200f000f046f91a979e9700700090002847f917979e9728008052" +
                        "884a1d39000340f914700090157200f07326",
                        replacementHex = "210200b4280840f9e80100b4091140b93f8d0071810100540a0000904aa12691" +
                        "0b5100916c0480526d2540784e254078bf010e6b810000548c05007161ffff54" +
                        "c0035fd6fe57bea9c5ffff175300740061007200740052006100690064005400" +
                        "750074006f007200690061006c0041006e00640044006f0077006e006c006f00" +
                        "61006400420075006e0064006c0065007300",
                    ),
                ),
                LIB_V7A to listOf(
                    // ACHLOMELAJE.PJNFEIMKILE → QuestsManager.AddActionQuest → nop (boot path).
                    NativeSite(
                        label = "RaidTutorialCheck.AddActionQuest call (v7a)",
                        verifyHex = "272e0deb000056e33700000a0600a0e10010a0e39cd710eb0040a0e10000a0e3",
                        replacementHex = "0000a0e1",
                    ),
                    // QuestsManager.AddQuestToStack entry → b name-guard stub.
                    NativeSite(
                        label = "AddQuestToStack entry hook (v7a)",
                        verifyHex = "f0482de9387090e50250a0e10160a0e10040a0e1000051e30000001a484f90eb",
                        replacementHex = "2c0000ea",
                    ),
                    // Name guard + UTF-16 literal, parked in dead QuestsManager.LogQuestsEnded.
                    NativeSite(
                        label = "AddQuestToStack name guard (v7a)",
                        verifyHex = "f04b2de910d04de274519fe50040a0e105508fe00000d5e5000050e31600001a" +
                        "60019fe500009fe7684e90eb58019fe500009fe7654e90eb50019fe500009fe7" +
                        "624e90eb48019fe500009fe75f4e90eb40019fe500009fe75c4e90eb38019fe5" +
                        "00009fe7594e90eb30019fe500009fe7564e90eb0100a0e30000c5e520919fe5" +
                        "09909fe7248094e5000099e5741090e5000051e30100001aac4e90eb000099e5" +
                        "5c10",
                        replacementHex = "f0002de9000051e31000000a083091e5000053e30d00000a08c093e523005ce3" +
                        "0a00001a30c08fe20c3083e22340a0e3b250d3e0b260dce0060055e10300001a" +
                        "014054e2f9ffff1af000bde81eff2fe1f000bde8f0482de9bbffffea53007400" +
                        "61007200740052006100690064005400750074006f007200690061006c004100" +
                        "6e00640044006f0077006e006c006f0061006400420075006e0064006c006500" +
                        "7300",
                    ),
                ),
            ),
        )
    }
}
