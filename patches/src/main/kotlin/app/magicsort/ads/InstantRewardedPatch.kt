package app.magicsort.ads

import app.magicsort.shared.AbiAnchorSet
import app.magicsort.shared.Constants.COMPATIBILITY_MAGIC_SORT
import app.magicsort.shared.NativeAnchor
import app.magicsort.shared.applyLibil2cppEdits
import app.morphe.patcher.patch.rawResourcePatch

/**
 * Magic Sort 0.0.3580 — **Instant Rewarded Ads** (static native patch, both ABIs).
 *
 * Rewarded ads are opt-in and are *not* gated by `HasNoAds`, which is why they keep
 * working after the Remove Ads patch. But under Remove Ads the ad SDK is never
 * initialised, so the rewarded provider stays `null` and the stock rewarded flow
 * either null-references or hangs waiting for a fill that can never arrive. This
 * patch makes the app's own success path run unconditionally, so every
 * "watch ad for X" surface pays out instantly with no video.
 *
 * Two anchors per ABI, both required — the patch aborts if either is absent.
 *
 * ── 1. `AdService.<ShowRewarded>d__45.MoveNext` — jump straight to the success tail ──
 *
 * arm64-v8a @ `0x19DE4D8` (success tail `0x19DE690`):
 * ```
 * 0x19DE4CC  ldr  w8,  [x19]            ; <>1__state
 * 0x19DE4D0  ldr  x20, [x19, #0x20]
 * 0x19DE4D4  ldr  x23, [x23, #0xfd8]    ; rewarded-provider slot
 * 0x19DE4D8  cbz  w8,  #0x19DE534       ; <- REPLACED (first-run / not-initialised path)
 * 0x19DE4DC  cbz  x20, #0x19DE6D8
 * 0x19DE4E0  ldr  x21, [x20, #0x18]     ; <- NREs when the ad SDK never initialised
 * 0x19DE4E4  cbz  x21, #0x19DE624
 * ```
 * Replacing the 4-byte `cbz w8` with `b 0x19DE690` (`6e 00 00 14`) jumps to the
 * existing success tail:
 * ```
 * 0x19DE690  mov  w20, #1               ; result = true
 * 0x19DE694  mov  w8,  #-2              ; <>1__state = finished
 * 0x19DE698  str  w8,  [x19], #8
 *            ... AsyncTaskMethodBuilder<bool>.SetResult(..., true)
 * ```
 *
 * armeabi-v7a @ `0x132CB38` (completion block `0x132CD9C`) — ARM/A32 mode:
 * ```
 * 0x132CB30  ldr  r1, [r4]              ; <>1__state
 * 0x132CB34  ldr  r7, [r4, #0x10]
 * 0x132CB38  cmp  r1, #0                ; <- REPLACED by `mov r8,#1`
 * 0x132CB3C  beq  #0x132CBA8            ; <- REPLACED by `b 0x132CD9C`
 * 0x132CB40  cmp  r7, #0
 *            ... provider deref ldr r5,[r7,#0xc] ...
 * 0x132CB54  beq  #0x132CBC0            ; provider null -> completes FALSE
 * ```
 * The 8-byte replacement `mov r8, #1 ; b 0x132CD9C`
 * (`01 80 A0 E3` / `96 00 00 EA`) enters the shared completion block with the
 * result register already `true`. That block stores `<>1__state = -2`, advances to
 * `<>t__builder` and calls `SetResult`, so `Task<bool>` completes `true` without
 * ever touching the provider chain (the `ldr r5,[r7,#0xc]` dereference is exactly
 * what NREs when the ad SDK was never initialised).
 *
 * Because the original conditional branch is replaced by an unconditional one, the
 * hook is inert only if the anchor bytes do not match (in which case the whole patch
 * fails, it does not silently ship).
 *
 * ── 2. `AdService.IsRewardedReady()` — always ready ────────────────────────
 *
 * arm64-v8a @ `0x19DC644`, armeabi-v7a @ `0x132A390`.
 * `LifeRewardedButton.Show()` → `ShowLoadingBarIfRewardedNotReady()` calls this and
 * shows an endless spinner when the rewarded provider is null — the normal state
 * under Remove Ads. Overwriting the prologue with `mov w0,#1 ; ret`
 * (`20 00 80 52 C0 03 5F D6`) / `mov r0,#1 ; bx lr` (`01 00 A0 E3 1E FF 2F E1`)
 * makes readiness report `true`, so the offer button stays usable and the loading
 * bar never appears. This is the swampattack2-proven pattern: the stub returns
 * before touching the stack, so the discarded frame setup never executes and there
 * is no `sp` imbalance or link-register leak.
 *
 * ── Why the reward becomes instant on *every* surface ─────────────────────
 * The callers all call `AdService.ShowRewarded` directly with no readiness gate:
 * `LifeRewardedButton.<ShowRewardedToEarnLife>d__8`, `Rewarded2xButton`,
 * `PlayOnManager.TryUseWithRewarded`, `WatchAndWinController` and the daily
 * `RewardedButton`. `ShowRewarded` unconditionally starts this state machine, so
 * hook 1 covers all of them. `Rewarded.IsReady` has zero xrefs (dead code).
 *
 * Rewards are granted 100 % locally: `LifeRewardedButton` simply does
 * `if (await ShowRewarded()) InventoryService.Earn(...)`, a pure local model write
 * with no server round-trip. Nothing validates that an ad was watched.
 *
 * Deliberately **compatible with Remove Ads**: forcing the grant site alone still
 * requires the real ad SDK to reach it, so it does nothing once ads are disabled.
 * Branching to the completion tail does not.
 */
