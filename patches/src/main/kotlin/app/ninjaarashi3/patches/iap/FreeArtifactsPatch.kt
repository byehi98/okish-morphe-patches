package app.ninjaarashi3.patches.iap

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi3.patches.shared.AbiEdits
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3
import app.ninjaarashi3.patches.shared.NativeAnchor
import app.ninjaarashi3.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 3 1.8 · **Free Artifacts** — the artifact screen's buy button unlocks the
 * selected artifact directly, with no Google Play Billing sheet and no payment.
 *
 * ----------------------------------------------------------------------------
 * WHY THE OTHER IAP PATCHES DO NOT COVER THIS
 * ----------------------------------------------------------------------------
 * The artifact screen is `ArtifactManager` (artifact/pet tabs, `ArtifactSlot[]`, price
 * text, fragment progress). Its buy button runs:
 *
 * ```
 * ArtifactManager.BuyArtifact()
 *   → ArtifactInfo.get_SaveId()                      // e.g. "ATF_01"
 *   → IAPController.BuyArtifact(string saveId)       // ← this method
 *       → String.Concat("com.bpg.ninjaarashi3.", saveId)
 *       → IAPController.MakePurchase(productId)      // → StoreController → Play Billing
 * ```
 *
 * `Free In-App Purchases` / `Free Store Purchases` / `Free IAP Entries` redirect the
 * `ShopPanel` and `IAPController.Buy*` thunks of the gem / no-ads / chapter / daily /
 * battle-pass / equipment / flash-sale products, but `IAPController.BuyArtifact` is a
 * different entry: it is reached only from the artifact screen, never from those
 * wrappers, so tapping an artifact still opened the Play sheet.
 *
 * ----------------------------------------------------------------------------
 * THE REDIRECT
 * ----------------------------------------------------------------------------
 * `IAPController.BuyArtifact` already ends with the product id in `x0/r0` and then
 * tail-calls `MakePurchase`. The last two instructions are rewritten so the same
 * already-computed product id is handed to the game's **own local unlock path**
 * instead of the store:
 *
 * ```
 *                     ; x0 = "com.bpg.ninjaarashi3." + saveId   (String.Concat, unchanged)
 * - mov  x0, x19      ; old: x0 = this (IAPController)
 * + mov  x1, xzr      ; keep x0 = productId, method info = null (the game's own call
 *                     ;      sites pass null for this static method's MethodInfo)
 *   ldp  x20, x19, [sp, #0x20]
 *   ldp  x22, x21, [sp, #0x10]
 *   ldr  x30, [sp], #0x30
 * - b    MakePurchase  ; old: → Unity IAP → Google Play Billing
 * + b    UnlockArtifactProduct ; 0x1EEAB98 (arm64) / 0x117A220 (v7a)
 * ```
 *
 * `IAPController.UnlockArtifactProduct(productId)` is exactly what
 * `OnPurchasePendingHandler` calls when a real artifact purchase succeeds:
 * `TryGetArtifactSaveId` (prefix `com.bpg.ninjaarashi3.` then `atf…`) →
 * `ArtifactProgress.TryGetArtifactData` → `ArtifactProgress.UnlockArtifact` (writes the
 * save and fires `ArtifactProgress.ProgressChanged`, which the artifact screen listens
 * to) → log + `AudioManager.PlayVFXMusicUI`. No store, no receipt, no `IAPReceiptGuard`.
 *
 * ABI register mapping of the same two instructions:
 * - arm64: `mov x1, xzr` (`e1031faa`) + `b UnlockArtifactProduct` (`1f000014`)
 * - v7a  : `mov r1, #0`  (`0010a0e3`) + `b UnlockArtifactProduct` (`230000ea`)
 *
 * Everything else in the method (class-init check, literal prefix load,
 * `String.Concat`) stays byte-identical, so any caller passing any save id keeps
 * working.
 *
 * ============================================================================
 * WHAT IS NOT PATCHED
 * ============================================================================
 * The legacy 8-artifact panel (`ArtifactPanel` → `IAPManager.BuyArtifact_1..8`,
 * store ids `a1`..`a8`) and the artifact *flash sale* (`IAPController.BuyArtifactFlashSale`)
 * are separate paths; the flash sale is already redirected by `Free IAP Entries`.
 *
 * ============================================================================
 * OFFSETS
 * ============================================================================
 * `arm64-v8a`: `fileOffset = rva - 0x4000`. `armeabi-v7a`: `fileOffset = rva`; the lib
 * is **A32, not Thumb**. Each verify window occurs exactly once per library, so a
 * shifted build fails with **zero bytes written**.
 */
private const val PATCH_NAME = "Ninja Arashi 3 free artifacts"

private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "IAPController.BuyArtifact -> IAPController.UnlockArtifactProduct",
        rva = 0x1eeab08,
        fileOffset = 0x1ee6b08,
        // mov x1,x0 ; mov x0,x19 ; ldp x20,x19,[sp,#0x20] ; ldp x22,x21,[sp,#0x10] ;
        // ldr x30,[sp],#0x30 ; b MakePurchase(0x1ee9824)
        verifyHex = "e10300aae00313aaf44f42a9f65741a9fe0743f842fbff17",
        // mov x1,x0 ; mov x1,xzr ; (restore x19..x22/x30) ; b UnlockArtifactProduct(0x1eeab98)
        replacementHex = "e10300aae1031faaf44f42a9f65741a9fe0743f81f000014",
    ),
)

private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "IAPController.BuyArtifact -> IAPController.UnlockArtifactProduct",
        rva = 0x117a180,
        fileOffset = 0x117a180,
        // mov r1,r0 ; mov r0,r4 ; pop {r4,r5,r6,lr} ; b MakePurchase(0x1178b44) ; <literal>
        verifyHex = "0010a0e10400a0e17040bde86cfaffea467e8702",
        // mov r1,r0 ; mov r1,#0 ; pop {r4,r5,r6,lr} ; b UnlockArtifactProduct(0x117a220) ; <literal>
        replacementHex = "0010a0e10010a0e37040bde8230000ea467e8702",
    ),
)

@Suppress("unused")
val ninjaArashi3FreeArtifactsPatch = rawResourcePatch(
    name = "Free Artifacts",
    description = "The artifact screen's buy button unlocks the selected artifact " +
        "directly through the game's own save path instead of opening Google Play " +
        "Billing, so IAP artifacts are granted for free. Works offline.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_NINJA_ARASHI_3)

    execute {
        applyNativeEdits(
            patchName = PATCH_NAME,
            targets = listOf(
                AbiEdits("arm64-v8a", ARM64_ANCHORS),
                AbiEdits("armeabi-v7a", ARM32_ANCHORS),
            ),
        )
        println(
            "$PATCH_NAME: IAPController.BuyArtifact now unlocks the computed artifact " +
                "product id locally on every shipped ABI (static in-place edit, no " +
                "billing, no launch code).",
        )
    }
}
