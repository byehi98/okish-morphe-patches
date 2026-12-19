package app.lemmings.patches.iap

import app.lemmings.patches.shared.Constants.COMPATIBILITY_LEMMINGS
import app.lemmings.patches.shared.NativeBytePatcher
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.rawResourcePatch
import java.io.File

/**
 * Lemmings: Puzzle Survival 9.6.2 · **Native Grant Hook** — store taps grant
 * the tapped item through the game's OWN reward chain, with Unity IAP never
 * entered at all, and the native fail-popup dispatcher is RET-killed (folded
 * inline dependency, single listing entry).
 *
 * **Scope for 9.6.2: arm64-v8a + armeabi-v7a.** The 9.6.2 APKCube `.apks`
 * bundle ships base + `split_config.arm64_v8a.apk` +
 * `split_config.armeabi_v7a.apk` (versionCode 8072), and both native splits
 * are patched. All four anchors on both ABIs are byte-identical to 9.5.1; only
 * the absolute file offsets moved with the new build:
 *   * arm64: hook **0x1F2F720**, target **0x1F33B04**,
 *     popup A1 **0x1FAEF60**, popup A2 **0x1FAC704**
 *     (9.5.1 was 0x1EED5DC / 0x1EEEE50, 0x1F6B640 / 0x1F68FBC)
 *   * armv7: hook **0x116CD40**, target **0x1172510**,
 *     popup A1 **0x120CCC4**, popup A2 **0x1209ABC**
 *     (9.5.1 was 0x11424B0 / 0x1144448, 0x11E09C4 / 0x11DDA78)
 *
 * Rebase method for 9.6.2: Il2CppDumper (metadata v39) resolved every method
 * directly from libil2cpp.so + global-metadata.dat; the branch-write anchors
 * and read-only guards were then byte-verified with capstone on both ABIs.
 * 9.6.2 arm64 lib md5 `42456c0ed1c346ba48d2dad6c9ef5dc0` (71,733,312 bytes,
 * VA = file + 0x4000); 9.6.2 armv7 lib md5
 * `c5b9f5fc64194a513b5da509c3af12ee` (60,496,868 bytes, VA == file offset).
 * Because the functions themselves moved, both hook→target relative branches
 * were re-encoded (`0x43E4` on arm64, `0x57D0` on armv7) and are verified
 * against the resolved target entry.
 *
 * Why the tap-path hijack (full analysis in
 * `analysis/com.sadpuppy.lemmings/notes/native-grant-hook.md`):
 *
 * Forged Google-Play purchases DO reach Unity IAP's `onPurchasesUpdated`, but
 * the Unity IAP 4.x C# layer silently drops them (Cpp2IL strips the callback
 * bodies — there is nothing to convince). Forging further is a dead end, so
 * the hook reroutes the tap itself:
 *
 * ```
 * BEFORE: tap → StoreElementController::IAPPurchase → Unity IAP
 *              → (billing sheet / forged receipt / server validation) → …
 * AFTER:  tap → IAPPurchase (first instr) → b PurchaseCompleted
 *              → ShowRewardReceipt → ApplyReward
 *              → RewardHandlerCurrency::HandleReward → GRANT
 * ```
 *
 * ============================================================================
 * TARGET — `RockCakes.Store.StoreElementController::IAPPurchase` (md16158)
 * ============================================================================
 * * The EXACT hook the real-money store button invokes on tap (2-arg
 *   overload `(this, bool)` — the second argument is unused by the hooked
 *   target).
 * * arm64 file offset **0x1F2F720** for 9.6.2 (9.5.1 was 0x1EED5DC;
 *   `VA = file + 0x4000`, lib md5 `42456c0ed1c346ba48d2dad6c9ef5dc0`).
 *   Entry words `FE 5F BD A9 / F6 57 01 A9 / F4 4F 02 A9`
 *   (`stp x30,x23,[sp,#-0x30]! ; stp x22,x21,[sp,#0x10] ; stp x20,x19,[sp,#0x20]`).
 *   Patch: word0 → `F9 10 00 14` — arm64 `b #0x1F33B04`, the entry of
 *   `PurchaseCompleted` (takes only `this`). Encoding check:
 *   `0x14000000 | ((0x1F33B04 − 0x1F2F720) >> 2) = 0x14000000 | 0x10F9`
 *   — capstone-verified. Relative branch.
 * * Both hook into the method BEFORE its own `push`, so `x0` is still the
 *   controller instance and `x30` the caller's return address; the target
 *   builds and pops its own frame. Convention preserved: the target's internal
 *   null-guards always pass on a tappable button, and the old IAPPurchase body
 *   (analytics / mute UI prep) never runs.
 *
 * ============================================================================
 * READ-ONLY GUARD — `PurchaseCompleted` prologue (no write)
 * ============================================================================
 * * arm64: 16 bytes at **0x1F33B04** must read
 *   `FF 43 01 D1 FE 13 00 F9 F6 57 03 A9 F4 4F 04 A9`
 *   (`sub sp,sp,#0x50 ; str x30,[sp,#0x20] ; stp x22,x21,… ; stp x20,x19,…`).
 *   Verified byte-identical at the 9.6.2 address.
 * * Checked BEFORE the branch write: if the grant target drifted layout,
 *   patching the caller blind would jump into garbage — fail loudly instead.
 *
 * ============================================================================
 * FOLDED DEPENDENCY — native fail-popup RET (popup-kill.md TARGET A/B)
 * ============================================================================
 * The `RockCakes.Purchases` fail-popup dispatcher and its leaf popup get the
 * same entry→return treatment via an inline `dependsOn(rawResourcePatch{…})`
 * (CrossyRoad/DeadTrigger shape) so grant hook + popup kill ship as ONE
 * listing entry ("Lemmings: Native Grant Hook") and the patcher applies the
 * native edit before this patch.
 *
 * * PRIMARY: `RockCakes.Purchases.PurchaseReceiptManager::ShowPurchaseFailedPopup`
 *   — the CENTRAL fail-popup dispatcher (8 UI call sites converge here).
 *   * arm64 file offset **0x1FAEF60** for 9.6.2 (9.5.1 was 0x1F6B640),
 *     entry `FE 4F BF A9 F3 03 00 AA E0 03 1F AA`.
 *     word0 → `C0035FD6` (`ret`).
 * * BACKUP: `RockCakes.Purchases.PurchaseFailedPopupController::ShowPurchaseFailedPopup`
 *   — leaf, 1 caller (the dispatcher's tail-call `b`).
 *   * arm64 file offset **0x1FAC704** for 9.6.2 (9.5.1 was 0x1F68FBC),
 *     12-B anchor `FE0F1DF8 F65701A9 F44F02A9` (word3 is an `adrp`,
 *     excluded); word0 → `C0035FD6`. Byte-identical prologue at the 9.6.2
 *     address.
 * * 9.6.2 dispatcher→leaf distance is 0x3208; the tail-call `b` from A1 to A2
 *   is unchanged in the lib and is never reached after the A1 `ret` write.
 * * Neither anchor matches on an ABI → loud [PatchException], never a blind
 *   write.
 *
 * Success/popups provably untouched: `ShowRewardReceipt` (all 3 overloads),
 * `ApplyReward`, `ProcessPurchase` and the VIP pair are separate methods, and
 * the writes are 4 bytes each at fixed file offsets. The reward claim popup is
 * deliberately kept — it is the grant mechanism visible to the user (no
 * runtime logging added: the grant is device-visible via the popup + HUD
 * balance change; only the FAIL popup pair dies).
 *
 * Delivery: top-level `rawResourcePatch` (pure-native shape, same as
 * `lemmingsVipUnlockPatch`) with the popup kill as an inline dependency,
 * ONE listing entry "Lemmings: Native Grant Hook", RAW_ONLY forces lib/
 * extraction so both `get(…)` calls resolve.
 *
 * Device test: open the store, tap a real-money item (e.g. `gold12k`) →
 * the game's reward claim popup (NOT Play billing) + currency/egg grant in
 * the HUD; logcat shows NO `FireFailedPurchase` / `ProcessPurchase`, and a
 * failed checkout (if ever reached) shows no fail popup. Same on arm64 and on
 * an armeabi-v7a-only device.
 */
