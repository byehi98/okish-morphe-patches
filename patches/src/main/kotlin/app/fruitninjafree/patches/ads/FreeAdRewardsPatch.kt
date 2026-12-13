package app.fruitninjafree.patches.ads

import app.fruitninjafree.patches.shared.AbiEdits
import app.fruitninjafree.patches.shared.Constants.COMPATIBILITY_FRUIT_NINJA_FREE
import app.fruitninjafree.patches.shared.applyNativeEdits
import app.morphe.patcher.patch.rawResourcePatch

/**
 * Fruit Ninja Free 3.98.6 (versionCode 90812500) — **Free Ad Rewards**.
 *
 * Every rewarded-ad offer pays out with **no ad fill at all**: tap a "watch ad"
 * card ("Sensei's Stash" / `RewardedAdTiersSystem` tier offers), and the reward
 * is granted immediately — no video, no SDK show request, no network wait.
 *
 * ============================================================================
 * WHY THIS EXISTS
 * ============================================================================
 * With DNS-level ad filtering (AdGuard) ironSource/LevelPlay returns **no fill**.
 * The Stash ad-price card then renders disabled with "NO ADS AVAILABLE"
 * (`/tmp/opencode/fn396/ad1.png`) and no reward is ever granted, because the
 * reward button is gated on ad availability both *before* the tap (card state)
 * and *inside* the rewarded coroutine (fill gate). Design, anchors, whole-file
 * uniqueness proofs and the rejected alternatives (b)–(d):
 * `analysis/fruit-ninja/notes/ad-rewards.md`.
 *
 * This is a **reward** patch, not another ad blocker: it does not suppress any
 * ad, it only removes the "an ad must be filled" precondition from the reward
 * flow. Rewarded offers that genuinely have fill keep working exactly as before.
 *
 * ============================================================================
 * NATIVE-ONLY — no DEX half
 * ============================================================================
 * The whole flow is C# compiled into `lib/<abi>/libil2cpp.so` (Unity IL2CPP;
 * `AdPlacement`, `AdManager`, `<…>d__78` state machines are not Java and are not
 * reachable from smali). There is nothing to hook in `classes*.dex` here, so this
 * patch is a single selectable `rawResourcePatch` with **two 4-byte, in-place
 * branch edits per ABI** — 4 byte sites total, both ABIs in one patch. Bytes,
 * offsets and per-site uniqueness come from `Anchors.kt`.
 *
 * ============================================================================
 * SEAM 1 — the card becomes "ready" (`AdPlacement.CheckIfAdIsReady`)
 * ============================================================================
 * `CheckIfAdIsReady()` decides which UnityEvent the card fires, and it runs from
 * `AdPlacement.Start` / `OnEnable` — i.e. before any tap:
 * ```
 * AdPlacement.CheckIfAdIsReady()
 *     m_adOfferConditions …                       (untouched, still enforced)
 *     WasAdRolled = true                          (untouched)
 *     if (!AdManager.IsRewardedAdAvailable())
 *         if (!Application.isEditor)  -> m_onPlacementNotReady.Invoke()   <-- "NO ADS AVAILABLE"
 *         else                        -> READY block
 * ```
 * With no fill the not-ready event fires on enable, so the tap never reaches
 * `DisplayPlacement()` at all. The edit forces only the availability gate:
 * ```
 * arm64 0x2087058: tbnz w0,#0,#0x2087080  ->  b #0x2087080
 * v7a   0x141B584: bne #0x141B5B4         ->  b #0x141B5B4
 * ```
 * The rest of the method (offer conditions, `WasAdRolled`, logging) is untouched —
 * only the answer to "is there fill?" is no longer able to send execution to the
 * not-ready block.
 *
 * The destination is the **game's own** ready block (`m_onPlacementReady.Invoke()`
 * + `m_existedRV = true`), which the *shipped* binary already enters whenever
 * `Application.isEditor` is true. The phone now behaves like the editor: no new
 * code path is invented, and the block only reads `this` (`x19`/`sb`), which is
 * live there, then returns through the normal epilogue.
 *
 * ============================================================================
 * SEAM 2 — no fill still grants, via the game's own reward block
 * ============================================================================
 * ```
 * AdPlacement.DisplayPlacement()
 *     … m_adType == 0 (RewardedVideo) …
 *     StartCoroutine(DisplayRewardedVideoPlacementCoroutine())      -> d__78
 *
 * AdPlacement.<DisplayRewardedVideoPlacementCoroutine>d__78::MoveNext
 *     if (IsTelevision || !isMobilePlatform) -> RewardPlacement(); return false
 *                                               <-- the game's OWN no-ad path
 *     if (!AdManager.IsRewardedAdAvailable()) -> readiness log, adDisplayFailed,
 *                                                m_onPlacementCancelled, done (no reward)
 *     else -> IsAdShowing = true, PauseGameBeforePlacement, RegisterAdEvents,
 *             AdManager.TryShowRewardedAd, m_onPlacementDisplayed
 * ```
 * That fill gate is the **only** ad-fill check on the reward path
 * (`DisplayPlacement()` itself does not check fill, and `AwardRewardPlacement()`
 * has no impression / `m_isAdRewarded` check). The edit retargets the "no fill"
 * branch into the block the game itself uses on TV / non-mobile / editor:
 * ```
 * arm64 0x208C6D8: tbz w21,#0,#0x208C7B8  ->  tbz w21,#0,#0x208C790
 * v7a   0x14220B8: beq #0x1422130         ->  beq #0x1422110
 * ```
 * Both destination blocks were verified: arm64 `0x208C790` = `mov x0,x19 ;
 * bl 0x208A140`, v7a `0x1422110` = `mov r0,r4 ; bl 0x141F274` — both are
 * `AdPlacement.RewardPlacement()` followed by the shared `MoveNext -> false`
 * epilogue. The condition and its register (`w21` / `r6`, the
 * `IsRewardedAdAvailable()` result) are unchanged, so a **filled** ad still takes
 * the untouched success path.
 *
 * The resulting chain is the game's real one:
 * `RewardPlacement() -> RewardPlacementCoroutine (d__101) -> AwardRewardPlacement()`
 * → `m_reward.AwardSilent(RewardSource = 6, null)` → `m_onPlacementRewarded` →
 * counter / `CLAIMED` state / `NextOfferInTier` progression. A real completed ad
 * ends in this exact function too — `OnRewardedVideoAdRewardedEvent` tail-branches
 * into `RewardPlacement()` without ever firing `adDisplayFailed` — so our path
 * produces the same success signal a real ad produces and correctly does **not**
 * fire the failure event.
 *
 * ============================================================================
 * WHY NO TRAMPOLINE / CODE CAVE IS NEEDED
 * ============================================================================
 * Both edits are 4-byte in-place replacements of an existing branch instruction:
 * * `tbz`→`tbz`, `beq`→`beq`: same 32-bit instruction, same condition register,
 *   new destination — only the immediate field changes;
 * * `tbnz`→`b`, `bne`→`b`: condition folded into an unconditional branch to the
 *   *same* destination the conditional already used.
 *
 * So no register is clobbered, no stack frame is pushed or popped, LR/SP are
 * untouched, and no new instruction needs space outside the function. A cave +
 * `b` trampoline (the usual IL2CPP answer when a method body is too small) would
 * add nothing: the destination already exists **inside the same function**, with
 * the same live registers, reachable in the shipped binary:
 * * seam 1 → the shipped `Application.isEditor` fall-through;
 * * seam 2 → the shipped `IsTelevision` / `!isMobilePlatform` jump target.
 * Both are ordinary blocks of the same `MoveNext` / `CheckIfAdIsReady`, ending in
 * the function's own epilogue (`mov w0,#0 ; ret` for seam 2), and `<>1__state`
 * is already `-1` (running) at that point, so nothing is left dangling in the
 * coroutine state machine. Nothing is ever started either: `IsAdShowing` is never
 * set, `RegisterAdEvents`/`UnregisterAdEvents` are never paired, and no SDK
 * listener is left attached.
 *
 * ============================================================================
 * REWARDED ONLY — the interstitial coroutine is NOT touched
 * ============================================================================
 * `d__78` is the RewardedVideo state machine and nothing else:
 * `DisplayPlacement()` dispatches `m_adType == 1` (interstitials) to
 * `DisplayInterstitialCoroutine` / `d__79`. The patched instruction lives inside
 * `d__78`, so no interstitial can ever be turned into a reward, and interstitials
 * keep their own (untouched) fill gate. Seam 1's breadth is discussed in RISK 2.
 *
 * ============================================================================
 * RISKS (from the note — device test decides; all non-crashing)
 * ============================================================================
 * 1. **Reward analytics report a reward without an impression.**
 *    `AwardRewardPlacement()` tail-calls `EmitNewRewardedVideoEvent` /
 *    `EmitRewardedVideoEvent`, so a rewarded event is sent for a video that never
 *    played. Unavoidable on this path (the shipped editor/TV path does the same)
 *    and client-side only.
 * 2. **Availability is widened to editor-equivalent breadth.** Seam 1 makes
 *    *every* `AdPlacement` that reaches that block report "ready" — the same
 *    breadth the shipped `Application.isEditor` branch has. Expect enabled
 *    buttons on placements that would otherwise stay not-ready; they either open a
 *    reward (seam 2) or fail gracefully in the untouched interstitial path.
 * 3. **The grant is client-side; the PlayFab sync is fire-and-forget.**
 *    `AwardRewardPlacement → AwardSilent → AwardInternal` mutates local player
 *    data first and then tail-branches to `PlayFabGrantPowerup`, a request-queue
 *    call whose error callback only logs. There is no SSV / ad-receipt endpoint
 *    and no impression check before the local grant, so even a rejected sync
 *    leaves the local reward and the `m_onPlacementRewarded` claim state applied.
 * 4. **`m_isAdShowing` is never set** — that is exactly what `d__101` waits for,
 *    but if some popup reads `AdPlacement.IsAdShowing` to close itself, verify the
 *    Stash popup still closes/advances as it does after a normal ad (it should:
 *    `RewardedAdTiersSystem.OnOfferPurchased` listens to `m_onPlacementRewarded`).
 * 5. **Do not also patch `IsRewardedAdAvailable()`** (note seam (d)): forcing it
 *    true pushes the no-fill case into the SDK show path
 *    (`TryShowRewardedAd` on an unfilled ad) and can leave `m_isAdShowing` stuck.
 *    Ship only the two seams above.
 *
 * ============================================================================
 * COEXISTENCE WITH "Free IAP"
 * ============================================================================
 * Independent of `../billing/FruitNinjaFreeIapPatch.kt` in both directions: no
 * `dependsOn`, no shared anchor, no shared symbol. The four write ranges here
 * (arm64 file 0x2083058 / 0x20886D8, v7a file 0x141B584 / 0x14220B8) are disjoint
 * from the IAP redirect's (arm64 0x1D04840, v7a 0xFA6544), and each differs
 * between the two seams, so enabling both patches — or either alone — is safe.
 * They edit different byte ranges of the same `libil2cpp.so`; the engine resolves
 * and writes each ABI's sites in place, so the second patch's scan simply sees
 * the first patch's edits outside its own windows.
 *
 * ============================================================================
 * ABI / HARD-FAIL SEMANTICS
 * ============================================================================
 * Both shipped ABIs are patched from their own measured sites, one `AbiEdits` per
 * ABI, both anchors in a single candidate set so **both** must resolve before
 * either is written (`applyNativeEdits` validates every anchor of the ABI first
 * and writes nothing unless all of them pass). A present ABI whose verify window
 * does not match (moved build / wrong lib) is a **hard PatchException** naming the
 * ABI, RVA, file offset, expected-vs-found window hex and whole-file hit count — a
 * 0-hit window means the offset is wrong and a >1-hit window means the window is
 * ambiguous, exactly like `ProcessFakeIapRedirect`. An ABI whose lib is simply
 * absent from the bundle is skipped with a log (nothing to patch for it), and the
 * patch errors only when **none** of the targeted ABIs is present. The 3.98.6
 * APKMirror `.apkm` ships both `split_config.arm64_v8a.apk` and
 * `split_config.armeabi_v7a.apk`, so both halves apply from one bundle.
 */
