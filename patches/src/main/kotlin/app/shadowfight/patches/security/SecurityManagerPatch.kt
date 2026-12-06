package app.shadowfight.patches.security

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.removeInstructions
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.string
import app.shadowfight.patches.shared.Constants.COMPATIBILITY_SHADOW_FIGHT_2
import com.android.tools.smali.dexlib2.AccessFlags

/**
 * Shadow Fight 2 anti-tamper bypass (DEX layer A).
 *
 * ============================================================
 * WHAT THE CHECK DOES
 * ============================================================
 * `com.nekki.utils.security.SecurityManager` is the DEX half of SF2's tamper detection. The C#
 * side (`SUProxy`) enables the individual checks and calls `StartCheckLicense()` ->
 * `VerifyStep()`, which runs signing-certificate, installer-id, debug, emulator and
 * "pirate app installed" checks. On the FIRST failure it calls
 * `NotifyOnFailed(SecurityCheckError)`; on success `NotifyOnSuccess()`.
 *
 * Both are pure signal methods that forward to Unity:
 *
 *    NotifyOnFailed(err)  -> Reset(); UnitySendMessage("[SUProxy]", "ORF", err.GetId())
 *    NotifyOnSuccess()    -> Reset(); UnitySendMessage("[SUProxy]", "ORS", "")
 *
 * `"ORF"` / `"ORS"` occur only in this one class in the whole DEX, and the C# receivers are
 * `SUProxy.ORF` (error id -> kill/block) and `SUProxy.ORS` (all good).
 *
 * ============================================================
 * THE PATCH
 * ============================================================
 * The body of `NotifyOnFailed` is replaced with `NotifyOnSuccess()`, so every failed
 * signature / installer / debug / emulator / pirate check is reported to Unity as a success
 * ("ORS"). `Reset()` still runs (inside `NotifyOnSuccess`), which keeps the `_Verify*` flags in
 * the same post-notify state as the real methods.
 *
 * The `Enable*` / `Verify*` / `StartCheckLicense` methods are deliberately left untouched: C#
 * still drives the state machine, it just never sees a failure. ABI-independent, one hook, and
 * it also neutralises the C# LVL path that is gated on the same signal.
 *
 * Smali (analysis/shadow-fight-2/smali/dex6/com/nekki/utils/security/SecurityManager.smali:177):
 * `.method public static NotifyOnFailed(Lcom/nekki/utils/security/enums/SecurityCheckError;)V`
 * `.registers 3` -> p0 = v2 (the error id). The replacement touches no registers, so no
 * register budget is needed.
 */
object SecurityNotifyOnFailedFingerprint : Fingerprint(
    definingClass = "Lcom/nekki/utils/security/SecurityManager;",
    name = "NotifyOnFailed",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "V",
    parameters = listOf("Lcom/nekki/utils/security/enums/SecurityCheckError;"),
    // Ordered as they appear in the smali body: const-string "[SUProxy]" then const-string "ORF".
    filters = listOf(
        string("[SUProxy]"),
        string("ORF"),
    ),
)

@Suppress("unused")
val shadowFight2AntiTamperPatch = bytecodePatch(
    name = "Shadow Fight 2 Anti-Tamper",
    description = "Disables Shadow Fight 2's DEX anti-tamper: every failed signature, installer-id, " +
        "debug, emulator and pirate-app check is reported to Unity as a success, so a re-signed " +
        "or sideloaded build starts normally.",
    default = true
) {
    compatibleWith(COMPATIBILITY_SHADOW_FIGHT_2)

    execute {
        // Full body replacement: the original UnitySendMessage("[SUProxy]", "ORF", id) chain must
        // never run, and no instruction of it is worth keeping.
        val method = SecurityNotifyOnFailedFingerprint.method
        method.removeInstructions(0, method.implementation!!.instructions.size)
        method.addInstructions(
            0,
            """
            # Report success ("ORS") instead of the failure ("ORF") the checks detected.
            # NotifyOnSuccess() calls Reset() first, exactly like the original body did.
            invoke-static {}, Lcom/nekki/utils/security/SecurityManager;->NotifyOnSuccess()V
            return-void
            """.trimIndent()
        )
    }
}
