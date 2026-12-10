package app.ninjaarashi3.patches.pairip

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.bytecodePatch
import app.ninjaarashi3.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI_3

/**
 * Ninja Arashi 3 1.6 · **Bypass PairIP license check** — required for any re-signed build.
 *
 * This APKS ships the Java/LVL tier of Google PairIP: `com.pairip.application.Application`
 * (the manifest `android:name`) plus 37 `com.pairip.*` classes in classes2.dex, but **no**
 * `libpairipcore.so`, no `VMRunner` and no native packer. Both live entry points —
 * `Application.attachBaseContext` and `LicenseContentProvider.onCreate` — call the same
 * static method:
 *
 * ```
 * LicenseClient.checkLicense(Context)
 *   → initializeLicenseCheck()
 *     → performLocalInstallerCheck()   // installer must be com.android.vending
 *     → bind Play licensing service     // NOT_LICENSED for a re-signed build
 *     → LicenseActivity paywall + scheduleAppShutdown() → System.exit(0)
 * ```
 *
 * Replacing the body of `checkLicense` with `return-void` disables the installer check,
 * the licensing bind, the paywall and the delayed process kill in one edit.
 * `initializeLicenseCheck()` is stubbed too as defence in depth (it has no other caller
 * in 1.6, but an update could add one).
 *
 * `LicenseActivity`, `scheduleAppShutdown`, `attachBaseContext` and the content provider
 * are deliberately left untouched. `checkLicense` has `.registers 3`, no try/catch and no
 * monitor-enter, so prepending `return-void` is verifier-safe.
 */
@Suppress("unused")
val ninjaArashi3PairipBypassPatch = bytecodePatch(
    name = "Bypass PairIP license check",
    description = "Disables PairIP (com.pairip.licensecheck) verification: no install-source " +
        "check, no Play licensing bind, no paywall and no delayed process exit. Required for " +
        "sideloaded or re-signed APKs, which PairIP would otherwise close with LicenseActivity " +
        "and System.exit(0).",
) {
    compatibleWith(COMPATIBILITY_NINJA_ARASHI_3)

    execute {
        CheckLicenseFingerprint.method.addInstructions(0, "return-void")
        InitializeLicenseCheckFingerprint.methodOrNull?.addInstructions(0, "return-void")
        println(
            "Ninja Arashi 3 PairIP: LicenseClient.checkLicense() is now a no-op" +
                " (initializeLicenseCheck stubbed too); installer check, licensing bind," +
                " paywall and System.exit(0) are unreachable.",
        )
    }
}
