package app.playdigious.tmnt.patches.pairip

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.string

/**
 * PairIP v2 anchors for TMNT 1.2.22 (versionCode 81).
 *
 * All `com.pairip` classes live in `classes2.dex` (verified against
 * `analysis/tmnt-shredder/smali/classes2/com/pairip/`).
 *
 * Enforcement chain in this build:
 *
 *   AndroidManifest application = com.pairip.application.Application
 *     <clinit>          -> StartupLauncher.launch() -> VMRunner.invoke("joh9yLOgzNzERVmQ", null)
 *     attachBaseContext -> VMRunner.setContext
 *                          SignatureCheck.verifyIntegrity   [re-sign crash]
 *                          LicenseClient.checkLicense       [Play licence / paywall]
 *
 * The startup VM program is keyed to the original signing certificate, so on a
 * re-signed build it faults inside `libpairipcore.so` before any Java hook can
 * run (verified on Waydroid/houdini: SIGSEGV in the FNV-1a opcode handler). It
 * is also the only thing that restores the 32 obfuscated static string-vault
 * classes (1,561 fields). The VM is therefore skipped and the vault is
 * materialised in Java (see `VaultStrings.kt`).
 */
object PairipStartupLauncherFingerprint : Fingerprint(
    definingClass = "Lcom/pairip/StartupLauncher;",
    name = "launch",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(definingClass = "Lcom/pairip/VMRunner;", name = "invoke"),
    ),
)

/**
 * `SignatureCheck.verifyIntegrity(Context)V` — SHA-256 of
 * `PackageInfo.signatures[0]`, Base64, compared against the Play signing cert.
 * Its only DEX caller is `Application.attachBaseContext`, before `super`.
 */
object PairipVerifyIntegrityFingerprint : Fingerprint(
    definingClass = "Lcom/pairip/SignatureCheck;",
    name = "verifyIntegrity",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;"),
    filters = listOf(
        string("SHA-256"),
        string("Apk signature is invalid."),
    ),
)

/**
 * `SignatureCheck.verifySignatureMatches(String)Z` — the JNI-callable variant of
 * the same comparison. Nothing in DEX calls it; `libpairipcore.so` can, so it is
 * forced to `true` as insurance.
 */
object PairipVerifySignatureMatchesFingerprint : Fingerprint(
    definingClass = "Lcom/pairip/SignatureCheck;",
    name = "verifySignatureMatches",
    returnType = "Z",
    parameters = listOf("Ljava/lang/String;"),
)

/**
 * `LicenseClient.checkLicense(Context)V` — outermost licence entry. On a
 * non-null context it posts `lambda$checkLicense$0` (bindService ->
 * checkLicenseInternal -> processResponse -> LicenseResponseHelper) onto the
 * immediate executor. `return-void` at offset 0 kills the whole v2 state
 * machine before the bind.
 */
object PairipCheckLicenseFingerprint : Fingerprint(
    definingClass = "Lcom/pairip/licensecheck/LicenseClient;",
    name = "checkLicense",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;"),
    filters = listOf(
        string("Cannot check license with null context."),
        string("Skipping license check in isolated process."),
    ),
)

/**
 * `LicenseClient$1.run()V` — literally `System.exit(0)`. Defence in depth: even
 * if a repeated licence check re-enters through another path, the process can no
 * longer be killed from Java.
 */
object PairipExitActionFingerprint : Fingerprint(
    definingClass = "Lcom/pairip/licensecheck/LicenseClient\$1;",
    name = "run",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(definingClass = "Ljava/lang/System;", name = "exit"),
    ),
)

/**
 * `LicenseActivity.onStart()V` — paywall / "Something went wrong" screen. Inert
 * if it is ever launched by something else (the licence entry is already dead).
 */
object PairipLicenseActivityOnStartFingerprint : Fingerprint(
    definingClass = "Lcom/pairip/licensecheck/LicenseActivity;",
    name = "onStart",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(definingClass = "Landroid/app/Activity;", name = "onStart"),
    ),
)

/**
 * `VMRunner$1.run()V` — the runnable returned by `VMRunner.createInvokeRunnable`.
 * Its whole body is a VM invocation; make it a no-op so a scheduled checkpoint
 * can never reach `libpairipcore.so`.
 */
object PairipVmRunnerRunnableFingerprint : Fingerprint(
    definingClass = "Lcom/pairip/VMRunner\$1;",
    name = "run",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(definingClass = "Lcom/pairip/VMRunner;", name = "invoke"),
    ),
)

/**
 * PairIP virtualises the **entire body** of a set of broadcast receivers: the
 * method only packs `(context, intent, receiver)` into an `Object[]` and calls
 * `VMRunner.invoke("<asset>", args)`. Every asset is signature-keyed, so each of
 * these receivers crashes the process whenever its broadcast fires (analytics
 * upload, profile install, billing, connectivity, screen off, ...). Their
 * return values are discarded by the AOSP broadcast dispatcher, so stubbing
 * `onReceive` to `return-void` is safe and loses only non-essential background
 * work.
 *
 * The one non-void case is handled separately
 * ([PairipPersistHistoryFingerprint]).
 */
object VirtualizedReceiverFingerprints {

    private fun receiver(definingClass: String) = Fingerprint(
        definingClass = definingClass,
        name = "onReceive",
        returnType = "V",
        parameters = listOf("Landroid/content/Context;", "Landroid/content/Intent;"),
    )

