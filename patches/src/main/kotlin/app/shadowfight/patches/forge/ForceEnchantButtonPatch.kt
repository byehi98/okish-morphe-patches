package app.shadowfight.patches.forge

import app.morphe.patcher.patch.rawResourcePatch
import app.shadowfight.patches.shared.Constants.COMPATIBILITY_SHADOW_FIGHT_2
import app.shadowfight.patches.shared.NativeSite
import app.shadowfight.patches.shared.applyNativeSites

private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_V7A = "lib/armeabi-v7a/libil2cpp.so"

/**
 * Shadow Fight 2 2.46.0 — **Force Enchant Button** (`libil2cpp.so`, both ABIs).
 *
 * `PropertiesPanelContent.NeedToRefreshButtons` (the `ForgePanel` view, `0x34C43E0`) runs **two**
 * independent client-side gates, in this order, before it feeds `Button.set_interactable`:
 *
 * ```
 * NeedToRefreshButtons                                0x34C43E0
 *   mov x0,x20 ; mov x1,x21                           ; recipe, item
 *   bl  GGLKHCAIGDI.DDAKFOBLNJL  @0x34C45D4 -> 0x33A6ED0   <-- GATE 1 (site 2)
 *   tbz w0,#0, 0x34C477C         @0x34C45D8                 ; false -> interactable = 0
 *   ...
 *   ldr w2,[x0,#0xcc]            @0x34C45F0                 ; item level
 *   bl  GGLKHCAIGDI.EJOADHBJICP  @0x34C4600 -> 0x33A7448   <-- GATE 2 (site 1)
 *   b   0x34C4780                                            ; Button.set_interactable(result)
 * ```
 *
 * **Gate 1 — `GGLKHCAIGDI.DDAKFOBLNJL(HOOAAGABMBL)` `0x33A6ED0` ("is this recipe affordable?").**
 * It resolves the price node through `GPGGNMAFOJD(recipe, item)`, iterates `[node+0x60]`
 * (`List<BNKBGIIJNLF>`), and for every entry does:
 *
 * ```
 * bl  ACHLOMELAJE.FCPIAEEKGEL(string key)   0x33A700C -> 0x305B17C   ; name-keyed getter
 * mov w20,w0                                                          ; real balance
 * ldp x0,x1,[x25,#0x18] ; bl 0x1BBB9F8                                ; decrypt required amount
 * cmp w20,w0 ; b.ge loop                                             ; any shortfall -> false
 * ```
 *
 * `DDAKFOBLNJL` is the **single** "can this recipe be afforded" predicate, and it is consulted
 * from **four** places — which is why its own prologue is patched rather than one call site:
 *
 * | caller | RVA | what a `false` does |
 * |---|---|---|
 * | `PropertiesPanelContent.NeedToRefreshButtons` | `0x34C45D4` | APPLY button stays non-interactable |
 * | `NLPJLHOEAOE.JCBIELDFDFN` (recipe/craft **request builder**) | `0x32027E4` | request is built as **error code 14** and never sent |
 * | `MMDPNDAECII.IEALNGPAPAF` (usable-recipe counter) | `0x339A808` | "enchant available" indicators count 0 |
 * | `LEGDPJHPEOB.EDGFKLMHKLH` | `0x354CF98` | recipe reported as unaffordable |
 *
 * The request builder is the one that matters after the dialog opens:
 *
 * ```
 * 32027e4: bl   0x33A6ED0          ; GGLKHCAIGDI.DDAKFOBLNJL(item) — real balance check
 * 32027e8: tst  w0, #0x1
 * 32027ec: mov  w8, #0xe           ; 14
 * 32027f8: csel w26, w8, wzr, ne   ; not affordable -> error code 14
 * ```
 *
 * That is exactly the observed failure mode: the confirmation dialog opens (the button gate was
 * forced), the player confirms, and May answers *"You can buy gems in the store."* because the
 * craft request was stamped with error 14 instead of being sent. A call-site-only edit in
 * `NeedToRefreshButtons` cannot fix that; the prologue patch covers all four callers at once.
 *
 * This is also why the "9999" display patch never un-greyed the button: the display patch
 * rewrites the **descriptor-keyed** getter `ACHLOMELAJE.FCPIAEEKGEL(HBNENINHPGF)` `0x3061B54`
 * (§4.1 **A**), while gate 1 compares against the **name-keyed** overload
 * `FCPIAEEKGEL(string)` `0x305B17C` (**A2**). Overriding `DDAKFOBLNJL` side-steps both getters:
 * it is a boolean predicate and **writes no balance**, so `A2` (which would also lift every other
 * keyed read: Materials, RaidCurr, Connection, tickets) stays out of the shipped set.
 *
 * **Gate 2 — `GGLKHCAIGDI.EJOADHBJICP(HOOAAGABMBL, int)` `0x33A7448`** is seven instructions:
 * `str x30,[sp,#-0x10]! ; mov w3,#1 ; bl GCPMMFAOHHG ; cmp w0,#0 ; cset w0,gt ;
 * ldr x30,[sp],#0x10 ; ret` — i.e. "at least one price entry is satisfiable". Its **prologue is
 * replaced with `return true`**.
 *
 * Note what gate 2 alone was not enough for: `GCPMMFAOHHG` `0x33A585C` counts entries
 * unconditionally for `HEFOANCOHDC.OCABLLPNEGL != 0` (SINGLE), but for the COMBO branch
 * (`OCABLLPNEGL == 0`) it consults `KBCOFHAJOCK.CPK KHCAIGLN` `0x350BE14`. Forge orb currencies
 * resolve to COMBO, so that branch reads the real wallet. Forcing `EJOADHBJICP` true made the
 * method return true, but `NeedToRefreshButtons` never reached it while gate 1 returned false.
 *
 * **Verified runtime behaviour (2.46.0, physical device):** the whole enchant flow completes.
 * APPLY becomes interactable, the confirmation dialog opens, ENCHANT sends the craft request and
 * the enchantment is applied — the item's timer starts even though the real orb balance is far
 * below the quoted price (335 `forge_green` / 89 `forge_red`). So the orb cost is **not** enforced
 * server-side for this operation; removing the two client gates is the whole job. The
 * `ForceEnchantButton`-only build (`DDAKFOBLNJL` call-site edit) stopped one layer earlier with
 * May's *"You can buy gems in the store."* dialog, which is what proved the request builder was
 * the missing caller.
 *
 * **What this does not do:** it grants, creates and moves **no** orbs, and the craft request is
 * still built with its normal price list (`GGLKHCAIGDI.NPCHMJCMNDM` / `PFECHOJADFA.BNNIDPDMOIL`
 * are untouched) — the game simply does not reject the request for the shortfall. The real wallet
 * values are never read differently for this decision and never written by this patch.
 *
 * **Blast radius:** both sites are **whole-method prologue** edits, so every caller sees `true`:
 * gate 1 loses its honest answer for `JCBIELDFDFN` / `IEALNGPAPAF` / `EDGFKLMHKLH`, and gate 2
 * loses it for `IEALNGPAPAF(HOOAAGABMBL)` `0x339A6A0` (that counter now includes every recipe —
 * cosmetic "enchant available" indicators). No wallet value is written or read differently, so
 * the save hash stays valid.
 *
 * Sites (every verify window was re-checked against the shipped libraries: `hits == 1`; the
 * replacement is written at the start of the matched window, so each window begins on the very
 * first byte of the method):
 *
 * - Gate 2, arm64 RVA `0x33A7448`, file `0x33A3448` — 28 B window, replace with `mov w0,#1 ; ret`.
 * - Gate 2, v7a RVA `0x29E2C4C`, file `0x29E2C4C` — 32 B window, replace with `mov r0,#1 ; bx lr`.
 *   The 8-byte replacement deliberately leaves the tail of the window untouched: `bx lr` returns
 *   before any of it is reached.
 * - Gate 1, arm64 RVA `0x33A6ED0`, file `0x33A2ED0` — 24 B window, replace with `mov w0,#1 ; ret`.
 * - Gate 1, v7a RVA `0x29E25AC`, file `0x29E25AC` — 32 B window (ARM32/A32, not Thumb), replace
 *   with `mov r0,#1 ; bx lr`.
 */