@Suppress("unused")
val instantRewardedPatch = rawResourcePatch(
    name = "Instant Rewarded Ads",
    description = "Every watch-ad offer grants its reward instantly with no video.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_MAGIC_SORT)

    execute {
        applyLibil2cppEdits(
            patchName = "Instant Rewarded Ads",
            // Both anchors are mandatory per ABI: the branch alone would still leave
            // the offer button stuck behind an endless loading bar, and the readiness
            // stub alone would not grant anything (ShowRewarded would still NRE).
            anchorSets = listOf(
                AbiAnchorSet(
                    "arm64-v8a",
                    listOf(SHOW_REWARDED_SUCCESS_TAIL_ARM64, IS_REWARDED_READY_ARM64),
                ),
                AbiAnchorSet(
                    "armeabi-v7a",
                    listOf(SHOW_REWARDED_SUCCESS_TAIL_V7A, IS_REWARDED_READY_V7A),
                ),
            ),
        )
    }
}

/**
 * `AdService.<ShowRewarded>d__45.MoveNext` @ `0x19DE4D8` (arm64-v8a, 0.0.3580):
 * `cbz w8,#0x19DE534` → `b 0x19DE690` (the success tail that sets the
 * `Task<bool>` result to `true`; imm26 = (0x19DE690 − 0x19DE4D8)/4 = 0x6E).
 *
 * Verify window (24 B, one hit in 95,962,192 B):
 * `e8 02 00 34` = `cbz w8,#0x19DE534` (the instruction we replace),
 * `f4 0f 00 b4` = a `cbz x20` guard, `95 0e 40 f9` = `ldr x21,[x20,#0x18]`,
 * `15 0a 00 b4` = a `cbz x21` guard, then an `adrp`/`ldr` pair. The surrounding
 * words exist only to make the locator unique — only the first 4 bytes are written.
 *
 * `MoveNext` itself starts at `0x19DE43C`; the anchor sits after the lazy-init
 * block, at the `<>1__state` dispatch (`ldr w8,[x19]` / `ldr x20,[x19,#0x20]`).
 * The success tail at `0x19DE690` is `mov w20,#1` → `mov w8,#-2` →
 * `str w8,[x19],#8` → `AsyncTaskMethodBuilder<bool>.SetResult(..., true)`.
 */
private val SHOW_REWARDED_SUCCESS_TAIL_ARM64 = NativeAnchor(
    label = "AdService.ShowRewarded -> branch to success tail (task completes true, no provider deref)",
    rva = 0x19DE4D8,
    fileOffset = 0x19DE4D8,
    verifyHex = "e8020034f40f00b4950e40f9150a00b46aea01d0a80240f9",
    replacementHex = "6e000014",
)

