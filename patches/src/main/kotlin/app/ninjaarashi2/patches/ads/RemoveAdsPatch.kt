package app.ninjaarashi2.patches.ads

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi2.patches.shared.AbiEdits
import app.ninjaarashi2.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_2
import app.ninjaarashi2.patches.shared.NativeAnchor
import app.ninjaarashi2.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 2 2.0 · **Remove Ads** — no banner, interstitial, app-open or rewarded
 * prompt ever plays, enforced in native code rather than in a preference.
 *
 * Unity 6 / IL2CPP (`global-metadata.dat` v39): the ad surface is entirely `Assembly-CSharp`
 * compiled into `libil2cpp.so`; DEX only carries the Unity player and the ad SDKs, so the
 * flags are patched where they are *read*. Every address below was re-derived from the 2.0
 * dumps — 1.9.6's offsets are all stale after the engine/metadata bump.
 *
 * ============================================================================
 * EDIT 1 — `MobileAdsManager.CanShowAds -> false`
 * ============================================================================
 * ```
 * arm64 0x17AEFCC  (file 0x17AAFCC)   ->  mov w0, #0 ; ret
 * v7a   0xD16638   (file 0xD16638)    ->  mov r0, #0 ; bx lr
 * ```
 * This is the gate every banner / interstitial / app-open call site consults before it
 * talks to ironSource/LevelPlay, so returning `false` is a single choke point for the
 * whole "should an ad be shown" decision.
 *
 * ============================================================================
 * EDIT 2 — `AdCreator.ShowAD` returns before it ever reaches the SDK
 * ============================================================================
 * 2.0 restructured `ShowAD(bool mustShow)`; it no longer starts with a `cmp`/`b.eq` pair.
 * Its body is now:
 * ```
 * arm64 0x16B8DFC  bl AdCreator.IsNoAds
 *       0x16B8E00  tbnz w0, #0, <epilogue>      ; "no ads" path: return
 *       0x16B8E04  bl Gley.API.IsInterstitialAvailable
 *       ...
 * v7a   0xBC4898   bl AdCreator.IsNoAds
 *       0xBC489C   cmp r0, #0
 *       0xBC48A0   bne <epilogue>
 *       0xBC48A4   bl Gley.API.IsInterstitialAvailable
 * ```
 * The conditional branch is replaced with an **unconditional** branch to that very same
 * epilogue target, so `ShowAD` behaves exactly like a build with the game's own "no ads"
 * preference already set — the interstitial/rewarded entry points can never reach the SDK:
 * ```
 * arm64 0x16B8E00 -> b 0x16B8E4C      (then nop)
 * v7a   0xBC48A0  -> b 0xBC48BC
 * ```
 *
 * ============================================================================
 * NO PREFERENCE SEEDING NEEDED
 * ============================================================================
 * The "Free In-App Purchases" patch's `BuyRemoveAd` button runs the game's real grant path
 * (`BuyRemoveAdsSuccessed` -> `PlayerPrefs.SetInt` + `Save` + `UpdateRemoveAds`), so the shop
 * flips to "owned" on its own. This patch is therefore purely native and ABI-symmetric.
 *
 * ============================================================================
 * OFFSETS
 * ============================================================================
 * `arm64-v8a`: `fileOffset = rva - 0x4000`. `armeabi-v7a`: `fileOffset = rva`; the lib is
 * **A32, not Thumb**. Both verify windows occur exactly once per library and the helper
 * re-validates before writing.
 */
private const val PATCH_NAME = "Ninja Arashi 2 remove ads"

// ── arm64-v8a ───────────────────────────────────────────────────────────────
private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "MobileAdsManager.CanShowAds -> false",
        rva = 0x17AEFCC,
        fileOffset = 0x17AAFCC,
        verifyHex = "FE0F1EF8F44F01A994EE0090B3DD00F0",
        // mov w0, #0 ; ret
        replacementHex = "00008052C0035FD6",
    ),
    NativeAnchor(
        label = "AdCreator.ShowAD -> return before the SDK call",
        rva = 0x16B8E00,
        fileOffset = 0x16B4E00,
        verifyHex = "60020037E0031FAA",
        // b 0x16B8E4C (this function's own epilogue) ; nop (was: tbnz w0, #0, <epilogue>)
        replacementHex = "130000141F2003D5",
    ),
)

// ── armeabi-v7a ─────────────────────────────────────────────────────────────
private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "MobileAdsManager.CanShowAds -> false",
        rva = 0xD16638,
        fileOffset = 0xD16638,
        verifyHex = "10402DE95C409FE504408FE00000D4E5000050E30400001A4C009FE500009FE7" +
            "D16DF4EB",
        // mov r0, #0 ; bx lr
        replacementHex = "0000A0E31EFF2FE1",
    ),
    NativeAnchor(
        label = "AdCreator.ShowAD -> return before the SDK call",
        rva = 0xBC48A0,
        fileOffset = 0xBC48A0,
        verifyHex = "0500001A0000A0E3692A05EB",
        // b 0xBC48BC (this function's own epilogue) — was: bne <epilogue>
        replacementHex = "050000EA",
    ),
)

@Suppress("unused")
val ninjaArashi2RemoveAdsPatch = rawResourcePatch(
    name = "Remove Ads",
    description = "Removes every ad from the game: banners, interstitials, the app-open ad " +
        "and the rewarded-video prompts are all suppressed in native code, so the ad SDK is " +
        "never asked to display anything. Works offline and needs no purchase.",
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
            "$PATCH_NAME: MobileAdsManager.CanShowAds now returns false and AdCreator.ShowAD" +
                " always returns before the SDK call on every shipped ABI (static in-place" +
                " edit, no launch code).",
        )
    }
}
