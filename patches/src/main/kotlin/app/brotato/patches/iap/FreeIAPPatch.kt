package app.brotato.patches.iap

import app.brotato.patches.pairip.pairipBypassPatch
import app.brotato.patches.shared.Constants.COMPATIBILITY_BROTATO
import app.morphe.patcher.patch.rawResourcePatch
import app.morphe.patches.all.misc.hex.HexPatchBuilder
import app.morphe.patches.all.misc.hex.hexPatch

/**
 * **Brotato 1.3.967 — free IAP (shop purchases).** Every real-money tile in the shop, the
 * DLC shop and the mall is granted locally: no Play billing, no charge, no receipt
 * round-trip.
 *
 * Unity IL2CPP title (`com.brotato.shooting.survivors.action.roguelike`), shipped as an
 * APKM with one `libil2cpp.so` per ABI, so every site is patched per ABI:
 *
 * | ABI | library | RVA → file offset |
 * |---|---|---|
 * | arm64-v8a | `lib/arm64-v8a/libil2cpp.so` | `file = RVA` (single RX LOAD at vaddr 0) |
 * | armeabi-v7a | `lib/armeabi-v7a/libil2cpp.so` | `file = RVA` (A32/ARM, not Thumb) |
 * | x86_64 | `lib/x86_64/libil2cpp.so` | `file = RVA` (single RX LOAD at vaddr 0) |
 *
 * `x86` (32-bit, `split_config.x86`) is **not** patched — real devices are ARM and modern
 * emulators pick x86_64 first. On an x86-only install the patch is a no-op.
 *
 * Addresses were re-derived for 1.3.967 from `Il2CppDumper` metadata v29
 * (`global-metadata.dat` + each `libil2cpp.so`), then verified against the disassembly.
 * `UIShopData.Purchase` and the grant path both changed shape since 1.3.951: the old
 * `PurchaseSuccess(orderId)` body is now a 12/6/12-byte forwarder to the new
 * `CompletePurchase(orderId, collected, resolveRewards)`, which owns the idempotency gate,
 * the `SaveOrder` append and the `BuySuccess` grant.
 *
 * ### The real-money flow (verified in all three disassemblies)
 *
 * `UIShopData.Buy()` switches on `ShopData.ePriceType`; the real-money branch falls through
 * to `BL UIShopData.Purchase()` (arm64 from `UIShopData.Buy()` at `0x1519120`). `Purchase()` builds the order id
 * with `get_PurchaseKey()` and calls `Sauce.IAPManager.Purchase(...)`, whose success callback
 * is `<Purchase>b__0(string orderId)` → `UIShopData.PurchaseSuccess(orderId)`.
 *
 * `PurchaseSuccess(orderId)` forwards to `CompletePurchase(orderId, null, null)`, which is a
 * purely local grant:
 *
 * ```
 * if (DBStyle.IsOrderFinish(orderId)) return;   // list of finished order ids in the save
 * DBStyle.SaveOrder(orderId);                   // append (idempotent, null/empty ignored)
 * ...isPurchased = true...
 * BuySuccess(null);                             // -> AddReward() -> GoodsModel.AddGoods,
 *                                               //    AdModel.noAd, DLC unlocks, ...
 * SDKEventManager.SendPayment / Tenjin / GA     // analytics only
 * ```
 *
 * `BuySuccess` touches only `DBStyle`, `GoodsModel`, `AdModel`, `HeroModel`,
 * `GoodsShopModel` and `TaskModel` — no network call anywhere in the grant.
 *
 * ### Site 1 — `UIShopData.Purchase()` entry
 *
 * `Purchase()` is rewritten to skip `IAPManager` and go straight to the game's own success
 * handler with the tile's product id as the order id:
 *
 * ```
 * arm64                          armv7                  x86_64
 * stp x19, x30, [sp, #-0x10]!    push {r4, lr}          push rbx
 * mov x19, x0                    mov  r4, r0            mov rbx, rdi
 * bl  UIShopData.get_PurchaseKey (same)                 call UIShopData.get_PurchaseKey
 * mov x1, x0                     mov  r1, r0            mov rsi, rax   ; orderId
 * mov x0, x19                    mov  r0, r4            mov rdi, rbx   ; this
 * ldp x19, x30, [sp], #0x10      pop  {r4, lr}          pop rbx
 * b   UIShopData.PurchaseSuccess (same)                 jmp UIShopData.PurchaseSuccess
 * ```
 *
 * The frame is balanced before the tail branch, so `PurchaseSuccess` returns directly to
 * `Buy()` (`Purchase()` is `void`). `get_PurchaseKey()` returns the platform product id
 * (`ShopData` field +0x38 on Android); `DBStyle.SaveOrder` only appends a string, it does
 * not parse the id, so the product id is a valid order key.
 *
 * | ABI | RVA / file offset | anchor | replacement |
 * |---|---|---|---|
 * | arm64 | `0x15193B0` (Purchase) | 32 B | 28 B |
 * | armv7 | `0x114D10C` (Purchase) | 32 B | 28 B |
 * | x86_64 | `0x1327C53` (Purchase) | 32 B | 21 B |
 *
 * ### Site 2 — drop the "order already finished" gate in `CompletePurchase()`
 *
 * `CompletePurchase` starts with `if (DBStyle.IsOrderFinish(orderId)) return;`. Real Play
 * orders are unique per purchase, but our synthetic order id is the product id, so without
 * this the second purchase of the same tile (consumable gem/fund packs) would be silently
 * dropped.
 *
 * The generated code differs per ABI, so the guard is neutralised in the direction that
 * always reaches the grant:
 *
 * - arm64 `0x151A5F4`: `tbz w0, #0, grant` is replaced by `b grant` (0x14000003). Leaving a
 *   `nop` here would fall into the `mov w0, wzr; b return` "already finished" tail.
 * - armv7 `0x114E95C`: `bne finished` after `cmp r0, #0` is replaced by the A32 `mov r0,r0`
 *   NOP (0xE1A00000).
 * - x86_64 `0x1328D1A`: the 6-byte `jne finished` after `test al, al` is replaced by six
 *   `nop`s.
 *
 * | ABI | patched branch | anchor start | anchor | replacement |
 * |---|---|---|---|---|
 * | arm64 | `0x151A5F4` (inside `CompletePurchase` `0x151A518`) | `0x151A5E8` | 28 B | 28 B |
 * | armv7 | `0x114E95C` (inside `CompletePurchase` `0x114E868`) | `0x114E94C` | 32 B | 32 B |
 * | x86_64 | `0x1328D1A` (inside `CompletePurchase` `0x1328C4A`) | `0x1328D09` | 30 B | 30 B |
 *
 * Every anchor occurs exactly once per library (checked by byte search), and every
 * replacement is at most the length of its anchor (the hex patcher zero-pads the tail of the
 * Site 1 replacements, which is dead code after the unconditional branch).
 * `ignoreMissingTargetFiles` keeps a bundle that ships only one ABI split from failing on the
 * other path.
 *
 * ### Known limits
 *
 * - Client-side only. Anything that is reconciled against Sauce / Play on the server (or a
 *   real receipt) is outside this patch's reach; the grants themselves are local.
 * - Restore (`IAPManager.Restore` → `RestoreFinish` → `PurchaseSuccess`) still works but is
 *   irrelevant on a build without Play billing.
 * - `_validateReceipt` / `ValidateReceipt` are never reached, because `IAPManager.Purchase`
 *   is no longer called.
 */
