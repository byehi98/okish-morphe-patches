package app.headsoccer.patches.billing

import app.headsoccer.patches.shared.AbiEdits
import app.headsoccer.patches.shared.Constants.COMPATIBILITY_HEAD_SOCCER
import app.headsoccer.patches.shared.NativeAnchor
import app.headsoccer.patches.shared.applyNativeEdits
import app.morphe.patcher.patch.rawResourcePatch

/**
 * Head Soccer 8.0.3 · **Free Store** — every shop row is granted instantly: points, characters and
 * presents, with no Google Play payment screen and nothing charged.
 *
 * Unity **6000.6.7f1 / IL2CPP** (`com.dnddream.headsoccer.android`, versionCode 412).
 *
 * ============================================================================
 * WHAT CHANGED IN 8.0 — the whole 7.x approach is gone
 * ============================================================================
 * 7.x was cocos2d-x: `headsoccer.onBuyPoint(int)` was a DEX method whose native tag (`0…7, 11, 12,
 * 31, 32, 33`) had to be remapped to a `MySku` ordinal before calling
 * `billingCompleteIAP` / `billingCompleteIAPNonConsumable`. That method and `MySku` **no longer
 * exist**. 8.0 has no billing Java at all — the entire shop is C# compiled into
 * `lib/<abi>/libil2cpp.so`, so this is a `rawResourcePatch` with in-place ARM edits.
 *
 * In 8.0 the native tag indirection is gone as well: `InApp` (namespace HeadSoccer, TypeDefIndex
 * 83) now works with the store index directly, so *no ordinal table is needed* — the old `31/32/33
 * → 8/9/10` remap died with the DEX path.
 *
 * ============================================================================
 * WHAT IS FORCED
 * ============================================================================
 * `InApp.BuyPack(int index)` (8.0.3: arm64 0x1D2CBD0 / armv7 0xC64DE8, `private static`) is the single
 * funnel every row reaches:
 *
 * ```
 * InApp.Buy()             → BuyPack(index from the selected shop row)
 * InApp.BuyCharacter(int) → InAppAlert confirmation → BuyPack(index = CharacterIndex(char))
 * InApp.BuyPresent(int)   → index = …                    → BuyPack(index)
 * ```
 *
 * Its shipped body runs `InApp.Init()`, then branches on the platform. Whichever way the platform
 * branch lands, execution reaches one shared dispatch point:
 *
 * ```
 * arm64 0x1D2CD38   /  armv7 0xC64F78
 *   bl InApp.get_Backend()          (arm64 0x1D2B204 / armv7 0xC62EDC)
 *   … null/interface checks …
 *   br/virtual call  Backend.Buy(index)    ← opens Play Billing
 * ```
 *
 * On Android (`Application.platform == 0xB`) the platform branch jumps straight there; that
 * virtual call is the *only* thing that needs to be skipped. `InApp.OnPurchased(int)`
 * (arm64 0x1D2D7C0 / armv7 0xC65BD0) is exactly what Play Billing calls back into when a real
 * purchase completes, so the patch replaces that dispatch with a tail branch to it:
 *
 * ```
 * mov w0, index                  // index is already in w19 (arm64) / r4 (armv7) here
 * ldp x20, x19, [sp, #0x10]      // restore exactly the frame BuyPack allocated
 * ldp x30, x21, [sp], #0x20
 * b InApp.OnPurchased(index)     // tail call — OnPurchased's own ret returns to BuyPack's caller
 * ```
 *
 * `OnPurchased` then runs the game's real completion sequence unmodified:
 *
 * ```
 * InApp.OnPurchased(index)
 *   ├─ CloseWait()         (8.0.2: 0x1D227DC) — dismisses the "waiting" popup (idempotent)
 *   └─ timePurchase(index) (8.0.2: 0x1D22F88) — optional delay, then the per-index delegate
 *        └─ Purchased(index) (8.0.2: 0x1D23284)
 *             ├─ 0…5      → point-pack grant + SaveData.Save()
 *             ├─ 6…7      → character unlock path (index table)
 *             ├─ 8…10     → present callback, backend index = index − 8
 *             └─ 11…12    → character unlock path (Head Boxing / North Korea)
 * ```
 *
 * That is why the branch target is `OnPurchased` and **not** `Purchased`: only `OnPurchased` runs
 * `CloseWait` and the game's own delay/delegate lookup (`timePurchase`), so the grant lands in
 * exactly the state a genuine purchase produces — and it persists across restarts, because that
 * state is the game's own save file.
 *
 * ============================================================================
 * WHAT THIS DELIBERATELY DOES NOT TOUCH
 * ============================================================================
 * * **Do not stub `InApp.Purchased` / `OnPurchased` / `CloseWait`** — they are the grant and the
 *   save path. Only the entry into Play Billing is bypassed.
 * * Do not replace `BuyPack`'s *prologue* either: `InApp.Init()` must keep running, and the
 *   `timePurchase` delegate table is populated there.
 * * No DEX, no manifest, no `global-metadata.dat`, no `libunity.so` / `libmain.so` /
 *   `libgame.so`. Only `libil2cpp.so` is edited.
 * * No receipt/signature bypass is needed on the grant path: `OnPurchased` takes only an `int`.
 *   The old 7.x `verifyPurchase → true` companion hook has no 8.0 counterpart.
 *
 * ============================================================================
 * MEASURED ANCHORS
 * ============================================================================
 * arm64: RVA 0x1D2CD38, file offset 0x1D28D38 (RVA − 0x4000), 32-byte window verified unique.
 * armv7: RVA 0xC64F78, file offset 0xC64F78 (delta 0), 32-byte window verified unique.
 * Replacement is 16 B on both ABIs, so it fits inside the verified window; the write is
 * resolve-then-write and refuses to run if the window is not found exactly once. See
 * `../shared/NativeByteEditor.kt` for the offset derivation and safety model.
 *
 * A patched copy of each shipped lib was re-disassembled: the tail branch decodes as
 * `b InApp.OnPurchased` on both ABIs and the frame restore matches `BuyPack`'s prologue byte for
 * byte (arm64 `stp x30,x21,[sp,#-0x20]! ; stp x20,x19,[sp,#0x10]`; armv7
 * `push {r4,r5,r6,r7,r11,lr} ; sub sp,sp,#16`).
 *
 * ============================================================================
 * DO NOT — packaging rules
 * ============================================================================
 * * **Never bump `versionCode` (412)** — the 8.0.3 split names and install state are tied to it.
 * * Never touch `assets/bin/Data/Managed/Metadata/global-metadata.dat` (16,669,222 B, magic
 *   `0xFAB11BAF`, version 108); every RVA here depends on it surviving byte-identical.
 * * The three 8.0 patches touch disjoint offsets of the same `libil2cpp.so`, so they compose.
 */
