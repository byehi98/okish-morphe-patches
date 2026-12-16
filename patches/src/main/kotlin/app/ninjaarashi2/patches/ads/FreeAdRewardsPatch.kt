package app.ninjaarashi2.patches.ads

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi2.patches.shared.AbiEdits
import app.ninjaarashi2.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_2
import app.ninjaarashi2.patches.shared.NativeAnchor
import app.ninjaarashi2.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 2 2.0 · **Free Ad Rewards** — every "watch an ad" button pays out
 * immediately, without an ad and without a network connection.
 *
 * Unity 6 / IL2CPP (`global-metadata.dat` v39): both reward flows are `Assembly-CSharp`
 * compiled into `libil2cpp.so`. 2.0 kept the same class/method names as 1.9.6 but rewrote
 * the bodies — `AdCreator.ShowFullAD` lost its `int lv` parameter and now simply builds a
 * `UnityAction<bool>` for `CompleteMethod` and tail-branches into
 * `AdCreator.ShowRewarded(action)`. Every native offset moved, so all anchors below were
 * re-derived from the 2.0 dump (`il2cpp-dump{,-arm32}/script.json`), not carried over.
 *
 * ============================================================================
 * FLOW 1 — main-menu gift (100 diamonds)
 * ============================================================================
 * ```
 * MainCanvas.Update
 *   if (adhas < 1) return                                   <-- EDIT C
 *   ...
 *   if (!Gley.MobileAds.API.IsRewardedVideoAvailable()) return <-- EDIT D
 *   activeGift = true ; giftButton.SetActive(true)
 * gift click -> MainCanvas.ShowFullAd
 *   activeGift = false ; hide button ; adhas--
 *   AdCreator.ShowFullAD()
 *     mov w1, #1 ; b AdCreator.CompleteMethod                <-- EDIT F (whole body replaced)
 * AdCreator.CompleteMethod(bool completed)
 *   if (!completed) skip the grant                          <-- EDIT A: never skip
 *   MainCanvas.AddDmByWatchAd(100)
 *   GiftAdReady = false
 * ```
 * 2.0's `ShowFullAD` had no logic of its own left: it built a `UnityAction<bool>` for
 * `CompleteMethod` and tail-branched into `ShowRewarded`, which prefers the SDK whenever a
 * rewarded video happens to be loaded — so on a build with network access the "free" gift
 * still played a real 30 s ad. EDIT F replaces the entire body with
 * `mov w1, #1 ; b CompleteMethod`, so the grant runs directly and the ad SDK is never
 * consulted. `ShowFullAD` has exactly one caller (the `b` from `MainCanvas.ShowFullAd` at
 * `0x17532B4`/arm64), and that makes `ShowRewarded` unreachable — its only other caller is
 * `liveAds`, which EDIT E bypasses.
 *
 * With EDIT A in place the grant is unconditional even if some other path ever reaches
 * `CompleteMethod` with `completed == false`. `AdCreator.CheckAd` (EDIT B) reports
 * `GiftAdReady = true` so the gift button is drawn as available, and the two
 * `MainCanvas.Update` gates are dropped so the button is reachable even with `adhas == 0` /
 * no rewarded video loaded.
 *
 * ============================================================================
 * FLOW 2 — in-level revive
 * ============================================================================
 * ```
 * MainEventsLog.liveAds
 *   if (!IsRewardedVideoAvailable()) { failSound.Play(); return }
 *   API.ShowRewardedVideo(new UnityAction<bool>(XemAdHoiSinh))
 * ```
 * EDIT E rewrites the body entry to `mov w1, #1 ; b MainEventsLog.XemAdHoiSinh` — the same
 * completion callback the SDK would have invoked — so the revive canvas revives you with no
 * ad (it bumps the two revive currencies at `this+0x3E0`, clears the flag at `this+0x298`
 * and re-arms the 20 s timer).
 *
 * ============================================================================
 * WHAT IS DELIBERATELY NOT PATCHED
 * ============================================================================
 * `Gley.MobileAds.API.IsRewardedVideoAvailable` and `MobileAdsManager.*` availability
 * probes are left untouched: forcing them to `true` would make the paths call
 * `ShowRewardedVideo` and then wait for a callback that never arrives, stalling the revive;
 * forcing them to `false` would hide the button in paths this patch does not own. Both
 * flows are short-circuited at their own entry point instead.
 *
 * ============================================================================
 * ENCODING NOTE (a regression that shipped once — do not repeat)
 * ============================================================================
 * AArch64 `B`/`BL` are PC-relative to the branch instruction's own address; A32 is PC+8.
 * EDIT E's arm64 `b` was first encoded with the A32 convention, so it landed 4 bytes into
 * `XemAdHoiSinh` (past its `stp x30,x19,[sp,#-0x10]!`) — the revive path then ran with
 * `x19` never initialised and corrupted the stack. The word is now `2C000014`
 * ((0x174F594 - 0x174F4E4) / 4), confirmed by disassembling the patched library.
 *
 * ============================================================================
 * CAVEAT
 * ============================================================================
 * The gift button stays available regardless of `adhas`, and the grant is instant, so the
 * 100-diamond claim is **repeatable without limit**. That is the intended "free ad reward"
 * behaviour, but it is unbounded.
 *
 * ============================================================================
 * OFFSETS
 * ============================================================================
 * `arm64-v8a`: `fileOffset = rva - 0x4000` (2.0 `.text` vaddr `0x1377730` / off `0x1373730`).
 * `armeabi-v7a`: `fileOffset = rva`; the lib is **A32, not Thumb** (exec segment is
 * `off 0 / vaddr 0`). Every verify window occurs exactly once in its library; the helper
 * re-counts at patch time and writes nothing unless every anchor of an ABI validates.
 */
