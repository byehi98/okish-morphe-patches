package app.headsoccer.patches.collab

import app.headsoccer.patches.shared.AbiEdits
import app.headsoccer.patches.shared.Constants.COMPATIBILITY_HEAD_SOCCER
import app.headsoccer.patches.shared.NativeAnchor
import app.headsoccer.patches.shared.applyNativeEdits
import app.morphe.patcher.patch.rawResourcePatch

/**
 * Head Soccer 8.0.2 · **Unlock Collab Characters** — the characters that normally require another
 * D&D Dream game to be installed are unlocked from the start, with no Play Store round-trip and
 * nothing installed.
 *
 * Unity **6000.6.7f1 / IL2CPP** (`com.dnddream.headsoccer.android`, versionCode 410).
 *
 * ============================================================================
 * WHAT CHANGED IN 8.0 — and why the old `return true` patch is now WRONG
 * ============================================================================
 * 7.x was cocos2d-x: three `private static (I)Z` probes in the Java `headsoccer` class were called
 * from `libgame.so`, and a bare `return true` was the whole patch because the *native* caller ran
 * `SelectLayer::UnlockCharacter(idx)` + `SavePlayerUnlock()` afterwards.
 *
 * 8.0 moved the same three probes into the C# static class `OtherApps` (TypeDefIndex 115 — the
 * class name, the method names and even the character indices survived the rewrite), and the
 * natives now call them from C#. Crucially the probe is **no longer a pure read**; it is the
 * unlock itself. `CheckHeadBasketball()` compiles to:
 *
 * ```
 * bool ok = LaunchIntent("com.dnddream.HeadBasketball", key);   // 0x2395714
 * SetUnlock(66, ok);                                            // 0x23960AC: save.unlock[66] = ok
 * return ok;
 * ```
 * and `CheckHeadBoxing()` / `CheckBoomTank()` are the same shape with `73` / `83`, plus the
 * legacy `|| SdkVersion() < 16` fallback that 7.x's fingerprint also documented.
 *
 * So an in-place `mov w0,#1; ret` would make the UI believe the partner game is installed while
 * leaving `SaveFile.unlock[66]` **false** — the banners would disappear and the character would
 * stay locked. The patch has to reproduce the probe's *side effect*, not just its return value.
 *
 * ============================================================================
 * WHAT IS FORCED
 * ============================================================================
 * Each of the three probes is replaced by the game's own grant routine and a `true` return:
 *
 * ```
 * OtherApps.UnlockCharacter(idx)   // 0x23B3534 (arm64) / 0x14B482C (armv7)
 *   ├─ bounds/profile guards (no-op if already unlocked)
 *   ├─ SaveFile.unlock[idx] = true
 *   └─ OtherApps.Save()            // 0x2396790 — persists the profile
 * return true;
 * ```
 *
 * `UnlockCharacter` is `private static`, but this is a native in-place edit so visibility is
 * irrelevant. It is exactly the 8.0 counterpart of 7.x's `SelectLayer::UnlockCharacter(idx)` +
 * `MenuLayer::SavePlayerUnlock()`, and because it early-returns when the slot is already set, the
 * per-frame callers (`GameRoot.ShowAwaken/ShowFight/ShowSelect/ShowTournament/ShowSurvival/
 * ShowLeague/ShowHeadCup/ShowDeath`, `TitleScreen.LoadImage`, `TitleScreen.BasketballAndCob`)
 * cost nothing after the first grant.
 *
 * Indices **66 (Head Basketball), 73 (Head Boxing), 83 (Boom Tank Showdown)** were read from the
 * immediate operands of the shipped `SetUnlock` calls — they are the same three indices 7.1.12
 * used (`0x42`→66, `0x49`→73, `0x53`→83).
 *
 * ============================================================================
 * WHAT THIS DELIBERATELY DOES NOT TOUCH
 * ============================================================================
 * * **`OtherApps.CheckCob()` (0x23B3194) is not patched.** It is a pure probe
 *   (`LaunchIntent("com.dnddream.castleofburn2") || LaunchIntent(older package)`) with **no**
 *   `SetUnlock` call, so it unlocks nothing; it only feeds the Castle-of-Burn live-event flag.
 *   Forcing it true would perturb event gating for zero content — same conclusion as 7.x.
 * * `OtherApps.SetUnlock` / `Save` themselves are not stubbed: they are the grant and the
 *   persistence.
 * * `libgame.so`, the DEX and `global-metadata.dat` are untouched — this is three small code
 *   edits in `libil2cpp.so` only.
 *
 * ============================================================================
 * MEASURED ANCHORS
 * ============================================================================
 * arm64 windows are 32 B; armv7 needs **40 B** for Boxing/Boom Tank because their first 36 bytes
 * collide with each other (3 hits). Every window below was measured to occur exactly once in its
 * whole `.so`; see `../shared/NativeByteEditor.kt` for the offset derivation and safety model.
 *
 * Verified by re-disassembling a patched copy of the shipped libs: each `bl` lands on
 * `OtherApps.UnlockCharacter`, and the two-instruction `mov w0,#1; ret` tail returns `true`.
 */
