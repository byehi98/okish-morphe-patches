package app.ninjaarashi3.patches.pairip

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags

// ── PairIP license check (Ninja Arashi 3 1.6) ────────────────────────────────
// Java/LVL tier only: com/pairip/licensecheck/* lives in classes2.dex, there is no
// libpairipcore.so and no com.pairip.VMRunner. Enforcement converges on one static
// method, called from Application.attachBaseContext and LicenseContentProvider.onCreate:
//
//   LicenseClient.checkLicense(Context)
//     → initializeLicenseCheck() → performLocalInstallerCheck() (installer == Play?)
//     → binds the Play licensing service
//     → startPaywallActivity()/startErrorDialogActivity() + scheduleAppShutdown()
//       → System.exit(0)
//
// smali: com/pairip/licensecheck/LicenseClient.smali, `.registers 3`, no try/catch
// and no monitor-enter, so prepending `return-void` is verifier-safe.

/**
 * `Lcom/pairip/licensecheck/LicenseClient;->checkLicense(Landroid/content/Context;)V`
 *
 * The two log strings and `isIsolatedProcess()` are byte-for-byte stable in this
 * build and occur in exactly this order inside the method (verified in smali).
 */
object CheckLicenseFingerprint : Fingerprint(
    definingClass = "Lcom/pairip/licensecheck/LicenseClient;",
    name = "checkLicense",
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    parameters = listOf("Landroid/content/Context;"),
    filters = listOf(
        string("Cannot check license with null context."),
        methodCall(
            definingClass = "Lcom/pairip/licensecheck/LicenseClient;",
            name = "isIsolatedProcess",
            returnType = "Z",
        ),
        string("Skipping license check in isolated process."),
    ),
)

/**
 * `Lcom/pairip/licensecheck/LicenseClient;->initializeLicenseCheck()V`
 *
 * Only ever reached from the Runnable posted by `checkLicense`, so stubbing the
 * outer entry is already sufficient. This is defence in depth for any build where
 * a second caller is added: the installer check and the Play licensing bind live
 * here, and stubbing it stops both.
 */
object InitializeLicenseCheckFingerprint : Fingerprint(
    definingClass = "Lcom/pairip/licensecheck/LicenseClient;",
    name = "initializeLicenseCheck",
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC),
    parameters = emptyList(),
)
