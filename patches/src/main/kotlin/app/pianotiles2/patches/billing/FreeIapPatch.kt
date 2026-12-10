package app.pianotiles2.patches.billing

import app.morphe.patcher.patch.rawResourcePatch
import app.morphe.patches.all.misc.hex.HexPatchBuilder
import app.morphe.patches.all.misc.hex.hexPatch
import app.pianotiles2.shared.Constants.COMPATIBILITY_PIANO_TILES_2

/**
 * Piano Tiles 2 1.13.8 — **Free in-app purchases** (store buys granted locally).
 *
 * ### Why the Java receipt cannot be faked, and what is skipped instead
 *
 * Java (`com.kooapps.shared.iap.IAPClientManager`) only wraps Play Billing: `purchase()` calls
 * `launchBillingFlow`, and any result is pushed to native via
 * `Backend.delegateOnTransactionSuccess` → `KaIapService::onTransactionResult` →
 * `PianoIapManager::onTransactionResult`. On a re-signed APK the Play sheet can never succeed,
 * so that path is a dead end (and even a forged result is re-verified against
 * `api.kooappsservers.com` by `KaIapGoogleVerifyRequest`).
 *
 * Native, however, has a **local grant entry that needs no receipt**:
 *
 * ```
 * PianoIapManager::redeemProduct(std::string const& productId)      // 1 argument
 *     builds a zeroed KaIapResult (state 0)
 *     -> PianoIapManager::claimRewards(productId, result)
 * ```
 *
 * `redeemProduct` is what the in-game redeem-code flow uses
 * (`RuntimeRedeemCredits::redeemCreditsWithProductId` at arm64 `0x01057008`), so it performs
 * the full, normal payout: consumables go through `savePurchasedConsumable`, non-consumables
 * through `savePurchasedNonConsumable`, and every `gpRewards` entry from `assets/data/iap.json`
 * (`RuntimeItem::add`, album unlock, `TransactionDataManager::AddIAPTransaction`, analytics)
 * is applied exactly as after a paid purchase.
 *
 * ### The hook
 *
 * Every store buy button funnels into one function:
 *
 * ```
 * PianoIapManager::purchaseProduct(std::string const&, std::string const&)   // (this, productId, ?)
 * ```
 *
 * Its 20 call sites are all the purchase buttons (`IAPBanner`, `RemovePopupAdsBanner`,
 * `RemoveAdsResultBanner`, `SubscriptionPopupScene`, `PackPopupScene`, `StoreBundleBuyComponent`,
 * `AlbumSongListPopupScene`, `SongCellLayer`, `ItemBuyDiamondStrategy`,
 * `ItemBuyIAPResurrectionBoxStrategy`, …). Both `purchaseProduct` and `redeemProduct` take
 * `this` in `x0`/`r0` and the product id as the first string argument, so the whole Play flow
 * can be replaced by a single tail branch at the function entry — the caller's registers are
 * left untouched and `redeemProduct` returns straight to it:
 *
 * | ABI | `purchaseProduct` | `redeemProduct` | instruction |
 * |---|---|---|---|
 * | arm64-v8a | `0x010ca418` | `0x010cf7c8` | `B 0x10cf7c8` = `EC 14 00 14` |
 * | armeabi-v7a (A32) | `0x00c32ed8` | `0x00c38d5c` | `B 0x00c38d5c` = `9F 17 00 EA` |
 *
 * `.text` has `p_vaddr == p_offset` in both libraries (see `notes/native-findings.md`), so the
 * anchors below are plain file offsets. The anchor is 28 B on arm64 because the bare 16 B
 * prologue occurs 37 times in the 34 MB library (the first match is at `0xe7396c`); 28 B is
 * unique. `hexPatch` comments from the repo style are preserved: the replacement keeps the
 * anchor length, so the edit is exactly one instruction per ABI.
 *
 * ### What the player sees
 *
 * Tapping any real-money tile (diamond packs, starter/pianist/student/master packs, album,
 * resurrection boxes, remove-ads) grants the contents instantly; Play Billing is never
 * opened, so it also works on devices without Play services. Prices shown in the store still
 * come from the local `iap.json`, and purchases persist through the normal
 * `savePurchasedConsumable` / `savePurchasedNonConsumable` save fields.
 *
 * ### Limits
 *
 * - VIP *subscriptions* (`subs_week/month/year`) have no `gpRewards`, and their product defs
 *   are subscription-typed, so this patch grants nothing for them by itself — the *Unlock
 *   VIP* patch is the one that makes VIP features active.
 * - Like any local grant it is not server-verified; a future build that moves the reward
 *   payouts behind the verify response would need a different hook.
 */
private const val LIB_ARM64 = "lib/arm64-v8a/libpiano.so"
private const val LIB_ARMV32 = "lib/armeabi-v7a/libpiano.so"

/**
 * Turns `PianoIapManager::purchaseProduct(productId, …)` into a tail call to the local
 * `PianoIapManager::redeemProduct(productId)` grant path, per ABI.
 */
private val freeIapSites: HexPatchBuilder.() -> Unit = {
    // ── arm64-v8a ────────────────────────────────────────────────────────────────
    // purchaseProduct @0x010ca418:
    //   sub sp,sp,#0xb0 ; stp x29,x30,[sp,#0x70] ; str x23,[sp,#0x80] ; stp x22,x21,[sp,#0x90]
    //   stp x20,x19,[sp,#0xa0] ; add x29,sp,#0x70 ; ldr x8,[x0,#0x18]
    // -> B 0x010cf7c8 (redeemProduct), rest of the prologue stays as dead bytes.
    "FF C3 02 D1 FD 7B 07 A9 F7 43 00 F9 F6 57 09 A9 F4 4F 0A A9 FD C3 01 91 08 0C 40 F9" asPatternTo
        "EC 14 00 14 FD 7B 07 A9 F7 43 00 F9 F6 57 09 A9 F4 4F 0A A9 FD C3 01 91 08 0C 40 F9" inFile LIB_ARM64

    // ── armeabi-v7a (A32 / ARM, not Thumb; file offset == RVA) ───────────────────
    // purchaseProduct @0x00c32ed8:
    //   push {r4,r5,r6,r7,r8,sb,fp,lr} ; add fp,sp,#0x18 ; sub sp,sp,#0x38 ; mov r6,r0
    // -> B 0x00c38d5c (redeemProduct), rest of the prologue stays as dead bytes.
    "F0 4B 2D E9 18 B0 8D E2 38 D0 4D E2 00 60 A0 E1" asPatternTo
        "9F 17 00 EA 18 B0 8D E2 38 D0 4D E2 00 60 A0 E1" inFile LIB_ARMV32
}

@Suppress("unused")
val pianoTiles2FreeIapPatch = rawResourcePatch(
    name = "Free in-app purchases",
    description = "Real-money store products (diamond packs, bundles, album, resurrection " +
        "boxes, remove-ads) are granted instantly and locally instead of opening Play " +
        "Billing, so no payment sheet and no server receipt check is involved.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_PIANO_TILES_2)

    dependsOn(hexPatch(ignoreMissingTargetFiles = true, block = freeIapSites))
}
