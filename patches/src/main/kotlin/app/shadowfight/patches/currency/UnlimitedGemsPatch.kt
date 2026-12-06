package app.shadowfight.patches.currency

import app.morphe.patcher.patch.rawResourcePatch
import app.shadowfight.patches.shared.Constants.COMPATIBILITY_SHADOW_FIGHT_2
import app.shadowfight.patches.shared.NativeSite
import app.shadowfight.patches.shared.applyNativeSites

private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_V7A = "lib/armeabi-v7a/libil2cpp.so"

/**
 * Shadow Fight 2 2.46.0 — **Unlimited Gems (Ruby)** (`libil2cpp.so`, both ABIs).
 *
 * Gems are the save's `Bonus` balance, stored in `ACHLOMELAJE.ObscuredLong OGOANIHOCBO`
 * (`+0x198` arm64 / `+0xE8` v7a). Two sites are patched per ABI, matching the byte-verified
 * windows in `analysis/shadow-fight-2/notes/native-targets-currency-energy-ads.md` §3:
 *
 * 1. **Display getter** `ACHLOMELAJE.HEHFNBKGJLP()` — arm64 RVA `0x3063850` (file
 *    `0x305F850`), v7a RVA `0x25DE8B0`. Replaced with `mov w0,#0xca00 ; movk
 *    w0,#0x3b9a,lsl#16 ; ret` (arm64) / `movw r0,#0xca00 ; movt r0,#0x3b9a ; mov r1,#0 ;
 *    bx lr` (v7a) → constant **1,000,000,000**.
 * 2. **Affordability** `ACHLOMELAJE.MIFEPGNGDON(long)` — arm64 RVA `0x305A3CC` (file
 *    `0x30563CC`), v7a RVA `0x25D33A8`. Prologue replaced with `mov w0,#1 ; ret` (arm64) /
 *    `mov r0,#1 ; bx lr` (v7a) → always "can afford".
 *
 * **Why it is safe:** the getter is replaced whole, so no `ObscuredLong` struct is read or
 * written and the ACTk `ObscuredCheatingDetector` never sees a fabricated value. The
 * affordability site only overrides a boolean predicate. The stored gem balance is untouched
 * and the save hash stays valid.
 *
 * **Fallback (not included here):** §3.3 broad string-keyed getter `FCPIAEEKGEL(string)`
 * (`0x305B17C` / `0x25D446C`). Only add it if a gem-priced shop item still shows "not enough"
 * after these two sites — it also lifts *Materials*, *RaidCurr* and *Connection*, and makes
 * the generic `KJEEHIIMALL` gate pass for every key, so it is deliberately left out by default.
 *
 * Each 32-byte window (64 B for the v7a affordability site, where 32 B is ambiguous with
 * `BGAGPDBFPID`) occurs exactly **once** in the shipped library.
 */
@Suppress("unused")
val shadowFight2UnlimitedGemsPatch = rawResourcePatch(
    name = "Unlimited Gems",
    description = "Shows 1,000,000,000 gems and makes every gem purchase pass its " +
        "affordability check (native libil2cpp.so, arm64-v8a + armeabi-v7a). The real " +
        "stored balance is not modified.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_SHADOW_FIGHT_2)

    execute {
        applyNativeSites(
            patchName = "Unlimited Gems (2.46.0)",
            libs = linkedMapOf(
                LIB_ARM64 to listOf(
                    // §3.1 — display getter HEHFNBKGJLP(): constant 1,000,000,000.
                    NativeSite(
                        label = "gems getter (arm64)",
                        verifyHex = "ffc300d1fe1300f908600691010140ade0030091e1031faae10300adc07dad97",
                        replacementHex = "004099524073a772c0035fd6010140ade0030091e1031faae10300adc07dad97",
                    ),
                    // §3.2 — affordability MIFEPGNGDON(long): always true.
                    NativeSite(
                        label = "gems afford (arm64)",
                        verifyHex = "fe0f1df8f65701a9f44f02a955a000f0b68600b0a8ea7939d6a246f9f30301aa",
                        replacementHex = "20008052c0035fd6f44f02a955a000f0b68600b0a8ea7939d6a246f9f30301aa",
                    ),
                ),
                LIB_V7A to listOf(
                    // §3.1 — display getter HEHFNBKGJLP(): constant 1,000,000,000 (r0:r1).
                    NativeSite(
                        label = "gems getter (v7a)",
                        verifyHex = "70402de918d04de2e8c090e5ece080e2fc4090e50060a0e3005190e5040190e5",
                        replacementHex = "000a0ce39a0b43e30010a0e31eff2fe1fc4090e50060a0e3005190e5040190e5",
                    ),
                    // §3.2 — affordability MIFEPGNGDON(long): always true (64 B window; 32 B is
                    // ambiguous with BGAGPDBFPID).
                    NativeSite(
                        label = "gems afford (v7a)",
                        verifyHex = "f0482de910d04de254709fe50050a0e10340a0e10260a0e107708fe00000d7e5" +
                            "000050e30400001a38009fe500009fe7ee779deb0100a0e30000c7e528009fe5",
                        replacementHex = "0100a0e31eff2fe154709fe50050a0e10340a0e10260a0e107708fe00000d7e5" +
                            "000050e30400001a38009fe500009fe7ee779deb0100a0e30000c7e528009fe5",
                    ),
                ),
            ),
        )
    }
}