@Suppress("unused")
val headSoccerFreeStorePatch = rawResourcePatch(
    name = "Free Store",
    description = "Everything in the shop is free. Tap an item and you get it right away — " +
        "points, characters and presents — with no Google Play payment screen and nothing charged.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_HEAD_SOCCER)

    execute {
        applyNativeEdits(
            "Free Store",
            listOf(
                AbiEdits("arm64-v8a", ARM64_ANCHORS),
                AbiEdits("armeabi-v7a", ARMV7_ANCHORS),
            ),
        )
    }
}

// fileOffset = RVA − 0x4000. Replacement = `mov w0,w19 ; ldp x20,x19,[sp,#0x10] ;
// ldp x30,x21,[sp],#0x20 ; b InApp.OnPurchased` (16 B), i.e. BuyPack's own epilogue + tail call.
private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "InApp.BuyPack Android dispatch -> InApp.OnPurchased(index) (arm64)",
        rva = 0x1D2CD38,
        fileOffset = 0x1D28D38,
        verifyHex = "33f9ff97c00300b4ca9d01b0080040f9f40300aa4a9545f9094d4279410140f9",
        replacementHex = "e003132af44f41a9fe57c2a89f020014",
    ),
)

// fileOffset = RVA (armv7 single R E LOAD at offset 0, delta 0). Replacement = `mov r0,r4 ;
// add sp,sp,#16 ; pop {r4,r5,r6,r7,r11,lr} ; b InApp.OnPurchased` (16 B).
private val ARMV7_ANCHORS = listOf(
    NativeAnchor(
        label = "InApp.BuyPack Android dispatch -> InApp.OnPurchased(index) (armv7)",
        rva = 0xC64F78,
        fileOffset = 0xC64F78,
        verifyHex = "d7f7ffeb0050a0e1000050e30000001aabb2fbeb000095e5a0109fe501109fe7",
        replacementHex = "0400a0e110d08de2f048bde8110300ea",
    ),
)
