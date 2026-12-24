package app.magictiles3.patches.iap

import app.magictiles3.patches.security.signatureBypassPatch
import app.magictiles3.patches.shared.Constants.COMPATIBILITY_MAGICTILES3
import app.morphe.patcher.patch.rawResourcePatch
import app.morphe.patches.all.misc.hex.HexPatchBuilder
import app.morphe.patches.all.misc.hex.hexPatch

/**
 * Magic Tiles 3 13.124.006 — **Free In-App Purchases** (local grant redirect).
 *
 * ### Why the native library
 *
 * Purchases run through Unity IL2CPP (`IAPManager` in `libil2cpp.so`) and the
 * `AmaGDK.IAP` Play/Balancy bridge. On a re-signed build there is no valid Play billing
 * session, so `AmaGDK.IAP.GetProduct(string)` returns `null` and `BuyProductID` bails out
 * to `ShowError` before any reward is granted.
 *
 * ### The redirect
 *
 * `IAPManager.BuyProductID(string)` builds and stores a `PurchaseContext` (with the
 * tapped product id) and then evaluates, in order:
 *
 * ```
 * ProductInfo product = AmaGDK.IAP.GetProduct(productId);
 * if (product == null) { ShowError(); return; }            // <-- patched branch
 * if (product.Type == "Subscription") { ... }
 * if (IAPManager.DidUserPurchasePackage(productId)) { ... }
 *
 * // local grant path (subscription-restore style):
 * context.isRestored = 1;                                  // ctx+0x19 arm64 / +0xD armv7
 * IAPManager.OnPurchaseSuccess(context);                   // local rewards + save
 * ```
 *
 * The patch rewrites the `GetProduct == null` conditional branch at the top into an
 * unconditional branch straight to the `isRestored = 1` / `OnPurchaseSuccess(context)`
 * block. This skips both the null-product error return **and** the `"Subscription"` and
 * `DidUserPurchasePackage` gates, while `PurchaseContext` is already fully initialised,
 * so `OnPurchaseSuccess` receives a valid context. That handler runs the game's own local
 * grant chain (`IAPPurchasedHandle.NewItemIAPPurchased` / `RemoveAd` /
 * `ProcessPurchasedDiamondPack` / `ProcessPurchasedSongPack`) — diamonds, VIP, remove-ads
 * and song packs.
 *
 * ### Sites (one 4-byte branch each; `file offset == RVA` in both libraries)
 *
 * | ABI | site | original | anchor | replacement |
 * |---|---|---|---|---|
 * | arm64-v8a | `IAPManager.BuyProductID` @ `0x3246FFC` | `cbz x0, 0x3247260` (`20 13 00 B4`) | 32 B | `b 0x324707C` (`20 00 00 14`) |
 * | armeabi-v7a | `IAPManager.BuyProductID` @ `0x34C2B48` | `beq 0x34C2EB8` (`DA 00 00 0A`) | 32 B | `b 0x34C2BE0` (`24 00 00 EA`) |
 * | arm64-v8a | `ShopManager.OnAlbumPurchased` @ `0xFD4344` | `cbz w8, 0xFD4414` (`88 06 00 34`) | 32 B | `cbz w8, 0xFD42D8` (`A8 FC FF 34`) |
 * | armeabi-v7a | `ShopManager.OnAlbumPurchased` @ `0x981340` | `beq 0x981444` (`3F 00 00 0A`) | 32 B | `beq 0x9812A4` (`D7 FF FF 0A`) |
 *
 * Both branch encodings were decoded against the disassembly: arm64 computes
 * `0x3246FFC + 4*0x20 = 0x324707C`; armv7 computes
 * `0x34C2B48 + 8 + 4*0x9 = 0x34C2BE0`. Each anchor occurs exactly once in its library;
 * the replacement keeps the 32-byte anchor length (the remaining 28 bytes behind the
 * unconditional branch are unreachable dead code).
 *
 * ### Second site — `ShopManager.OnAlbumPurchased` nullable crash
 *
 * Tapping an album/song-pack product under the redirect reaches `OnPurchaseSuccess` →
 * `ShopManager.OnItemPurchaseSuccess` → `GrantRewards` (tail-called) →
 * `OnAlbumPurchased`. That method walks the item's `RewardData` list:
 *
 *  - reward `itemType == 21` (`InventoryItem.Type.Album`) → `GrantSongs(albumId)` →
 *    `UpdatePlayerData(ConfigSongPackItem)` (unlocks the songs; this part works).
 *  - reward `itemType == 20` (`InventoryItem.Type.Vip`) → calls
 *    `AmaGDK.IAP.GetLastPurchaseDate(productId)`; on a patched local purchase there is
 *    no Play receipt, so it returns an empty `Nullable<DateTime>`. The method then feeds
 *    the lifted `DateTime? - now` result (an empty `Nullable<TimeSpan>`) straight into
 *    `Nullable<TimeSpan>.get_Value()`, which throws
 *    `InvalidOperationException: Nullable object must have a value.` (the arm64 `cbz`
 *    at `0xFD4344` / armv7 `beq` at `0x981340` is exactly the empty-date branch).
 *    The exception aborts `OnItemPurchaseSuccess` before the purchase-success callbacks
 *    run, so the purchase appears to "do nothing".
 *
 * The patch rewrites that empty-date branch to jump to the reward-loop continuation
 * (`0xFD42D8` / `0x9812A4`) instead of the crashing `0xFD4414` / `0x981444` block. The
 * album reward still unlocks through stock code; only the bonus VIP-days grant for
 * that reward is skipped (the *Free VIP Pass* patch keeps VIP forced on).
 *
 * ### Known limits
 *
 * - **Client-side only.** `OnPurchaseSuccess` also performs analytics / Firebase calls
 *   and `PlayerDataService.UpdatePlayerData` (server sync). Anything reconciled against a
 *   server receipt is outside this patch's reach; like any local grant it may be reset or
 *   flagged server-side.
 * - `OnPurchaseSuccess` still looks up `ShopItemData` / product metadata and reads
 *   `AmaGDK.IAP.GetProduct` / `GetPurchasedProductIds` / `get_IsVIP` while granting, so
 *   pair this with the *Free VIP Pass* / *Remove Ads* patches and test every product type.
 * - A re-signed build needs [signatureBypassPatch] (pulled in automatically) or the
 *   native signature check can call `Application.Quit()`.
 */