    val all: List<Fingerprint> = listOf(
        // mono runtime debug receivers
        receiver("Lmono/android/app/NotifyTimeZoneChanges;"),
        receiver("Lmono/android/app/DumpTimingData;"),
        // game (MonoGame / Playdigious) screen state
        receiver("Lcrc64493ac3851fab1842/ScreenReceiver;"),
        // Firebase / Play Core / GMS measurement
        receiver("Lcom/google/firebase/FirebaseApp\$UserUnlockReceiver;"),
        receiver("Lcom/google/android/play/core/listener/zzb;"),
        receiver("Lcom/google/android/gms/measurement/AppMeasurementReceiver;"),
        receiver("Lcom/google/android/gms/measurement/internal/zzq;"),
        receiver("Lcom/google/android/gms/measurement/internal/zzgy;"),
        // Helpshift / AndroidX / billing / datatransport
        receiver("Lcom/helpshift/util/network/connectivity/HSBelowNConnectivityManager;"),
        receiver("Landroidx/core/content/pm/ShortcutManagerCompat\$1;"),
        receiver("Landroidx/appcompat/app/AppCompatDelegateImpl\$AutoNightModeManager\$1;"),
        receiver("Landroidx/profileinstaller/ProfileInstallReceiver;"),
        receiver("Lcom/android/billingclient/api/zzr;"),
        receiver(
            "Lcom/google/android/datatransport/runtime/scheduling/jobscheduling/AlarmManagerSchedulerBroadcastReceiver;"
        ),
        receiver("Lcom/google/android/gms/common/api/internal/zabs;"),
    )
}

/**
 * `ActivityChooserModel$PersistHistoryAsyncTask.doInBackground([Ljava/lang/Object;)Ljava/lang/Void;`
 * — body is entirely VM. Returns `null` (the task's "nothing to persist" value).
 */
object PairipPersistHistoryFingerprint : Fingerprint(
    definingClass = "Landroidx/appcompat/widget/ActivityChooserModel\$PersistHistoryAsyncTask;",
    name = "doInBackground",
    returnType = "Ljava/lang/Void;",
    parameters = listOf("[Ljava/lang/Object;"),
)

/**
 * PairIP v2 also virtualises a handful of method bodies differently: instead of
 * `VMRunner.invoke`, the stub packs `(this, args…)` into an `Object[]` and calls
 * `((Method) <vault field>).invoke(null, args)`. Those static `Method` fields are
 * populated by the signature-keyed startup VM, so on a re-signed build they stay
 * `null` and the first lifecycle callback (`MainActivity.onCreate`) dies with an
 * NPE.
 *
 * The virtualised code is `public static synthetic` wrappers (`n_onCreate$001`,
 * `onCreate$001`, …) that the pre-PairIP 1.2.20 build calls directly, so the
 * bodies are restored verbatim from that build instead of touching the VM. See
 * `RestoredBodies.kt` for the replacement sources.
 */
object ReflectivelyVirtualizedFingerprints {

    private fun stub(definingClass: String, name: String, returnType: String, parameters: List<String>) =
        Fingerprint(
            definingClass = definingClass,
            name = name,
            returnType = returnType,
            parameters = parameters,
            filters = listOf(
                methodCall(
                    definingClass = "Ljava/lang/reflect/Method;",
                    name = "invoke",
                ),
            ),
        )

    /** `crc64ce797c93931d6e91.MainActivity` — Xamarin JCW lifecycle. */
    val mainActivityOnCreate = stub(
        "Lcrc64ce797c93931d6e91/MainActivity;",
        "onCreate",
        "V",
        listOf("Landroid/os/Bundle;"),
    )
    val mainActivityOnDestroy = stub("Lcrc64ce797c93931d6e91/MainActivity;", "onDestroy", "V", emptyList())
    val mainActivityOnPause = stub("Lcrc64ce797c93931d6e91/MainActivity;", "onPause", "V", emptyList())
    val mainActivityOnResume = stub("Lcrc64ce797c93931d6e91/MainActivity;", "onResume", "V", emptyList())

    /** Play Core asset pack service. */
    val assetPackServiceOnCreate = stub(
        "Lcom/google/android/play/core/assetpacks/AssetPackExtractionService;",
        "onCreate",
        "V",
        emptyList(),
    )
    val assetPackServiceOnBind = stub(
        "Lcom/google/android/play/core/assetpacks/AssetPackExtractionService;",
        "onBind",
        "Landroid/os/IBinder;",
        listOf("Landroid/content/Intent;"),
    )

    /** `play-services-auth` revocation service. */
    val revocationBoundServiceOnBind = stub(
        "Lcom/google/android/gms/auth/api/signin/RevocationBoundService;",
        "onBind",
        "Landroid/os/IBinder;",
        listOf("Landroid/content/Intent;"),
    )

    /** Epic Games SSO redirect activity. */
    val eosAuthHandlerOnCreate = stub(
        "Lcom/epicgames/mobile/eossdk/EOSAuthHandlerActivity;",
        "onCreate",
        "V",
        listOf("Landroid/os/Bundle;"),
    )

    val all: List<Fingerprint>
        get() = listOf(
            mainActivityOnCreate,
            mainActivityOnDestroy,
            mainActivityOnPause,
            mainActivityOnResume,
            assetPackServiceOnCreate,
            assetPackServiceOnBind,
            revocationBoundServiceOnBind,
            eosAuthHandlerOnCreate,
        )
}