@Suppress("unused")
val shadowFight2ForceEnchantButtonPatch = rawResourcePatch(
    name = "Force Enchant Button",
    description = "Un-greys the enchant/forge APPLY button and lets the craft request through, " +
        "by replacing the prologues of both client-side gates (GGLKHCAIGDI.DDAKFOBLNJL -> true, " +
        "GGLKHCAIGDI.EJOADHBJICP -> true, native libil2cpp.so, arm64-v8a + armeabi-v7a). " +
        "Verified working on device: enchanting completes and the item's timer starts even when " +
        "the real Shadow Orbs balance is below the quoted price. It grants no orbs itself and " +
        "sends the normal price list.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_SHADOW_FIGHT_2)

    execute {
        applyNativeSites(
            patchName = "Force Enchant Button (2.46.0)",
            libs = linkedMapOf(
                LIB_ARM64 to listOf(
                    // §4.4 option F — GGLKHCAIGDI.EJOADHBJICP: always "satisfiable".
                    NativeSite(
                        label = "enchant gate (arm64)",
                        verifyHex = "fe0f1ff82300805203f9ff971f000071e0d79f1afe0741f8c0035fd6",
                        replacementHex = "20008052c0035fd6",
                    ),
                    // §4.4 option F (gate 1) — GGLKHCAIGDI.DDAKFOBLNJL prologue: always
                    // affordable. Covers NeedToRefreshButtons, the request builder
                    // (NLPJLHOEAOE.JCBIELDFDFN, error 14), IEALNGPAPAF and EDGFKLMHKLH.
                    // 24 B required: the first 20 B alone occur 166 times (shared prologue).
                    NativeSite(
                        label = "enchant affordability gate (arm64)",
                        verifyHex = "ff0302d1fe6704a9f85f05a9f65706a9f44f07a9158600b0",
                        replacementHex = "20008052c0035fd6",
                    ),
                ),
                LIB_V7A to listOf(
                    // §4.4 option F — GGLKHCAIGDI.EJOADHBJICP: always "satisfiable".
                    NativeSite(
                        label = "enchant gate (v7a)",
                        verifyHex = "00482de908d04de20130a0e37af7ffeb0010a0e3000050e3011000c30100a0e1",
                        replacementHex = "0100a0e31eff2fe1",
                    ),
                    // §4.4 option F (gate 1) — GGLKHCAIGDI.DDAKFOBLNJL prologue: always
                    // affordable. ARM32/A32 (`push {r4-r11,lr}`, e92d4ff0).
                    NativeSite(
                        label = "enchant affordability gate (v7a)",
                        verifyHex = "f04f2de92cd04de260429fe50060a0e10150a0e104408fe00000d4e5000050e3",
                        replacementHex = "0100a0e31eff2fe1",
                    ),
                ),
            ),
        )
    }
}