@Suppress("unused")
val lemmingsNativeGrantHookPatch = rawResourcePatch(
    name = "Lemmings: Native Grant Hook",
    description = "Store items grant instantly when tapped, through the game's own reward system — no purchase flow is ever started, nothing is charged, and purchase-failure popups are removed.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_LEMMINGS)

    // ── Folded native fail-popup kill: inline dependency so PatchLoader
    //    never lists it separately (CrossyRoad shape). ──
    dependsOn(
        rawResourcePatch(
            name = "Lemmings native fail-popup kill",
            description = "Removes the purchase-failure popup. Runs as part of Lemmings: Native Grant Hook.",
            default = true,
        ) {
            compatibleWith(COMPATIBILITY_LEMMINGS)

            execute {
                var patchedAbis = 0
                for (abi in LemmingsGrantAbi.all) {
                    val lib = get("lib/${abi.id}/libil2cpp.so", true)
                    if (!lib.exists()) {
                        println("Lemmings native popup kill: lib/${abi.id}/libil2cpp.so absent — skipping ABI.")
                        continue
                    }
                    applyPopupAnchor(lib, abi)
                    patchedAbis++
                }
                warnUnsupportedAbis("Lemmings native popup kill") { path ->
                    get(path, true)
                }
                if (patchedAbis == 0) {
                    throw PatchException(
                        "Lemmings native popup kill: no libil2cpp.so found in any supported ABI " +
                            "split (arm64-v8a, armeabi-v7a) — unexpected split layout?",
                    )
                }
            }
        },
    )

    execute {
        var patchedAbis = 0
        for (abi in LemmingsGrantAbi.all) {
            val lib = get("lib/${abi.id}/libil2cpp.so", true)
            if (!lib.exists()) {
                println("Lemmings native grant hook: lib/${abi.id}/libil2cpp.so absent — skipping ABI.")
                continue
            }
            applyGrantHook(lib, abi)
            patchedAbis++
        }
        warnUnsupportedAbis("Lemmings native grant hook") { path ->
            get(path, true)
        }
        if (patchedAbis == 0) {
            throw PatchException(
                "Lemmings native grant hook: no libil2cpp.so found in any supported ABI split " +
                    "(arm64-v8a, armeabi-v7a) — unexpected split layout?",
            )
        }
    }
}