private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_ARM32 = "lib/armeabi-v7a/libil2cpp.so"

/**
 * Native IAP redirect sites for both ABIs. The anchor starts at the `GetProduct == null`
 * null check inside `IAPManager.BuyProductID` (branch target math documented above).
 */
private val freeIapSites: HexPatchBuilder.() -> Unit = {
    // ── arm64-v8a ─────────────────────────────────────────────────────────────
    // IAPManager.BuyProductID @0x3246FFC: cbz x0, 0x3247260 -> b 0x324707C
    "20 13 00 B4 68 97 00 90 08 B9 44 F9 1B 00 80 92 08 01 40 F9 E8 EF 01 A9 08 18 40 B9 E8 2B 00 B9" asPatternTo
        "20 00 00 14 68 97 00 90 08 B9 44 F9 1B 00 80 92 08 01 40 F9 E8 EF 01 A9 08 18 40 B9 E8 2B 00 B9" inFile LIB_ARM64

    // ShopManager.OnAlbumPurchased @0xFD4344: cbz w8, 0xFD4414 (empty GetLastPurchaseDate)
    // -> cbz w8, 0xFD42D8 (skip Vip-days reward, continue reward loop)
    "1F 1C 00 72 E9 C3 01 91 08 1C 00 12 3D 11 9D 9A E0 07 07 A9 88 06 00 34 A8 07 40 F9 60 03 40 F9 E8 37 00 F9" asPatternTo
        "1F 1C 00 72 E9 C3 01 91 08 1C 00 12 3D 11 9D 9A E0 07 07 A9 A8 FC FF 34 A8 07 40 F9 60 03 40 F9 E8 37 00 F9" inFile LIB_ARM64

    // ── armeabi-v7a (A32 / ARM, not Thumb; file offset == RVA) ────────────────
    // IAPManager.BuyProductID @0x34C2B48: beq 0x34C2EB8 -> b 0x34C2BE0
    "DA 00 00 0A 88 17 9F E5 00 60 E0 E3 01 10 9F E7 1C 60 8D E5 00 10 91 E5 18 10 8D E5 0C 00 90 E5" asPatternTo
        "24 00 00 EA 88 17 9F E5 00 60 E0 E3 01 10 9F E7 1C 60 8D E5 00 10 91 E5 18 10 8D E5 0C 00 90 E5" inFile LIB_ARM32

    // ShopManager.OnAlbumPurchased @0x981340: beq 0x981444 (empty GetLastPurchaseDate)
    // -> beq 0x9812A4 (skip Vip-days reward, continue reward loop)
    "70 00 DD E5 00 00 50 E3 01 70 A0 11 3F 00 00 0A 10 05 9F E5 00 00 9F E7 D8 20 C7 E1 68 20 8D E5 00 00 90 E5 6C 30 8D E5" asPatternTo
        "70 00 DD E5 00 00 50 E3 01 70 A0 11 D7 FF FF 0A 10 05 9F E5 00 00 9F E7 D8 20 C7 E1 68 20 8D E5 00 00 90 E5 6C 30 8D E5" inFile LIB_ARM32
}

@Suppress("unused")
val magicTiles3FreeIapPatch = rawResourcePatch(
    name = "Free In-App Purchases",
    description = "Redirects IAPManager.BuyProductID straight to the game's local grant " +
        "path (OnPurchaseSuccess), so diamond packs, VIP, remove-ads and song packs are " +
        "granted instantly without Play billing. Client-side only.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_MAGICTILES3)

    // A re-signed build must survive the native signature check first.
    dependsOn(signatureBypassPatch)

    dependsOn(
        hexPatch(
            ignoreMissingTargetFiles = true,
            block = freeIapSites
        )
    )
}
