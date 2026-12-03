package app.playdigious.tmnt.patches.pairip

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.removeInstructions
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.playdigious.tmnt.patches.shared.Constants.COMPATIBILITY_TMNT

/**
 * **TMNT: Shredder's Revenge — PairIP bypass (L1).**
 *
 * 1.2.22 is the first version that ships **PairIP v2** (`com.pairip.*` in
 * `classes2.dex`, `libpairipcore.so` in the arm64 split, 18 `.IAP` VM programs
 * in `assets/`). On a re-signed build the startup program
 * (`assets/joh9yLOgzNzERVmQ`) cannot be decrypted and `executeVM` faults inside
 * `libpairipcore.so` (verified on Waydroid/houdini: `SIGSEGV`, `SEGV_ACCERR`,
 * aborted by the VM's FNV-1a opcode handler). The VM is therefore never allowed
 * to run.
 *
 * Hooks:
 *
 * | method | body | why |
 * |---|---|---|
 * | `StartupLauncher.launch()` | vault materialisation + `return-void` | the VM program is the boot crash; it is also the only writer of the 1,561 static vault strings |
 * | `SignatureCheck.verifyIntegrity(Context)` | `return-void` | kills `SignatureTamperedException` on re-sign |
 * | `SignatureCheck.verifySignatureMatches(String)` | `return true` | native/JNI variant of the same gate |
 * | `LicenseClient.checkLicense(Context)` | `return-void` | outermost Play licence entry |
 * | `LicenseClient$1.run()` | `return-void` | the delayed `System.exit(0)` |
 * | `LicenseActivity.onStart()` | `return-void` | paywall screen inert |
 * | 15 virtualised `onReceive` receivers | `return-void` | entire bodies live in signature-keyed VM assets |
 * | `ActivityChooserModel$PersistHistoryAsyncTask.doInBackground` | `return null` | same |
 * | `VMRunner$1.run()` | `return-void` | scheduled VM checkpoint |
 *
 * ## String vault
 *
 * The startup program restores 32 field-only obfuscated classes (1,561
 * `public static String` fields that no DEX code ever assigns). With the VM
 * gone every consumer would see `null`. `VaultStrings.kt` installs the values
 * instead: the ones recoverable from the Xamarin Java Callable Wrapper glue in
 * the same APK (the 3 assembly names in `MonoPackageManager_Resources`, the
 * `__md_methods` signatures and managed type names used by
 * `mono.android.Runtime.register` / `TypeManager.Activate`, the empty-string
 * activation signatures) are real, the remaining fields get their own unique
 * field reference, which is non-null and inert.
 *
 * Consumer coverage is tuned to this APK: unlike Brotato (IL2CPP), TMNT is a
 * Xamarin/MonoGame app, so the assembly names are *required* — a wrong value
 * there stops the managed runtime from loading `Xamarin.AndroidX.Core`,
 * `Xamarin.GooglePlayServices.Games` or
 * `Xamarin.GooglePlayServices.Measurement.Api`.
 */
@Suppress("unused")
val tmntPairipBypassPatch = bytecodePatch(
    name = "Bypass PairIP signature & license check",
    description = "Neutralises the PairIP v2 signature gate (SignatureTamperedException) and the " +
        "Play licence flow (service bind, signed-response validation, paywall and its delayed " +
        "System.exit), restores the obfuscated string vault and defuses the virtualised broadcast " +
        "receivers so a re-signed TMNT build launches. Required for every other TMNT patch.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_TMNT)

    execute {
        // T0 — boot crash + the only writer of the PairIP string vault.
        PairipStartupLauncherFingerprint.method.addInstructions(0, buildVaultMaterialisation())

        // T1 — re-sign gate, DEX path.
        PairipVerifyIntegrityFingerprint.method.addInstructions(0, "return-void")

        // T2 — re-sign gate, JNI callback path.
        PairipVerifySignatureMatchesFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, 0x1
                return v0
            """.trimIndent(),
        )

        // T3 — Play licence entry: no bind, no response validation, no paywall.
        PairipCheckLicenseFingerprint.method.addInstructions(0, "return-void")

        // T4 — the delayed System.exit(0) action.
        PairipExitActionFingerprint.method.addInstructions(0, "return-void")

        // T5 — paywall activity, inert if something else launches it.
        PairipLicenseActivityOnStartFingerprint.method.addInstructions(0, "return-void")

        // T6 — receivers whose whole body is a VM program.
        VirtualizedReceiverFingerprints.all.forEach { fingerprint ->
            fingerprint.method.addInstructions(0, "return-void")
        }

        // T7 — the one virtualised method that is not void.
        PairipPersistHistoryFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, 0x0
                return-object v0
            """.trimIndent(),
        )

        // T8 — scheduled VM checkpoint.
        PairipVmRunnerRunnableFingerprint.method.addInstructions(0, "return-void")

        // T9 — methods virtualised through a static `Method` field. The VM filled
        // those fields; on a re-signed build they are null and the first callback
        // (`MainActivity.onCreate`) dies with an NPE. The pre-PairIP 1.2.20 build
        // still has the real bodies, so restore them verbatim.
        restoreBody(
            ReflectivelyVirtualizedFingerprints.mainActivityOnCreate.method,
            RestoredBodies.MAIN_ON_CREATE,
        )
        restoreBody(
            ReflectivelyVirtualizedFingerprints.mainActivityOnDestroy.method,
            RestoredBodies.MAIN_ON_DESTROY,
        )
        restoreBody(
            ReflectivelyVirtualizedFingerprints.mainActivityOnPause.method,
            RestoredBodies.MAIN_ON_PAUSE,
        )
        restoreBody(
            ReflectivelyVirtualizedFingerprints.mainActivityOnResume.method,
            RestoredBodies.MAIN_ON_RESUME,
        )
        restoreBody(
            ReflectivelyVirtualizedFingerprints.assetPackServiceOnCreate.method,
            RestoredBodies.ASSET_ON_CREATE,
        )
        restoreBody(
            ReflectivelyVirtualizedFingerprints.assetPackServiceOnBind.method,
            RestoredBodies.ASSET_ON_BIND,
        )
        restoreBody(
            ReflectivelyVirtualizedFingerprints.revocationBoundServiceOnBind.method,
            RestoredBodies.REVOCATION_ON_BIND,
        )
        restoreBody(
            ReflectivelyVirtualizedFingerprints.eosAuthHandlerOnCreate.method,
            RestoredBodies.EOS_ON_CREATE,
        )
    }
}

/**
 * Replaces a stub body with a snippet recovered from the pre-PairIP build. The
 * snippet keeps the stub's own register frame (no `.registers`/`.line`), so the
 * instruction count may change freely.
 */
private fun restoreBody(method: MutableMethod, smali: String) {
    method.removeInstructions(0, method.implementation!!.instructions.size)
    method.addInstructions(0, smali.trimIndent())
}

/**
 * Builds `const-string` + `sput-object` for every vault field, then
 * `return-void`. `StartupLauncher.launch()` has `.registers 3`, so `v1` is a
 * free local.
 */
private fun buildVaultMaterialisation(): String = buildString {
    VAULT_STRING_VALUES.forEach { (fieldRef, value) ->
        append("const-string v1, \"")
        append(smaliEscape(value))
        append("\"\n")
        append("sput-object v1, ")
        append(fieldRef)
        append('\n')
    }
    append("return-void")
}

private fun smaliEscape(value: String): String = buildString(value.length + 16) {
    for (c in value) {
        when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(c)
        }
    }
}