/**
 * Logs a loud warning when an ABI split is present but has no verified 9.6.2
 * anchors. The patch leaves that lib untouched (never a blind write) so the
 * user knows that ABI is unpatched instead of silently assuming all are
 * covered.
 */
private fun warnUnsupportedAbis(tag: String, resolve: (String) -> java.io.File) {
    for (abiId in LemmingsGrantAbi.unsupported) {
        val lib = runCatching { resolve("lib/$abiId/libil2cpp.so") }.getOrNull() ?: continue
        if (lib.exists()) {
            println(
                "$tag: WARNING lib/$abiId/libil2cpp.so is present but 9.6.2 $abiId offsets " +
                    "are not derived — this ABI is left UNPATCHED.",
            )
        }
    }
}

/**
 * Per-ABI anchor set for the tap-path grant hook: the branch site, the
 * read-only guard on the grant target, and the fail-popup pair + return idiom.
 */
private class LemmingsGrantAbi(
    val id: String,
    val versionNote: String,
    /** `StoreElementController::IAPPurchase` entry (word0 is replaced). */
    val hookOffset: Long,
    val hookOrig: String,
    val hookBranch: String,
    /** `StoreElementController::PurchaseCompleted` prologue (read-only guard). */
    val targetOffset: Long,
    val targetExpected: String,
    /** Fail-popup dispatcher (A1) — tried first. */
    val popupPrimaryOffset: Long,
    val popupPrimaryOrig: String,
    /** Fail-popup leaf (A2) — used when A1 drifted. */
    val popupBackupOffset: Long,
    val popupBackupOrig: String,
    /** Entry→return idiom for this ISA. */
    val retStub: String,
) {
    companion object {
        /** 9.6.2 arm64 (md5 42456c0ed1c346ba48d2dad6c9ef5dc0, VA = file + 0x4000). */
        val ARM64 = LemmingsGrantAbi(
            id = "arm64-v8a",
            versionNote = "9.6.2 arm64 (Il2CppDumper v39 offsets)",
            hookOffset = 0x1F2F720L,
            hookOrig = "FE5FBDA9F65701A9F44F02A9",
            hookBranch = "F9100014", // b #0x1F33B04
            targetOffset = 0x1F33B04L,
            targetExpected = "FF4301D1FE1300F9F65703A9F44F04A9",
            popupPrimaryOffset = 0x1FAEF60L,
            popupPrimaryOrig = "FE4FBFA9F30300AAE0031FAA",
            popupBackupOffset = 0x1FAC704L,
            popupBackupOrig = "FE0F1DF8F65701A9F44F02A9",
            retStub = "C0035FD6", // ret
        )

        /**
         * 9.6.2 armeabi-v7a (md5 c5b9f5fc64194a513b5da509c3af12ee, VA == file
         * offset). ARM state (A32), not Thumb: every prologue starts `E9…`.
         *
         * All four anchors are byte-identical to 9.5.1; the function layout
         * moved, so the hook→target branch was re-encoded for the new distance
         * (`b #0x1172510` from 0x116CD40 is `F21500EA`).
         */
        val ARM32 = LemmingsGrantAbi(
            id = "armeabi-v7a",
            versionNote = "9.6.2 armeabi-v7a (Il2CppDumper v39 offsets)",
            hookOffset = 0x116CD40L,
            hookOrig = "F0412DE908D04DE2",
            hookBranch = "F21500EA", // b #0x1172510
            targetOffset = 0x1172510L,
            targetExpected = "F04B2DE910D04DE2",
            popupPrimaryOffset = 0x120CCC4L,
            popupPrimaryOrig = "10402DE90040A0E10000A0E3",
            popupBackupOffset = 0x1209ABCL,
            popupBackupOrig = "F0412DE908D04DE2",
            retStub = "1EFF2FE1", // bx lr
        )

        /** Both 9.6.2 ABI splits are supported. */
        val all = listOf(ARM64, ARM32)

        /** ABIs whose 9.6.2 offsets are not derived yet — none. */
        val unsupported = emptyList<String>()
    }
}