private const val LIB_ARM64 = "lib/arm64-v8a/libil2cpp.so"
private const val LIB_ARM32 = "lib/armeabi-v7a/libil2cpp.so"
private const val LIB_X64 = "lib/x86_64/libil2cpp.so"

private val freeIapSites: HexPatchBuilder.() -> Unit = {
    // ── arm64-v8a ─────────────────────────────────────────────────────────────
    // 1. UIShopData.Purchase() @ 0x15193B0: purchaseKey -> this -> PurchaseSuccess.
    "FF 83 01 D1 FB 6B 01 A9 F9 63 02 A9 F7 5B 03 A9 F5 53 04 A9 F3 7B 05 A9 14 65 01 B0 15 51 01 D0" asPatternTo
        "F3 7B BF A9 F3 03 00 AA AE FC FF 97 E1 03 00 AA E0 03 13 AA F3 7B C1 A8 51 04 00 14" inFile LIB_ARM64

    // 2. UIShopData.CompletePurchase() @ 0x151A5F4: b grant (0x151A600) instead of tbz.
    "E1 03 14 AA E2 03 1F AA 86 15 E3 97 60 00 00 36 E0 03 1F 2A 40 00 00 14 68 50 01 90" asPatternTo
        "E1 03 14 AA E2 03 1F AA 86 15 E3 97 03 00 00 14 E0 03 1F 2A 40 00 00 14 68 50 01 90" inFile LIB_ARM64

    // ── armeabi-v7a (A32 / ARM, not Thumb; file offset == RVA) ─────────────────
    // 1. UIShopData.Purchase() @ 0x114D10C: purchaseKey -> this -> PurchaseSuccess.
    "F0 4F 2D E9 14 D0 4D E2 AC 54 9F E5 00 40 A0 E1 05 50 8F E0 00 00 D5 E5 00 00 50 E3 2E 00 00 1A" asPatternTo
        "10 40 2D E9 00 40 A0 E1 6B FA FF EB 00 10 A0 E1 04 00 A0 E1 10 40 BD E8 C8 05 00 EA" inFile LIB_ARM32

    // 2. UIShopData.CompletePurchase() @ 0x114E95C: NOP the IsOrderFinish bne.
    "05 10 A0 E1 00 20 A0 E3 AA 6B DC EB 00 00 50 E3 4D 00 00 1A 70 01 9F E5 05 10 A0 E1 00 20 A0 E3" asPatternTo
        "05 10 A0 E1 00 20 A0 E3 AA 6B DC EB 00 00 50 E3 00 00 A0 E1 70 01 9F E5 05 10 A0 E1 00 20 A0 E3" inFile LIB_ARM32

    // ── x86_64 (file offset == RVA) ───────────────────────────────────────────
    // 1. UIShopData.Purchase() @ 0x1327C53: purchaseKey -> this -> PurchaseSuccess.
    "55 41 57 41 56 41 55 41 54 53 48 83 EC 18 49 89 FE 80 3D FF 35 E4 02 00 0F 85 BB 00 00 00 48 8D" asPatternTo
        "53 48 89 FB E8 D2 F3 FF FF 48 89 C6 48 89 DF 5B E9 DC 0F 00 00" inFile LIB_X64

    // 2. UIShopData.CompletePurchase() @ 0x1328D1A: NOP the IsOrderFinish jne.
    "31 DB 48 89 C7 4C 89 EE 31 D2 E8 90 9B 8D FF 84 C0 0F 85 FF 00 00 00 48 8D 05 C9 30 DA 02" asPatternTo
        "31 DB 48 89 C7 4C 89 EE 31 D2 E8 90 9B 8D FF 84 C0 90 90 90 90 90 90 48 8D 05 C9 30 DA 02" inFile LIB_X64
}

@Suppress("unused")
val freeIapPatch = rawResourcePatch(
    name = "Free IAP",
    description = "Every real-money shop, mall and DLC tile is granted locally the moment you " +
        "tap it — no Play billing, no payment screen, no charge. Repeat purchases of the same " +
        "tile keep working. Client-side only.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_BROTATO)

    // PairIP force-exits any re-signed build before the game code runs.
    dependsOn(pairipBypassPatch)

    dependsOn(hexPatch(ignoreMissingTargetFiles = true, block = freeIapSites))
}
