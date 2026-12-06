package app.shadowfight.patches.energy

import app.morphe.patcher.patch.rawResourcePatch
import app.shadowfight.patches.shared.Constants.COMPATIBILITY_SHADOW_FIGHT_2
import app.shadowfight.patches.shared.NativeSite
import app.shadowfight.patches.shared.applyNativeSites

private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_V7A = "lib/armeabi-v7a/libil2cpp.so"

/**
 * Shadow Fight 2 2.46.0 — **Unlimited Energy** (`libil2cpp.so`, both ABIs).
 *
 * Energy is `ACHLOMELAJE.ObscuredInt @ +0x210` (arm64) / `+0x160` (v7a), with max energy as a
 * plain `int @ +0x220` / `+0x170`. The spend path is `AIIJFJLLIDB(int delta)`, which computes
 * `min(current + delta, max)` and then hands the result to the real setter
 * `KBKGBCEGIJF(int value)` (`0x305BC54` arm64 / `0x25D5154` v7a). This patch targets the
 * setter's clamp, matching the byte-verified windows in
 * `analysis/shadow-fight-2/notes/native-targets-currency-energy-ads.md` §4.
 *
 * - arm64 window `0x305BC88` (file `0x3057C88`), 32 B: at window `+0x10` (`0x305BC98`) the
 *   `csel w20, w20, w8, gt` is replaced by `mov w20, w8`, so the value stored is always `max`.
 * - v7a window `0x25D518C` (file `0x25D518C`), 32 B: at window `+0x10` (`0x25D519C`) the
 *   `movgt r6, r5` is replaced by `mov r0, r0` (a NOP), leaving `r6 = max` intact.
 *
 * **Why it is safe:** the patch only changes the *value* handed to the game's real setter.
 * `KBKGBCEGIJF` still runs, so it writes a properly encrypted `ObscuredInt` with
 * `fakeActive = 0`, fires the energy event (`0x30de610`) and triggers the refill path when the
 * stored value equals max. No fake `Obscured` struct is constructed, so the ACTk
 * `ObscuredCheatingDetector` is not tripped by a fabricated value. Every spend therefore keeps
 * reading as full; the "out of energy" branch is unaffected because the stored value is `max`.
 *
 * Each 32-byte window occurs exactly **once** in the shipped library.
 */
@Suppress("unused")
val shadowFight2UnlimitedEnergyPatch = rawResourcePatch(
    name = "Unlimited Energy",
    description = "Keeps energy full: the native clamp in libil2cpp.so always stores the " +
        "maximum value through the game's real setter, so spending never drains energy " +
        "(arm64-v8a + armeabi-v7a).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_SHADOW_FIGHT_2)

    execute {
        applyNativeSites(
            patchName = "Unlimited Energy (2.46.0, arm64-v8a)",
            libPath = LIB_ARM64,
            sites = listOf(
                // §4.1 — KBKGBCEGIJF: csel w20,w20,w8,gt -> mov w20,w8 (store max).
                NativeSite(
                    label = "energy clamp (arm64)",
                    verifyHex = "600a41f9610e41f9e2031faa1f01146b94c2881a577fad979f02006b80030054",
                    replacementHex = "600a41f9610e41f9e2031faa1f01146bf403082a577fad979f02006b80030054",
                ),
            ),
        )

        applyNativeSites(
            patchName = "Unlimited Energy (2.46.0, armeabi-v7a)",
            libPath = LIB_V7A,
            sites = listOf(
                // §4.2 — KBKGBCEGIJF: movgt r6,r5 -> mov r0,r0 (NOP; keeps r6 = max).
                NativeSite(
                    label = "energy clamp (v7a)",
                    verifyHex = "166e84e20070a0e34f0096e8050056e10560a0c100708de570e3a0eb000056e1",
                    replacementHex = "166e84e20070a0e34f0096e8050056e10000a0e100708de570e3a0eb000056e1",
                ),
            ),
        )
    }
}
