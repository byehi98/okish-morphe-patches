package app.magictiles3.patches.premium

import app.magictiles3.patches.security.signatureBypassPatch
import app.magictiles3.patches.shared.Constants.COMPATIBILITY_MAGICTILES3
import app.morphe.patcher.patch.rawResourcePatch
import app.morphe.patches.all.misc.hex.HexPatchBuilder
import app.morphe.patches.all.misc.hex.hexPatch

/**
 * Magic Tiles 3 13.124.006 — **Free VIP Pass** (native VIP flags / gates forced on).
 *
 * VIP pass and subscription state lives in IL2CPP and is read through a handful of pure
 * local getters and gate methods. Stubbing every entry to `true` / `int 1`
 * (`mov w0,#1 ; ret` / `mov r0,#1 ; bx lr`) makes the player VIP and opens every
 * VIP-gated feature without a purchase or server check:
 *
 * ### Sites — stub to `true` / `int 1`
 *
 * | target (`dump.cs` return type) | arm64 RVA / anchor | armv7 RVA / anchor |
 * |---|---|---|
 * | `PlayerDataModel.get_IsVip()` (`int`) | `0x21189B8` / 32 B | `0x1F355F0` / 32 B |
 * | `PlayerDataService.GetVipPass()` (`bool`) | `0x242F004` / 32 B | `0x2310160` / 32 B |
 * | `PlayerDataService.GetVipPassNoLimmit()` (`bool`) | `0x24300EC` / 32 B | `0x2311AD4` / 32 B |
 * | `PlayerDataService.IsVipSubcriptionPurchase()` (`bool`) | `0x242B8D4` / 32 B | `0x230B660` / 32 B |
 * | `VipSubcriptionCtrl.CanUnlockSong(int)` (`bool`) | `0x244B3AC` / 32 B | `0x23359C8` / 44 B |
 * | `VipSubcriptionCtrl.CanAddAlbumToSong()` (`bool`) | `0x244B4A8` / 32 B | `0x2335B1C` / 40 B |
 *
 * `PlayerDataModel.get_IsVip()` and `PlayerDataService.IsVipSubcriptionPurchase()` are
 * `int`/`bool` getters whose real bodies compare an obfuscated magic value
 * (`0xA000A289` on different field offsets per ABI) before returning a flag. Returning
 * `1` at the entry avoids depending on those ABI-specific offsets.
 *
 * ### `VipSubcriptionCtrl.CanUnlockPack()` is deliberately NOT patched
 *
 * `CanUnlockPack()` (`0x244B3A4` / `0x23359C0`) is only 8 bytes before
 * `CanUnlockSong(int)` (`0x244B3AC` / `0x23359C8`) in both libraries, and its minimal
 * unique anchor extends into `CanUnlockSong`'s bytes. Two separate anchors would overlap
 * and break each other. It is also currently hardcoded to return false
 * (`mov w0,wzr ; ret` / `mov r0,#0 ; bx lr`) and pack gating has not been observed as
 * blocking, so it is omitted here. If pack gating is ever observed, patch the pair with a
 * single combined window covering both entries rather than overlapping separate anchors.
 *
 * ### Deliberately NOT patched
 *
 * - **`AmaGDK.IAP.get_IsVIP()` is intentionally left stock (not forced `true`).**
 *   During startup `IAPManager.Initialize` checks `AmaGDK.IAP.get_IsVIP()`; when it is
 *   `true`, it calls `ResetItemSubcription()`, which calls
 *   `AmaGDK.IAP.get_SubscriptionPeriodType()` and dereferences the result. On an account
 *   without a real store subscription that string is `null`, so the call throws
 *   `NullReferenceException` inside `InitIAPService.Initialize` →
 *   `LoadingProcessor.ProcessLoadingSteps`, aborting the loading coroutine and leaving
 *   the game stuck at 93%. Keeping the GDK check stock takes the normal non-subscriber
 *   init path; the game-side VIP flags above still force VIP on.
 * - `AdHelper.IsVip()` is owned by the *Remove Ads* patch (never duplicate it here).
 * - `VipSubcriptionCtrl.get_IsEnableRewardVideoVIP()` and
 *   `get_CanCollectDiamondByRewardVideo()` belong to the rewarded-video analysis (separate
 *   *Free Ad Rewards* follow-up) and are not included in this pass.
 * - `IAPManager.BuyVipPass()` is already a bare `ret`, and void action methods
 *   (`CollectDiamond`, etc.) are never early-stubbed.
 *
 * ### Validation
 *
 * Every anchor is the unique byte window starting at the function entry and occurs exactly
 * once in its `libil2cpp.so`; both libraries have a single RX LOAD at vaddr 0
 * (`file offset == RVA`) and armv7 is A32/ARM (not Thumb). All return types above were
 * verified in both `dump.cs` dumps. No anchor in this patch overlaps an anchor in the
 * *Remove Ads* or *Free In-App Purchases* patches (`get_IsVip` and `get_Remove_ads` are
 * 44 B apart on arm64 / 40 B apart on armv7, so their 32-byte windows do not overlap).
 * Replacements keep the anchor length, leaving dead bytes behind `ret`/`bx lr`.
 *
 * A re-signed build needs [signatureBypassPatch] (pulled in automatically).
 */
