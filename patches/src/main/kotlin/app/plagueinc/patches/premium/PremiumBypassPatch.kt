package app.plagueinc.patches.premium

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.bytecodePatch
import app.plagueinc.patches.shared.Constants.COMPATIBILITY_PLAGUEINC

/**
 * Forces the app into premium mode.
 *
 * 1.28.2 keeps the premium flag in `PurchaseManager.isPremium:Z`, read by the
 * public `isPremium()Z` accessor (fast-forward gate, menu lock buttons,
 * difficulty gates, Cure Mode SKU selection). Setting the field right after
 * the super constructor call makes every Java-side premium check return true.
 *
 * The write is inserted at index 1 (immediately after `invoke-direct {p0},
 * Ljava/lang/Object;-><init>()V`) because touching `this` before the super
 * constructor call fails dex verification.
 */
@Suppress("unused")
val plagueIncPremiumBypassPatch = bytecodePatch(
    name = "Plague Inc. Premium",
    description = "Unlocks all premium features and disables premium prompts.",
    default = true
) {
    compatibleWith(COMPATIBILITY_PLAGUEINC)

    execute {
        PurchaseManagerInitFingerprint.method.addInstructions(
            1,
            """
            const/4 v0, 0x1
            iput-boolean v0, p0, Lcom/miniclip/plagueinc/PurchaseManager;->isPremium:Z
            """.trimIndent()
        )
    }
}