@Suppress("unused")
val headSoccerUnlockCollabCharactersPatch = rawResourcePatch(
    name = "Unlock Collab Characters",
    description = "Characters that normally want Head Boxing, Boom Tank Showdown or Head " +
        "Basketball installed are unlocked from the start — no other game, no Play Store.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_HEAD_SOCCER)

    execute {
        applyNativeEdits(
            "Unlock Collab Characters",
            listOf(
                AbiEdits("arm64-v8a", ARM64_ANCHORS),
                AbiEdits("armeabi-v7a", ARMV7_ANCHORS),
            ),
        )
    }
}

// fileOffset = RVA − 0x4000 (arm64 executable LOAD: off 0x19afba0 / vaddr 0x19b3ba0).
// Replacement = `str x30,[sp,#-16]! ; mov w0,#idx ; bl UnlockCharacter ; mov w0,#1 ;
//                ldr x30,[sp],#16 ; ret`
private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "OtherApps.CheckHeadBasketball -> UnlockCharacter(66); return true (arm64)",
        rva = 0x23B2F18,
        fileOffset = 0x23AEF18,
        verifyHex = "fe0f1ef8f44f01a934870190d3680190885a4539737245f9e8010037c0680190",
        replacementHex = "fe0f1ff8400880528501009420008052fe0741f8c0035fd6",
    ),
    NativeAnchor(
        label = "OtherApps.CheckHeadBoxing -> UnlockCharacter(73); return true (arm64)",
        rva = 0x23B3044,
        fileOffset = 0x23AF044,
        verifyHex = "fe0f1ef8f44f01a9148701f0b36801f0885e4539737245f9e8010037a06801f0",
        replacementHex = "fe0f1ff8200980523a01009420008052fe0741f8c0035fd6",
    ),
    NativeAnchor(
        label = "OtherApps.CheckBoomTank -> UnlockCharacter(83); return true (arm64)",
        rva = 0x23B30EC,
        fileOffset = 0x23AF0EC,
        verifyHex = "fe0f1ef8f44f01a9148701f0b36801f088624539737245f9e8010037a06801f0",
        replacementHex = "fe0f1ff8600a80521001009420008052fe0741f8c0035fd6",
    ),
)

// fileOffset = RVA (armv7 has a single R E LOAD at offset 0 / vaddr 0, delta 0).
// Replacement = `push {r4,lr} ; mov r0,#idx ; bl UnlockCharacter ; mov r0,#1 ; pop {r4,pc}`
// (8-byte push keeps AAPCS stack alignment across the nested call).
private val ARMV7_ANCHORS = listOf(
    NativeAnchor(
        label = "OtherApps.CheckHeadBasketball -> UnlockCharacter(66); return true (armv7)",
        rva = 0x14B4110,
        fileOffset = 0x14B4110,
        // 40 B: the 24 B prologue alone is unique, but the extra bytes pin the exact function.
        verifyHex = "10402de988409fe504408fe00000d4e5000050e30d00001a78009fe500009fe7f366daeb70009fe5",
        replacementHex = "10402de94200a0e3c30100eb0100a0e31080bde8",
    ),
    NativeAnchor(
        label = "OtherApps.CheckHeadBoxing -> UnlockCharacter(73); return true (armv7)",
        rva = 0x14B4264,
        fileOffset = 0x14B4264,
        // 40 B: 32 B is 3-way ambiguous (identical prologue + pc-relative slot as CheckBoomTank).
        verifyHex = "10402de9a0409fe504408fe00000d4e5000050e30d00001a90009fe500009fe79e66daeb88009fe5",
        replacementHex = "10402de94900a0e36e0100eb0100a0e31080bde8",
    ),
    NativeAnchor(
        label = "OtherApps.CheckBoomTank -> UnlockCharacter(83); return true (armv7)",
        rva = 0x14B432C,
        fileOffset = 0x14B432C,
        // 40 B: 32 B is 3-way ambiguous; 36 B is the first unique size, 40 B adds margin.
        verifyHex = "10402de9a0409fe504408fe00000d4e5000050e30d00001a90009fe500009fe76c66daeb88009fe5",
        replacementHex = "10402de95300a0e33c0100eb0100a0e31080bde8",
    ),
)