private const val PATCH_NAME = "Ninja Arashi 2 free ad rewards"

// ── arm64-v8a ───────────────────────────────────────────────────────────────
private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "AdCreator.ShowFullAD -> CompleteMethod(true), ad SDK never called",
        rva = 0x16B8E58,
        fileOffset = 0x16B4E58,
        verifyHex = "FE0F1DF8F65701A9F44F02A935F600B076E500B074E500B0A8427439",
        // mov w1, #1 ; b 0x16B8F44 (AdCreator.CompleteMethod) — tail call, so the original
        // 0x30-byte frame is never pushed and `sp` stays balanced. AArch64 PC = 0x16B8E5C,
        // (0x16B8F44 - 0x16B8E5C) / 4 = 0x3A.
        replacementHex = "210080523A000014",
    ),
    NativeAnchor(
        label = "AdCreator.CompleteMethod -> grant regardless of `completed`",
        rva = 0x16B8F4C,
        fileOffset = 0x16B4F4C,
        verifyHex = "E1000036E0031FAA94610294",
        // nop  (was: tbz w1, #0, <skip the grant>) — the mov x0, xzr / bl below still run
        replacementHex = "1F2003D5",
    ),
    NativeAnchor(
        label = "AdCreator.CheckAd -> GiftAdReady is always true",
        rva = 0x16B8F34,
        fileOffset = 0x16B4F34,
        verifyHex = "0800001268820039FE4FC1A8",
        // mov w8, #1  (was: and w8, w0, #1 — the strb below still stores it)
        replacementHex = "28008052",
    ),
    NativeAnchor(
        label = "MainCanvas.Update -> drop the adhas >= 1 gate",
        rva = 0x17530E8,
        fileOffset = 0x174F0E8,
        verifyHex = "EB020054E0031FAA1B9F5D94",
        // nop  (was: b.lt <skip the gift button>)
        replacementHex = "1F2003D5",
    ),
    NativeAnchor(
        label = "MainCanvas.Update -> drop the IsRewardedVideoAvailable gate",
        rva = 0x1753110,
        fileOffset = 0x174F110,
        verifyHex = "A0010036602240F92800805268820139",
        // nop  (was: tbz w0, #0, <skip the gift button>)
        replacementHex = "1F2003D5",
    ),
    NativeAnchor(
        label = "MainEventsLog.liveAds -> XemAdHoiSinh(true)",
        rva = 0x174F4E0,
        fileOffset = 0x174B4E0,
        verifyHex = "FE0F1EF8F44F01A974F100F0F30300AA88A64439",
        // mov w1, #1 ; b 0x174F594 (MainEventsLog.XemAdHoiSinh) — tail call, frame never pushed.
        // The two prologue instructions are overwritten, so `sp` is untouched and the callee's
        // `ret` goes straight back to `liveAds`' caller. AArch64 PC for B/BL is the address of
        // the branch instruction itself: (0x174F594 - 0x174F4E4) / 4 = 0x2C.
        replacementHex = "210080522C000014",
    ),
)