@Suppress("unused")
val fruitNinjaFreeAdRewardsPatch = rawResourcePatch(
    name = "Free Ad Rewards",
    description = "The \"watch a video\" reward offers give you the reward straight away. Tap " +
        "one and you get it immediately — no video plays and you no longer need an ad to be " +
        "available, so the Stash ad cards work even with ad blocking or offline.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_FRUIT_NINJA_FREE)

    execute {
        applyNativeEdits(
            patchName = PATCH_NAME,
            targets = listOf(
                // build 90812500 (3.98.6 — the only supported build): both seams,
                // one candidate set — arm64 has file = RVA - 0x4000.
                AbiEdits("arm64-v8a", listOf(ARM64_ANCHORS)),
                // build 90812500: A32/ARM state, file = RVA (delta 0).
                AbiEdits("armeabi-v7a", listOf(V7A_ANCHORS)),
            ),
        )
        println(
            "$PATCH_NAME: AdPlacement.CheckIfAdIsReady now reports the placement ready and " +
                "AdPlacement.<DisplayRewardedVideoPlacementCoroutine>d__78::MoveNext routes the " +
                "no-fill case into AdPlacement.RewardPlacement() on every shipped ABI " +
                "(static in-place branch edits, no code cave, no runtime hook).",
        )
    }
}

/** Prefix for every log/exception line this patch emits, and the patch's name. */
private const val PATCH_NAME = "Free Ad Rewards"
