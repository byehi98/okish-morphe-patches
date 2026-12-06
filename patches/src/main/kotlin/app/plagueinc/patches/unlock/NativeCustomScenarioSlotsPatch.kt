package app.plagueinc.patches.unlock

import app.morphe.patches.all.misc.hex.hexPatch
import app.morphe.patcher.patch.rawResourcePatch
import app.plagueinc.patches.shared.Constants.COMPATIBILITY_PLAGUEINC

/**
 * The custom-scenario slot capacity is decided *inside the native engine*, not
 * in Java:
 *
 *   CustomScenariosManager::GetFreeSlotIndex()  -> MaxSlots()
 *   CustomScenariosManager::MaxSlots()          -> tier == 3 ? 8 : (tier == 2 ? 2 : 1)
 *   CustomScenariosManager::MaxDownloads()      -> tier == 3 ? INT_MAX : ...
 *
 * and `tier` comes from `UnlockManager::CustomScenarioSlotUnlockTier()`, which
 * only looks at the engine's own in-memory purchase registry:
 *
 *   WasPurchased("cust_scen_b") || WasPurchased("cust_scen_c") -> 3
 *   WasPurchased("cust_scen_a")                                -> 2
 *   otherwise                                                  -> 1
 *
 * The Java-side stubs in the other unlock patches only change what the UI
 * draws (8 slot tiles). They do not change the engine, so every download into
 * slot 2..8 is rejected by
 * `OnlineScenariosHandler::OnlineScenariosCanDownload` ->
 * `GetFreeSlotIndex() == -1` and `OnlineScenarios::PrepareToPlay` then returns
 * false *silently* - which is exactly the "download does nothing" symptom.
 *
 * This patch rewrites the function prologue of
 * `UnlockManager::CustomScenarioSlotUnlockTier` to `return 3`, for both ABIs.
 *
 * 1.28.2 symbols (still exported, so re-derive with `readelf -sW`):
 *   arm64-v8a  _ZNK13UnlockManager28CustomScenarioSlotUnlockTierEv @ 0x93c10c (84 bytes)
 *   armeabi-v7a _ZNK13UnlockManager28CustomScenarioSlotUnlockTierEv @ 0x8b03d8 (96 bytes, ARM mode)
 */
@Suppress("unused")
val plagueIncNativeCustomScenarioSlotsPatch = rawResourcePatch(
    name = "Plague Inc. Native Custom Scenario Slots",
    description = "Forces the native engine to report custom scenario slot tier 3 (8 slots, unlimited downloads).",
    default = true
) {
    compatibleWith(COMPATIBILITY_PLAGUEINC)

    dependsOn(
        hexPatch(
            ignoreMissingTargetFiles = true,
            block = {
                // ── arm64-v8a ────────────────────────────────────────────────
                // @0x93c10c
                //   stp x29, x30, [sp, #-0x10]!
                //   mov x29, sp
                //   adrp x1, <"cust_scen_b">
                //   add  x1, x1, #imm
                // -> mov w0, #3 ; ret ; nop ; nop
                "fd 7b bf a9 fd 03 00 91 e1 cb ff b0 21 80 20 91" asPatternTo
                    "60 00 80 52 c0 03 5f d6 1f 20 03 d5 1f 20 03 d5" inFile
                    "lib/arm64-v8a/libPlagueIncAndroidNative.so"

                // ── armeabi-v7a (ARM mode) ───────────────────────────────────
                // @0x8b03d8
                //   push {r4, sl, fp, lr}
                //   add  fp, sp, #8
                //   ldr  r1, [pc, #0x44]
                //   add  r1, pc, r1
                //   bl   <PurchasedWrapper>
                // -> mov r0, #3 ; bx lr ; nop ; nop
                "10 4c 2d e9 08 b0 8d e2 44 10 9f e5 01 10 8f e0" asPatternTo
                    "03 00 a0 e3 1e ff 2f e1 00 00 a0 e1 00 00 a0 e1" inFile
                    "lib/armeabi-v7a/libPlagueIncAndroidNative.so"
            }
        )
    )
}