// ── armeabi-v7a ─────────────────────────────────────────────────────────────
private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "AdCreator.ShowFullAD -> CompleteMethod(true), ad SDK never called",
        rva = 0xBC4908,
        fileOffset = 0xBC4908,
        verifyHex = "30482DE96C509FE50040A0E105508FE00000D5E5000050E30700001A58009FE5" +
            "00009FE71CB5F9EB",
        // mov r1, #1 ; b 0xBC49FC (AdCreator.CompleteMethod) — tail call. A32 PC = 0xBC4914,
        // (0xBC49FC - 0xBC4914) / 4 = 0x3A.
        replacementHex = "0110A0E33A0000EA",
    ),
    NativeAnchor(
        label = "AdCreator.CompleteMethod -> grant regardless of `completed`",
        rva = 0xBC4A08,
        fileOffset = 0xBC4A08,
        verifyHex = "0900000A0000A0E3895803EB",
        // b 0xBC4A34  (was: beq <skip the grant>) — the strb wzr / pop below still run
        replacementHex = "090000EA",
    ),
    NativeAnchor(
        label = "AdCreator.CheckAd -> GiftAdReady is always true",
        rva = 0xBC49F0,
        fileOffset = 0xBC49F0,
        verifyHex = "472A05EB1000C4E51080BDE8",
        // mov r0, #1  (was: bl Gley.MobileAds.API.IsRewardedVideoAvailable)
        // the strb r0, [r4, #0x10] and pop {r4, pc} that follow are untouched
        replacementHex = "0100A0E3",
    ),
    NativeAnchor(
        label = "MainCanvas.Update -> drop the adhas >= 1 gate",
        rva = 0xC9D230,
        fileOffset = 0xC9D230,
        verifyHex = "090000BA0000A0E3E0686CEB",
        // nop  (was: blt <skip the gift button>)
        replacementHex = "0000A0E1",
    ),
    NativeAnchor(
        label = "MainCanvas.Update -> drop the IsRewardedVideoAvailable gate",
        rva = 0xC9D26C,
        fileOffset = 0xC9D26C,
        verifyHex = "3088BD08245094E50100A0E33400C4E5",
        // nop  (was: popeq {r4, r5, r11, pc} — the early return when no ad is available)
        replacementHex = "0000A0E1",
    ),
    NativeAnchor(
        label = "MainEventsLog.liveAds -> XemAdHoiSinh(true)",
        rva = 0xC980E4,
        fileOffset = 0xC980E4,
        verifyHex = "30482DE9BC509FE50040A0E105508FE00000D5E5000050E30700001AA8009FE5" +
            "00009FE72567F6EB",
        // mov r1, #1 ; b 0xC981C0 (MainEventsLog.XemAdHoiSinh) — tail call.
        // A32 PC for B/BL is the instruction address + 8: (0xC981C0 - 0xC980F0) / 4 = 0x34.
        replacementHex = "0110A0E3340000EA",
    ),
)

@Suppress("unused")
val ninjaArashi2FreeAdRewardsPatch = rawResourcePatch(
    name = "Free Ad Rewards",
    description = "Every \"watch an ad\" button pays out immediately without playing an ad: " +
        "the main-menu gift grants 100 diamonds and the in-level revive button revives you. " +
        "Works offline. The gift can be claimed repeatedly — the cooldown and availability " +
        "checks are removed.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_NINJA_ARASHI_2)

    execute {
        applyNativeEdits(
            patchName = PATCH_NAME,
            targets = listOf(
                AbiEdits("arm64-v8a", ARM64_ANCHORS),
                AbiEdits("armeabi-v7a", ARM32_ANCHORS),
            ),
        )
        println(
            "$PATCH_NAME: AdCreator.ShowFullAD calls CompleteMethod(true) directly (gift" +
                " grants 100 diamonds, no ad), both MainCanvas.Update ad gates are removed," +
                " AdCreator.CheckAd always reports ready, and MainEventsLog.liveAds revives" +
                " without an ad, on every shipped ABI (static in-place edit, no launch code).",
        )
    }
}
