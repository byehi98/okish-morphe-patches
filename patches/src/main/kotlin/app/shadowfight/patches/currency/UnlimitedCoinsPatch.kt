package app.shadowfight.patches.currency

import app.morphe.patcher.patch.rawResourcePatch
import app.shadowfight.patches.shared.Constants.COMPATIBILITY_SHADOW_FIGHT_2
import app.shadowfight.patches.shared.NativeSite
import app.shadowfight.patches.shared.applyNativeSites

private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_V7A = "lib/armeabi-v7a/libil2cpp.so"

/**
 * Shadow Fight 2 2.46.0 — **Unlimited Coins (Gold)** (`libil2cpp.so`, both ABIs).
 *
 * Gold lives in `ACHLOMELAJE.ObscuredLong HNBDIMMCOHD` (`+0x178` arm64 / `+0xC8` v7a). Two
 * sites are patched per ABI, matching the byte-verified windows in
 * `analysis/shadow-fight-2/notes/native-targets-currency-energy-ads.md` §2:
 *
 * 1. **Display getter** `ACHLOMELAJE.IMLCNMCBEEN()` — arm64 RVA `0x305A3A0` (file
 *    `0x30563A0`), v7a RVA `0x25D3364`. The body is replaced with
 *    `mov w0,#0xca00 ; movk w0,#0x3b9a,lsl#16 ; ret` (arm64) / `movw r0,#0xca00 ;
 *    movt r0,#0x3b9a ; mov r1,#0 ; bx lr` (v7a), i.e. a constant **1,000,000,000**.
 * 2. **Affordability** `ACHLOMELAJE.BGAGPDBFPID(long)` — arm64 RVA `0x305F8D0`, v7a RVA
 *    `0x25D9A90`. The prologue is replaced with `mov w0,#1 ; ret` (arm64) / `mov r0,#1 ;
 *    bx lr` (v7a) so every gold-priced purchase reports "can afford".
 *
 * **Why it is safe:** site 1 replaces the whole *getter*, so no `ObscuredLong` struct is ever
 * read or written — no fake value is ever observed by the ACTk `ObscuredCheatingDetector`
 * (see §1.1/§1.3 of the notes). Site 2 only overrides a pure boolean predicate. The real
 * stored balance is untouched; this is a per-session display/affordability override, so the
 * save hash stays valid.
 *
 * Each 32-byte window (64 B for the v7a affordability site, where 32 B collides with
 * `MIFEPGNGDON`) occurs exactly **once** in the shipped library, so any other build refuses
 * to patch instead of being corrupted.
 */
@Suppress("unused")
val shadowFight2UnlimitedCoinsPatch = rawResourcePatch(
    name = "Unlimited Coins",
    description = "Shows 1,000,000,000 gold and makes every gold purchase pass its " +
        "affordability check (native libil2cpp.so, arm64-v8a + armeabi-v7a). The real " +
        "stored balance is not modified.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_SHADOW_FIGHT_2)

    execute {
        applyNativeSites(
            patchName = "Unlimited Coins (2.46.0)",
            libs = linkedMapOf(
                LIB_ARM64 to listOf(
                    // §2.1 — display getter IMLCNMCBEEN(): constant 1,000,000,000.
                    NativeSite(
                        label = "coins getter (arm64)",
                        verifyHex = "ffc300d1fe1300f908e00591010140ade0030091e1031faae10300adeca2ad97",
                        replacementHex = "004099524073a772c0035fd6010140ade0030091e1031faae10300adeca2ad97",
                    ),
                    // §2.2 — affordability BGAGPDBFPID(long): always true.
                    NativeSite(
                        label = "coins afford (arm64)",
                        verifyHex = "fe0f1df8f65701a9f44f02a935a000d0968600f0a8d67a39d61646f9f30301aa",
                        replacementHex = "20008052c0035fd6f44f02a935a000d0968600f0a8d67a39d61646f9f30301aa",
                    ),
                ),
                LIB_V7A to listOf(
                    // §2.1 — display getter IMLCNMCBEEN(): constant 1,000,000,000 (r0:r1).
                    NativeSite(
                        label = "coins getter (v7a)",
                        verifyHex = "70402de918d04de2c8c090e5cce080e2dc4090e50060a0e3e05090e5e40090e5",
                        replacementHex = "000a0ce39a0b43e30010a0e31eff2fe1dc4090e50060a0e3e05090e5e40090e5",
                    ),
                    // §2.2 — affordability BGAGPDBFPID(long): always true (64 B window; 32 B is
                    // ambiguous with MIFEPGNGDON, which shares the prologue).
                    NativeSite(
                        label = "coins afford (v7a)",
                        verifyHex = "f0482de910d04de254709fe50050a0e10340a0e10260a0e107708fe00000d7e5" +
                            "000050e30400001a38009fe500009fe7345e9deb0100a0e30000c7e528009fe5",
                        replacementHex = "0100a0e31eff2fe154709fe50050a0e10340a0e10260a0e107708fe00000d7e5" +
                            "000050e30400001a38009fe500009fe7345e9deb0100a0e30000c7e528009fe5",
                    ),
                ),
            ),
        )
    }
}