/**
 * Applies the tap-path branch for one ABI: verify the `PurchaseCompleted`
 * prologue (read-only), then swap the `IAPPurchase` head instruction for the
 * relative branch. Throws [PatchException] with NO write if either guard
 * fails — a moved build must fail loudly, never corrupt the lib.
 */
private fun applyGrantHook(lib: File, abi: LemmingsGrantAbi) {
    val tag = "Lemmings native grant hook [${abi.id}]"
    println("$tag: patching ${lib.name} (${lib.length()} bytes; ${abi.versionNote})")

    // Read-only guard on the branch landing site (the actual grant method).
    NativeBytePatcher.verify(
        lib,
        abi.targetOffset,
        abi.targetExpected,
        "PurchaseCompleted prologue (grant target)",
        tag,
        "branch redirect aborted.",
    )

    // Branch redirect at the tap entry.
    if (!NativeBytePatcher.apply(
            lib,
            abi.hookOffset,
            abi.hookOrig,
            abi.hookBranch,
            "StoreElementController::IAPPurchase (tap entry)",
            tag,
        )
    ) {
        throw PatchException(
            "$tag: tap-entry anchor mismatch (file 0x${abi.hookOffset.toString(16)}). " +
                "libil2cpp.so layout changed — unsupported app version?",
        )
    }
}

/**
 * Applies the fail-popup entry→return for one ABI: primary dispatcher first,
 * leaf backup if the primary anchor drifted. Throws [PatchException] (no write)
 * if neither anchor matches — a moved build must fail loudly, never corrupt the
 * lib.
 */
private fun applyPopupAnchor(lib: File, abi: LemmingsGrantAbi) {
    val tag = "Lemmings native popup kill [${abi.id}]"
    println("$tag: patching ${lib.name} (${lib.length()} bytes)")

    if (NativeBytePatcher.apply(
            lib,
            abi.popupPrimaryOffset,
            abi.popupPrimaryOrig,
            abi.retStub,
            "ShowPurchaseFailedPopup dispatcher (A1)",
            tag,
        )
    ) {
        return
    }
    println("$tag: primary anchor mismatch — trying backup leaf site.")
    if (NativeBytePatcher.apply(
            lib,
            abi.popupBackupOffset,
            abi.popupBackupOrig,
            abi.retStub,
            "ShowPurchaseFailedPopup leaf (A2)",
            tag,
        )
    ) {
        return
    }
    throw PatchException(
        "$tag: NEITHER anchor matched " +
            "(A1 file 0x${abi.popupPrimaryOffset.toString(16)}, " +
            "A2 file 0x${abi.popupBackupOffset.toString(16)}). " +
            "libil2cpp.so layout changed — unsupported app version?",
    )
}
