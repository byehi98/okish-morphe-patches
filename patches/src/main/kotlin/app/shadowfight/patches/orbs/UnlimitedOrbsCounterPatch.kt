package app.shadowfight.patches.orbs

import app.morphe.patcher.patch.rawResourcePatch
import app.shadowfight.patches.shared.Constants.COMPATIBILITY_SHADOW_FIGHT_2
import app.shadowfight.patches.shared.NativeSite
import app.shadowfight.patches.shared.applyNativeSites

private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_V7A = "lib/armeabi-v7a/libil2cpp.so"

/**
 * Shadow Fight 2 2.46.0 — **Unlimited Shadow Orbs (Display only)** (`libil2cpp.so`, both ABIs).
 *
 * Shadow Orbs (`forge_green` / `forge_red` / `forge_purple`) are ordinary `ACHLOMELAJE` wallet
 * entries; the only spend path is the server-side `Item_Recipe (16)` craft, and the client has no
 * deduct or affordability gate anywhere on it (`analysis/shadow-fight-2/notes/orbs-forge-currency.md`
 * §3.2, §6). A byte patch therefore **cannot** grant orbs — this patch is a **cosmetic read-time
 * counter override**.
 *
 * One site per ABI — option **A**, `ACHLOMELAJE.FCPIAEEKGEL(HBNENINHPGF)` (§4.1/§4.2):
 *
 * - arm64 RVA `0x3061B54` (file `0x305DB54`), v7a RVA `0x25DC5E4` (file == RVA).
 * - Prologue replaced with `movz w0,#0x270F ; ret` (arm64) / `movw r0,#0x270F ; bx lr` (v7a),
 *   i.e. a constant **9999**. The whole getter body is bypassed, so no `ObscuredInt` struct is read
 *   or written and no plain-text value ever appears in memory for ACTk's `ObscuredCheatingDetector`
 *   to compare against.
 *
 * **Honest scope:** this is the descriptor-keyed getter, so *every* string-keyed wallet currency
 * that flows through it reads 9999 — all three Shadow Orbs, the `ForgeMaterial1/2/3` materials and
 * the raid currency, not just orbs. It does **not** create, grant or spend orbs, and it does not
 * change craft outcomes: the craft request's price list is built from `GGLKHCAIGDI.NPCHMJCMNDM`
 * and never reads this getter (§3.4). The three call sites are `MaterialPriceUI.Refresh`,
 * `MenuMaterialUI.get_MaterialCount` and the XML↔wallet bridge
 * `MFEIPBOPIFF.OPPGJCNGIHG` (read `0x347D014`, write `0x347D098`) — and because the bridge
 * **round-trips** this getter back into the save, the inflated 9999 can be written into
 * `users.xml` (the file is re-hashed by the same writer, so the save stays loadable).
 *
 * **Why it is not orbs-guarded:** an in-place `GKFAEIJNFED == CURRENCY_GROUP_FORGE` guard needs
 * `ldr w8,[x1,#0x10] ; cmp w8,#1 ; b.ne …` around the override, ≈60 B, while the whole getter body
 * is only ≈40 B — no room without a code cave, and relocating into one is unsafe under Beebyte +
 * IL2CPP method tables. Patching the *call sites* instead is not viable either: on v7a the three
 * calls are dispatched indirectly (`blx`-style) through method pointers, so there is no `bl
 * <getter>` instruction to retarget. Hence the blunt getter override, shipped **enabled by default**
 * (`default = true`) — the KDoc risks below are the trade-off, and the patch can be turned off in
 * the patcher if a detector or a mismatched shop price bites.
 *
 * **Risks:** ACTk obscured-value cheating detectors can react to impossible balances; the server
 * re-syncs this wallet through `NLPJLHOEAOE.CLIDHAEENEC` → `GHLNGBDFENI` on login and on any
 * transactional response, which overwrites the local counter until the getter overrides it again
 * (i.e. the display is always 9999 while the server's record is untouched — expect mismatched
 * shop/price maths if anything reconciles the two).
 *
 * Window uniqueness: the arm64 8-byte window and the v7a 12-byte window each occur exactly **once**
 * in the shipped library (`applyNativeSites` aborts with zero writes otherwise).
 */
@Suppress("unused")
val shadowFight2UnlimitedOrbsCounterPatch = rawResourcePatch(
    name = "Unlimited Shadow Orbs (Display)",
    description = "Shows 9999 for every wallet currency read through the descriptor getter — all " +
        "three Shadow Orbs, forge materials and raid currency. Cosmetic only: it does not create " +
        "or grant orbs and does not change craft outcomes (use Force Enchant Button for that), and " +
        "the inflated values can be written back into the save; the server re-syncs on login " +
        "(native libil2cpp.so, arm64-v8a + armeabi-v7a). On by default — turn it off if a shop " +
        "price or a cheat detector complains about the 9999.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_SHADOW_FIGHT_2)

    execute {
        applyNativeSites(
            patchName = "Unlimited Shadow Orbs (Display) (2.46.0)",
            libs = linkedMapOf(
                LIB_ARM64 to listOf(
                    // §4.2 — ACHLOMELAJE.FCPIAEEKGEL(HBNENINHPGF): constant 9999.
                    NativeSite(
                        label = "orbs getter (arm64)",
                        verifyHex = "fe0f1ff858f1ff97",
                        replacementHex = "e0e18452c0035fd6",
                    ),
                ),
                LIB_V7A to listOf(
                    // §4.2 — ACHLOMELAJE.FCPIAEEKGEL(HBNENINHPGF): constant 9999 in r0.
                    NativeSite(
                        label = "orbs getter (v7a)",
                        verifyHex = "00482de908d04de295edffeb",
                        replacementHex = "0f0702e31eff2fe1",
                    ),
                ),
            ),
        )
    }
}
