package app.shadowfight.patches.forge

import app.morphe.patcher.patch.rawResourcePatch
import app.shadowfight.patches.shared.Constants.COMPATIBILITY_SHADOW_FIGHT_2
import app.shadowfight.patches.shared.NativeSite
import app.shadowfight.patches.shared.applyNativeSites

private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_V7A = "lib/armeabi-v7a/libil2cpp.so"

/**
 * Shadow Fight 2 2.46.0 — **Free Enchanting (Shadow Orbs)** (`libil2cpp.so`, both ABIs).
 *
 * **BROKEN — do not enable (kept for reference, `default = false`).** On device (v13 build) site 1
 * empties the enchant tier list, and `GGLKHCAIGDI.NPCHMJCMNDM` — the very list this predicate
 * filters — is also the data source for `RecipePriceUI.RefreshMaterials`' price cells. The result
 * is that the enchant panel renders with **no options at all**: the menu is unusable rather than
 * free. The patch is therefore shipped disabled; `forge/ForceEnchantButtonPatch.kt` replaces it.
 *
 * **Experimental / server-dependent.** The client never proves affordability: the forge/enchant
 * button (`ShopScene.OMOHFLMFCOG` → `NLPJLHOEAOE.KNHMJABJGIP`) sends the `Item_Recipe (16)` op
 * with a client-built price node, and `MGNPHCAAEIO.IAGKBFCKFKB` / `NLPJLHOEAOE.KMJPPCLIEDG` contain
 * **zero** wallet calls — nothing is deducted locally and nothing is checked locally
 * (`analysis/shadow-fight-2/notes/orbs-forge-currency.md` §3.2). Whether Nekki's server trusts a
 * price list with no entries is **not determinable from the binary** (§4.3; "Inferred" in §5).
 *
 * Note that `GCPMMFAOHHG` does gate the apply button (see `ForceEnchantButtonPatch.kt`), so the
 * "no client affordability check" statement in §3.2 only holds for the *spend* path; the button
 * state is a separate, real gate.
 *
 * Two sites are patched per ABI, matching the byte-verified windows in
 * `analysis/shadow-fight-2/notes/orbs-forge-currency.md` §4.1 option **E** and §4.2:
 *
 * 1. **Price-tier matcher** `PFECHOJADFA.BNNIDPDMOIL(item, level)` — arm64 RVA `0x34CD864`
 *    (file `0x34C9864`), v7a RVA `0x2B524CC` (file == RVA). Returned `false`:
 *    `mov w0,#0 ; ret` (arm64) / `mov r0,#0 ; bx lr` (v7a). Its only consumer is
 *    `GGLKHCAIGDI.NPCHMJCMNDM(item, level, bool)` (§3.3), which filters the recipe's
 *    `NICGLFEBNFM` list (`List<PFECHOJADFA>`, `[recipe+0x38]`) through this predicate and unions
 *    the surviving tiers' `PAPANCDPPIF` price lists (`List<PKKLIJLIKGF>`, `[tier+0x18]`). With no
 *    tier matching, the price list handed to the `Item_Recipe` payload is **empty** — a zero-price
 *    craft request.
 * 2. **Recipe availability flag** `GGLKHCAIGDI.EMFCFMDNOBE()` — arm64 RVA `0x33A5F78`
 *    (file `0x33A1F78`), v7a RVA `0x29E1320` (file == RVA). Returned `true`:
 *    `mov w0,#1 ; ret` (arm64) / `mov r0,#1 ; bx lr` (v7a). Its single caller is
 *    `RecipeUI.Refresh` (`0x312F6F4`), which stores the result in `this+0x98`. Since site 1 empties
 *    the price list, the natural "satisfiable price count" (`GCPMMFAOHHG`) collapses to 0 and the
 *    recipe row would grey out; forcing this flag keeps the row enabled so the (empty-price) craft
 *    request can still be issued from the UI.
 *
 * **Blast radius — read this:** `PFECHOJADFA.BNNIDPDMOIL` is not exclusive to enchanting. Every
 * recipe price tier in the build is a `PFECHOJADFA` (§3.4), including the **upgrade** requirement
 * tiers in `GGLKHCAIGDI.HEHMAPDMHIG` (`[recipe+0x28]`) that are resolved through the same matcher,
 * so upgrade costs effectively also become "no tier matches". Site 2 additionally forces the
 * availability label true for *all* recipes, not just enchantment. Both edits are per-session
 * display/request-shape overrides — no wallet value is written, so the save hash stays valid — but
 * the server may simply reject or re-price the request, in which case nothing happens at all.
 *
 * Window uniqueness: each arm64 window is 20 B / 12 B and occurs exactly **once** in the shipped
 * library. The v7a matcher needs the **full 52-byte** window — a shorter window collides with the
 * twin matcher (28 B ⇒ 2 hits, verified), so it must not be shrunk. `applyNativeSites` aborts with
 * zero bytes written if any window resolves to anything other than exactly one hit.
 *
 * The byte sites below are unchanged from the original (broken) implementation and are kept so the
 * analysis stays reproducible; B1 (`GGLKHCAIGDI.EMFCFMDNOBE`) is documented because it is the
 * correct half of the idea — the recipe row availability flag — and is subsumed by the button
 * gate that `ForceEnchantButtonPatch` removes.
 */
@Suppress("unused")
val shadowFight2FreeEnchantingPatch = rawResourcePatch(
    name = "Free Enchanting (Shadow Orbs)",
    description = "BROKEN — do not enable: it empties the enchant tier list, which is also the " +
        "data source for RecipePriceUI.RefreshMaterials, so the enchant panel renders with no " +
        "options at all. Kept disabled for reference; use \"Force Enchant Button\" instead " +
        "(native libil2cpp.so, arm64-v8a + armeabi-v7a).",
    default = false,
) {
    compatibleWith(COMPATIBILITY_SHADOW_FIGHT_2)

    execute {
        applyNativeSites(
            patchName = "Free Enchanting (2.46.0)",
            libs = linkedMapOf(
                LIB_ARM64 to listOf(
                    // §4.2 — PFECHOJADFA.BNNIDPDMOIL: no tier matches ⇒ empty price list.
                    NativeSite(
                        label = "free-enchant tier matcher (arm64)",
                        verifyHex = "ff4301d1fe1300f9f65703a9f44f04a9d67c00f0",
                        replacementHex = "00008052c0035fd6",
                    ),
                    // §4.2 — GGLKHCAIGDI.EMFCFMDNOBE: keep the recipe row usable.
                    NativeSite(
                        label = "free-enchant availability flag (arm64)",
                        verifyHex = "fe0f1ff8e3031f2a37feff97",
                        replacementHex = "20008052c0035fd6",
                    ),
                ),
                LIB_V7A to listOf(
                    // §4.2 — PFECHOJADFA.BNNIDPDMOIL: 52 B window only; 28 B matches a twin matcher.
                    NativeSite(
                        label = "free-enchant tier matcher (v7a)",
                        verifyHex = "f04b2de910d04de294719fe50060a0e10240a0e10150a0e107708fe0" +
                            "0000d7e5000050e30d00001a78019fe500009fe7a57b87eb",
                        replacementHex = "0000a0e31eff2fe1",
                    ),
                    // §4.2 — GGLKHCAIGDI.EMFCFMDNOBE: keep the recipe row usable.
                    NativeSite(
                        label = "free-enchant availability flag (v7a)",
                        verifyHex = "10402de908d04de20030a0e3",
                        replacementHex = "0100a0e31eff2fe1",
                    ),
                ),
            ),
        )
    }
}