private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_ARM32 = "lib/armeabi-v7a/libil2cpp.so"

/**
 * Native VIP Pass sites for both ABIs. Every anchor occurs exactly once in its library.
 */
private val vipPassSites: HexPatchBuilder.() -> Unit = {
    // ── arm64-v8a ─────────────────────────────────────────────────────────────
    // PlayerDataModel.get_IsVip() @0x21189B8 (int) -> mov w0,#1 ; ret
    "08 08 42 B9 29 51 94 52 49 01 A0 72 1F 01 09 6B 61 00 00 54 20 00 80 52 C0 03 5F D6 00 8C 42 B9" asPatternTo
        "20 00 80 52 C0 03 5F D6 49 01 A0 72 1F 01 09 6B 61 00 00 54 20 00 80 52 C0 03 5F D6 00 8C 42 B9" inFile LIB_ARM64

    // PlayerDataService.GetVipPass() @0x242F004 -> mov w0,#1 ; ret
    "F5 53 BE A9 F3 7B 01 A9 B4 22 01 90 D5 08 01 B0 88 BE 73 39 B5 16 47 F9 F3 03 00 AA C8 00 00 37" asPatternTo
        "20 00 80 52 C0 03 5F D6 B4 22 01 90 D5 08 01 B0 88 BE 73 39 B5 16 47 F9 F3 03 00 AA C8 00 00 37" inFile LIB_ARM64

    // PlayerDataService.GetVipPassNoLimmit() @0x24300EC -> mov w0,#1 ; ret
    "FE 0F 1F F8 08 00 41 B9 1F 01 00 71 6D 00 00 54 20 00 80 52 07 00 00 14 67 D4 FF 97 E0 00 00 B4" asPatternTo
        "20 00 80 52 C0 03 5F D6 1F 01 00 71 6D 00 00 54 20 00 80 52 07 00 00 14 67 D4 FF 97 E0 00 00 B4" inFile LIB_ARM64

    // PlayerDataService.IsVipSubcriptionPurchase() @0x242B8D4 -> mov w0,#1 ; ret
    "08 00 41 B9 1F 01 00 71 E0 D7 9F 1A C0 03 5F D6 00 00 41 B9 C0 03 5F D6 08 00 41 B9 1F 15 01 71" asPatternTo
        "20 00 80 52 C0 03 5F D6 E0 D7 9F 1A C0 03 5F D6 00 00 41 B9 C0 03 5F D6 08 00 41 B9 1F 15 01 71" inFile LIB_ARM64

    // VipSubcriptionCtrl.CanUnlockSong(int) @0x244B3AC -> mov w0,#1 ; ret
    "F5 53 BE A9 F3 7B 01 A9 D5 21 01 90 A8 72 78 39 F3 03 01 2A F4 03 00 AA 28 01 00 37 20 04 01 B0" asPatternTo
        "20 00 80 52 C0 03 5F D6 D5 21 01 90 A8 72 78 39 F3 03 01 2A F4 03 00 AA 28 01 00 37 20 04 01 B0" inFile LIB_ARM64

    // VipSubcriptionCtrl.CanAddAlbumToSong() @0x244B4A8 -> mov w0,#1 ; ret
    "F4 0F 1E F8 F3 7B 01 A9 D4 21 01 90 88 7A 78 39 F3 03 00 AA 28 01 00 37 A0 06 01 B0 00 10 43 F9" asPatternTo
        "20 00 80 52 C0 03 5F D6 D4 21 01 90 88 7A 78 39 F3 03 00 AA 28 01 00 37 A0 06 01 B0 00 10 43 F9" inFile LIB_ARM64

    // ── armeabi-v7a (A32 / ARM, not Thumb; file offset == RVA) ────────────────
    // PlayerDataModel.get_IsVip() @0x1F355F0 (int) -> mov r0,#1 ; bx lr
    "50 21 90 E5 89 32 0A E3 00 10 A0 E1 0A 30 40 E3 01 00 A0 E3 03 00 52 E1 A4 01 91 15 1E FF 2F E1" asPatternTo
        "01 00 A0 E3 1E FF 2F E1 00 10 A0 E1 0A 30 40 E3 01 00 A0 E3 03 00 52 E1 A4 01 91 15 1E FF 2F E1" inFile LIB_ARM32

    // PlayerDataService.GetVipPass() @0x2310160 -> mov r0,#1 ; bx lr
    "70 40 2D E9 D8 40 9F E5 00 50 A0 E1 04 40 8F E0 00 00 D4 E5 00 00 50 E3 04 00 00 1A C4 00 9F E5" asPatternTo
        "01 00 A0 E3 1E FF 2F E1 00 50 A0 E1 04 40 8F E0 00 00 D4 E5 00 00 50 E3 04 00 00 1A C4 00 9F E5" inFile LIB_ARM32

    // PlayerDataService.GetVipPassNoLimmit() @0x2311AD4 -> mov r0,#1 ; bx lr
    "10 40 2D E9 90 10 90 E5 00 40 A0 E1 01 00 A0 E3 00 00 51 E3 10 80 BD C8 88 00 D4 E5 00 00 50 E3" asPatternTo
        "01 00 A0 E3 1E FF 2F E1 00 40 A0 E1 01 00 A0 E3 00 00 51 E3 10 80 BD C8 88 00 D4 E5 00 00 50 E3" inFile LIB_ARM32

    // PlayerDataService.IsVipSubcriptionPurchase() @0x230B660 -> mov r0,#1 ; bx lr
    "90 10 90 E5 00 00 A0 E3 00 00 51 E3 01 00 00 C3 1E FF 2F E1 90 00 90 E5 1E FF 2F E1 90 00 90 E5" asPatternTo
        "01 00 A0 E3 1E FF 2F E1 00 00 51 E3 01 00 00 C3 1E FF 2F E1 90 00 90 E5 1E FF 2F E1 90 00 90 E5" inFile LIB_ARM32

    // VipSubcriptionCtrl.CanUnlockSong(int) @0x23359C8 -> mov r0,#1 ; bx lr
    "70 40 2D E9 D0 60 9F E5 00 50 A0 E1 01 40 A0 E1 06 60 8F E0 00 00 D6 E5 00 00 50 E3 07 00 00 1A B8 00 9F E5 00 00 9F E7 10 FC 8F EB" asPatternTo
        "01 00 A0 E3 1E FF 2F E1 00 50 A0 E1 01 40 A0 E1 06 60 8F E0 00 00 D6 E5 00 00 50 E3 07 00 00 1A B8 00 9F E5 00 00 9F E7 10 FC 8F EB" inFile LIB_ARM32

    // VipSubcriptionCtrl.CanAddAlbumToSong() @0x2335B1C -> mov r0,#1 ; bx lr
    "30 48 2D E9 38 51 9F E5 00 40 A0 E1 05 50 8F E0 00 00 D5 E5 00 00 50 E3 07 00 00 1A 24 01 9F E5 00 00 9F E7 BC FB 8F EB" asPatternTo
        "01 00 A0 E3 1E FF 2F E1 00 40 A0 E1 05 50 8F E0 00 00 D5 E5 00 00 50 E3 07 00 00 1A 24 01 9F E5 00 00 9F E7 BC FB 8F EB" inFile LIB_ARM32
}

@Suppress("unused")
val magicTiles3VipPassPatch = rawResourcePatch(
    name = "Free VIP Pass",
    description = "Forces Magic Tiles 3's VIP pass / subscription state on (get_IsVip, " +
        "GetVipPass, GetVipPassNoLimmit, IsVipSubcriptionPurchase) " +
        "and unlocks VIP-gated songs and album features.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_MAGICTILES3)

    // A re-signed build must survive the native signature check first.
    dependsOn(signatureBypassPatch)

    dependsOn(
        hexPatch(
            ignoreMissingTargetFiles = true,
            block = vipPassSites
        )
    )
}
