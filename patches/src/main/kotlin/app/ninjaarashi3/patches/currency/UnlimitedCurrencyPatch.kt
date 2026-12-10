package app.ninjaarashi3.patches.currency

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.6 · **Unlimited Currency** — gems, gold, stamina and keys are never
 * consumed. Balances still come from normal gameplay/rewards, but spending can't lower
 * them, so once you have anything you effectively have unlimited of it.
 *
 * Unity 6 / IL2CPP: `CharacterStats` is compiled into `libil2cpp.so`. The spend-side
 * methods are all `void` and are the only writers on the negative side; each entry is
 * replaced with a bare return:
 *
 * | method | arm64 RVA | v7a RVA |
 * |---|---|---|
 * | `DecreaseGem(int,string)` | 0x1E2F8A4 | 0x108480C |
 * | `DecreaseKey(int)` | 0x1E2FB60 | 0x1084B60 |
 * | `DecreaseKeyRare(int)` | 0x1E2FD08 | 0x1084D60 |
 * | `ConsumeStamina(int)` | 0x1E2FE38 | 0x1084EC0 |
 * | `ConsumeGold(int,string)` | 0x1E2FF4C | 0x1084FEC |
 *
 * The matching `Increase*` methods are left untouched, so normal rewards and the Free
 * In-App Purchases / Free Ad Rewards grants still work. This is a one-way "spend is
 * free" edit, not a balance writer, so it cannot corrupt the save with impossible
 * negative values.
 *
 * ============================================================================
 * OFFSETS
 * ============================================================================
 * `arm64-v8a`: `fileOffset = rva - 0x4000`. `armeabi-v7a`: `fileOffset = rva`; the lib
 * is **A32, not Thumb**. The verify window is the minimal unique window for each method
 * (several share identical prologues), so a moved/changed build fails with nothing
 * written.
 */
private const val PATCH_NAME = "Ninja Arashi 3 unlimited currency"

// ── arm64-v8a ───────────────────────────────────────────────────────────────
private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "CharacterStats.DecreaseGem -> no-op",
        rva = 0x1e381bc,
        fileOffset = 0x1e341bc,
        verifyHex = "fe67bca9f85f01a9f65702a9f44f03a937320190d61b01b0f50302aae8a2",
        replacementHex = "c0035fd6",
    ),
    NativeAnchor(
        label = "CharacterStats.DecreaseKey -> no-op",
        rva = 0x1e38478,
        fileOffset = 0x1e34478,
        verifyHex = "fe0f1df8f65701a9f44f02a936320190b51b01f0f303012ac8aa",
        replacementHex = "c0035fd6",
    ),
    NativeAnchor(
        label = "CharacterStats.DecreaseKeyRare -> no-op",
        rva = 0x1e38620,
        fileOffset = 0x1e34620,
        verifyHex = "fe0f1df8f65701a9f44f02a936320190b51b01f0f303012ac8b2",
        replacementHex = "c0035fd6",
    ),
    NativeAnchor(
        label = "CharacterStats.ConsumeStamina -> no-op",
        rva = 0x1e38750,
        fileOffset = 0x1e34750,
        verifyHex = "fe0f1df8f65701a9f44f02a935320190",
        replacementHex = "c0035fd6",
    ),
    NativeAnchor(
        label = "CharacterStats.ConsumeGold -> no-op",
        rva = 0x1e38864,
        fileOffset = 0x1e34864,
        verifyHex = "fe67bca9f85f01a9f65702a9f44f03a937320190d61b01b0f50302aae8ba",
        replacementHex = "c0035fd6",
    ),
)

// ── armeabi-v7a ─────────────────────────────────────────────────────────────
private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "CharacterStats.DecreaseGem -> no-op",
        rva = 0x1088b9c,
        fileOffset = 0x1088b9c,
        verifyHex = "f0472de908529fe50040a0e10280",
        replacementHex = "1eff2fe1",
    ),
    NativeAnchor(
        label = "CharacterStats.DecreaseKey -> no-op",
        rva = 0x1088ef0,
        fileOffset = 0x1088ef0,
        verifyHex = "70402de9dc609fe50040a0e10150a0e106608fe00000d6e5000050e30a00001ac4009fe500009fe74a",
        replacementHex = "1eff2fe1",
    ),
    NativeAnchor(
        label = "CharacterStats.DecreaseKeyRare -> no-op",
        rva = 0x10890f0,
        fileOffset = 0x10890f0,
        verifyHex = "70402de9dc609fe50040a0e10150a0e106608fe00000d6e5000050e30a00001ac4009fe500009fe7ca",
        replacementHex = "1eff2fe1",
    ),
    NativeAnchor(
        label = "CharacterStats.ConsumeStamina -> no-op",
        rva = 0x1089250,
        fileOffset = 0x1089250,
        verifyHex = "f0482de90c619fe50040a0e10150a0e106608fe00000d6e5000050e30700001af4009fe500009fe772",
        replacementHex = "1eff2fe1",
    ),
    NativeAnchor(
        label = "CharacterStats.ConsumeGold -> no-op",
        rva = 0x108937c,
        fileOffset = 0x108937c,
        verifyHex = "f0472de93852",
        replacementHex = "1eff2fe1",
    ),
)

@Suppress("unused")
val ninjaArashi3UnlimitedCurrencyPatch = rawResourcePatch(
    name = "Unlimited Currency",
    description = "Gems, gold, stamina and keys are never spent: the CharacterStats " +
        "DecreaseGem/DecreaseKey/DecreaseKeyRare/ConsumeStamina/ConsumeGold methods are " +
        "no-ops. Normal increases and all free grant patches keep working.",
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
            "$PATCH_NAME: all five spend-side CharacterStats methods are no-ops on every" +
                " shipped ABI (static in-place edit, no launch code).",
        )
    }
}