/**
 * `AdService.<ShowRewarded>d__45.MoveNext` @ `0x132CB38` (armeabi-v7a, 0.0.3580):
 * `cmp r1,#0 ; beq 0x132CBA8` → `mov r8,#1 ; b 0x132CD9C`
 * (`00 00 51 E3` / `19 00 00 0A` → `01 80 A0 E3` / `96 00 00 EA`;
 * A32 `b` imm24 = (0x132CD9C − 0x132CB3C − 8)/4 = 0x96).
 *
 * The 32-bit build has no single branch to the success tail (the tail is a shared
 * completion block that reads the result from `r8`), so the state compare itself is
 * replaced. `r4` (the state-machine `this`) is already live at this point
 * (`mov r4,r0` in the prologue) and the completion block sets `<>1__state = -2`,
 * advances `r4` to `<>t.__builder` and calls `SetResult(builder, r8)` with `r8 = 1`.
 *
 * Verify window (24 B, one hit in 86,466,448 B): the state compare/branch, the
 * `r7` null guard, its throw call, and the provider load `ldr r5,[r7,#0xc]`.
 */
private val SHOW_REWARDED_SUCCESS_TAIL_V7A = NativeAnchor(
    label = "AdService.ShowRewarded -> completion block with result true (no provider deref)",
    rva = 0x132CB38,
    fileOffset = 0x132CB38,
    verifyHex = "000051e31900000a000057e30000001a0e54dbeb0c5097e5",
    replacementHex = "0180a0e3960000ea",
)

/**
 * `AdService.IsRewardedReady()` @ `0x19DC644` → `true` (arm64-v8a, 0.0.3580).
 *
 * Verify window (24 B, one hit in 95,962,192 B):
 * `f4 0f 1e f8` = `str x20,[sp,#-0x20]!`, `f3 7b 01 a9` = `stp x19,x30,[sp,#0x10]`,
 * `74 0d 02 d0` + `88 da 7b 39` = the `adrp`/`ldrb` config read,
 * `f3 03 00 aa` = `mov x19,x0`, `c8 00 00 37` = `tbnz w8,...`.
 */
private val IS_REWARDED_READY_ARM64 = NativeAnchor(
    label = "AdService.IsRewardedReady -> true (no endless loading bar on watch-ad offers)",
    rva = 0x19DC644,
    fileOffset = 0x19DC644,
    verifyHex = "f40f1ef8f37b01a9740d02d088da7b39f30300aac8000037",
    replacementHex = "20008052c0035fd6",
)

/**
 * `AdService.IsRewardedReady()` @ `0x132A390` → `true` (armeabi-v7a, 0.0.3580).
 *
 * Verify window (48 B, one hit in 86,466,448 B — the 24 B prologue prefix is *not*
 * unique in the 32-bit lib: it occurs 164 times, because `push {r4,r5,r11,lr}` +
 * `ldr rN,[pc,#…]` + `add rN,pc` is the standard IL2CPP metadata-init guard. The
 * window therefore extends over the null-path `bl` and the `ldrb`/`cmp`/`bne`
 * triple):
 * `30 48 2d e9` = `push {r4,r5,fp,lr}`, `a4 50 9f e5` = `ldr r5,[pc,#0xa4]`,
 * `00 40 a0 e1` = `mov r4,r0`, `05 50 8f e0` = `add r5,pc,r5`,
 * `00 00 d5 e5` = `ldrb r0,[r5]`, `00 00 50 e3` = `cmp r0,#0`,
 * `04 00 00 1a` = `bne`, then the lazy-init `ldr`/`ldr`/`bl`/`mov`/`strb` body.
 */
private val IS_REWARDED_READY_V7A = NativeAnchor(
    label = "AdService.IsRewardedReady -> true (no endless loading bar on watch-ad offers)",
    rva = 0x132A390,
    fileOffset = 0x132A390,
    verifyHex = "30482de9a4509fe50040a0e105508fe00000d5e5000050e30400001a90009fe500009fe7ac5ddbeb0100a0e30000c5e5",
    replacementHex = "0100a0e31eff2fe1",
)
