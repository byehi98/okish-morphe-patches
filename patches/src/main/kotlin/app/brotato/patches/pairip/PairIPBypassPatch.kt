package app.brotato.patches.pairip

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.bytecodePatch
import app.brotato.patches.shared.Constants.COMPATIBILITY_BROTATO

/**
 * Encodes a Java string as a smali `const-string` literal (including the surrounding quotes).
 * Backslash, quote and ASCII controls are escaped; non-ASCII code units use `\uXXXX` so the
 * emitted smali is plain ASCII regardless of the recovered vault value.
 */
private fun smaliStringLiteral(value: String): String = buildString {
    append('"')
    value.forEach { ch ->
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> {
                val code = ch.code
                if (code < 0x20 || code == 0x7f || code > 0x7e) {
                    append("\\u%04x".format(code))
                } else {
                    append(ch)
                }
            }
        }
    }
    append('"')
}

/**
 * **Brotato — PairIP bypass (L1).** Required for every other Brotato patch: without it a
 * re-signed build dies inside `AndroidManifest`'s `com.pairip.application.Application`
 * before Unity starts.
 *
 * Brotato 1.3.956 ships **PairIP v2**:
 *
 * ```
 * com.pairip.application.Application   extends com.safedk.android.SafeDKApplication
 *   <clinit>                           StartupLauncher.launch() -> VMRunner.invoke(...)
 *   attachBaseContext                  VMRunner.setContext
 *                                      SignatureCheck.verifyIntegrity   <- re-sign gate
 *                                      LicenseClient.checkLicense       <- Play licence gate
 * com.pairip.licensecheck.LicenseClient   v2 state machine (ILicenseV2ResultListener,
 *                                         checkLicenseInternal, RepeatedCheckMetadata)
 * com.pairip.licensecheck.LicenseActivity paywall / "Something went wrong" + exitApp
 * com.pairip.VMRunner + libpairipcore.so   native VM
 * ```
 *
 * Hooks (all at instruction 0, register-safe, return types matched):
 *
 * | method | body | why |
 * |---|---|---|
 * | `StartupLauncher.launch()` | `return-void` | its VM program is signature-keyed and faults in `ExecuteProgram` on a re-signed build — the actual boot crash |
 * | `SignatureCheck.verifyIntegrity(Context)` | `return-void` | the only DEX caller is `attachBaseContext`; kills `SignatureTamperedException` |
 * | `SignatureCheck.verifySignatureMatches(String)` | `return true` | native callback path in `libpairipcore.so` |
 * | `LicenseClient.checkLicense(Context)` | `return-void` | outermost licence entry; nothing downstream starts |
 * | `LicenseClient$1.run()` | `return-void` | the `System.exit(0)` action |
 * | `LicenseActivity.onStart()` | `return-void` | paywall screen inert |
 * | `SafeDKApplication.onCreate()` | `return-void` | SafeDK ad-mediation init |
 * | `FirebaseInitProvider.onCreate()` | `return false` | normally returns false; consumes the string vault |
 * | ironSource / LevelPlay / Vungle / MBridge `onCreate()` | `return true` | remaining ad-SDK auto-init |
 * | `MobileAds.initialize(Context)` + `(Context, listener)` | `return-void` | GMS Ads auto-init; its client reflects vault strings into `getDeclaredField` |
 * | `zzeu.zzD(Context)` | `return-void` | the single client-creation choke point — blocks `zzk.run()` → `GassClient` → `zzazk` from every caller (incl. AppLovin's `disableMediationAdapterInitialization`) |
 * | `zzgae.zza(Context,String,String)` | `return null` | Gass request factory; `null` is the callers' "service unavailable" contract |
 *
 * ## Why the startup program is skipped
 *
 * `StartupLauncher.launch()` runs the VM program `assets/sVoVxhNPOfNVBcHC` (443,052 bytes,
 * magic `\x00IAP`, high entropy). That program is what **restores the 1,521 static strings**
 * of the 32 obfuscated vault classes — the field declarations exist in DEX but nothing in Java
 * writes them. It is also the point where `libpairipcore.so` dies: the program is keyed to the
 * original signing certificate, so on a re-signed build the VM faults **on every ABI** —
 * genuine arm64 hardware dies in `libpairipcore.so+0x3a600` (`SIGSEGV`, `SEGV_ACCERR`, the
 * FNV-1a opcode handler reading an unmapped page), and Waydroid reproduces it for x86_64,
 * houdini-translated arm64 and x86. There is no environment where letting the VM run is an
 * option.
 *
 * With the VM off, every vault consumer sees `null`, so the SDK auto-init entry points that
 * read it are gated too (T6–T11). All DEX classes touching the vault are ad/analytics SDKs,
 * `SafeDK` and a few libraries — **none of the game** (IL2CPP metadata v29 dumps cleanly).
 *
 * The startup program has a **second** job: it installs `java.lang.reflect.Method` handles
 * into four obfuscated trampoline classes (`IvNnGHcYKInY`, `jQlLhVM`, `IXyhNiReLDfadr`,
 * `BlkEeEDhtrYUc`). `UnityPlayerActivity`'s `onCreate/onStart/onPause/onStop/onDestroy`,
 * `FacebookContentProvider.onCreate` and a few provider CRUD methods are stock SDK/Unity
 * bodies replaced by `Method.invoke(null, args)`. Skipping the VM leaves those handles null,
 * which NPEs at the first manifest provider (`FacebookContentProvider`) during
 * `handleBindApplication`; the game never starts. T17–T28 rebuild the real bodies.
 *
 * This is a client-side bypass only. Play Integrity / licensing *server* decisions, cloud
 * saves and anything receipt-backed remain server-side and are not addressed here.
 */
@Suppress("unused")
val pairipBypassPatch = bytecodePatch(
    name = "Bypass PairIP signature & license check",
    description = "Neutralises the PairIP v2 signature gate (SignatureTamperedException) and the " +
        "Play licence flow (service bind, signed-response validation, paywall and its delayed " +
        "System.exit) so a re-signed Brotato build launches. Required for every other Brotato " +
        "patch.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_BROTATO)

    execute {
        // T0 — `StartupLauncher.launch()` runs the startup VM program
        // (`assets/sVoVxhNPOfNVBcHC`), which is the only thing that ever assigns the 32
        // obfuscated static string-vault classes (1,521 fields, see VaultStrings.kt).
        //
        // That program is **keyed to the original signing certificate**, so it cannot run on a
        // re-signed build on *any* ABI: verified on genuine arm64 hardware (Redmi K40,
        // Android 17) the untouched program dies in `libpairipcore.so+0x3a600` with
        // `Fatal signal 11 (SIGSEGV), code 2 (SEGV_ACCERR)` on a page-aligned address, the
        // process is killed and the launcher restarts it in a ~5 s loop. The same fault was
        // already known for x86_64 (FNV-1a opcode handler) and houdini. There is therefore no
        // environment where letting the VM run is an option.
        //
        // So the program is skipped and the vault is materialised here with the real 1.3.967
        // string values (recovered by aligning each vault reference against 1.3.956, where
        // the same code sites still carried `const-string` literals). Functional values must
        // be exact: several are used as Room/WorkManager column names, protobuf field names,
        // Charset names, settings keys and `SharedPreferences` names — a synthetic field-ref
        // placeholder crashes the SDKs rather than just disabling them. The two write-only
        // fields keep a unique inert placeholder.
        PairipStartupLauncherFingerprint.method.addInstructions(
            0,
            buildString {
                VAULT_FIELD_ENTRIES.forEach { entry ->
                    val separator = entry.indexOf('\u0000')
                    val ref = entry.substring(0, separator)
                    val value = entry.substring(separator + 1)
                    append("const-string v1, ${smaliStringLiteral(value)}\n")
                    append("sput-object v1, $ref:Ljava/lang/String;\n")
                }
                append("return-void\n")
            },
        )

        // T1 — signature gate: return before the cert hash is even computed.
        PairipVerifyIntegrityFingerprint.method.addInstructions(0, "return-void")

        // T2 — native callback variant of the same check.
        PairipVerifySignatureMatchesFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, 0x1
                return v0
            """.trimIndent()
        )

        // T3 — licence entry: no bind, no response validation, no paywall.
        PairipCheckLicenseFingerprint.method.addInstructions(0, "return-void")

        // T4 — the delayed System.exit(0) action.
        PairipExitActionFingerprint.method.addInstructions(0, "return-void")

        // T5 — paywall activity, inert if it is ever launched by something else.
        PairipLicenseActivityOnStartFingerprint.method.addInstructions(0, "return-void")

        // T6 — SafeDK ad-mediation init (runs after the providers, reads the vault).
        SafedkApplicationOnCreateFingerprint.method.addInstructions(0, "return-void")

        // T17–T28 — de-virtualise the reflective `Method` trampolines. The PairIP startup
        // program also installs `java.lang.reflect.Method` handles into a few fake SDK
        // classes; a handful of standard SDK/Unity lifecycle bodies were replaced by
        // `Method.invoke(null, args)`. With the VM skipped those handles stay null, so the
        // first one to run (`FacebookContentProvider.onCreate`, a manifest provider) NPEs
        // and the app dies during `handleBindApplication`. The real bodies are stock
        // boilerplate; rebuild them here. The stub is prepended and ends with `return`, so
        // the old reflective tail becomes dead code.
        UnityPlayerActivityOnCreateFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, 0x1
                invoke-virtual {p0, v0}, Landroid/app/Activity;->requestWindowFeature(I)Z
                invoke-super {p0, p1}, Landroid/app/Activity;->onCreate(Landroid/os/Bundle;)V
                invoke-virtual {p0}, Landroid/app/Activity;->getIntent()Landroid/content/Intent;
                move-result-object v1
                const-string v0, "unity"
                invoke-virtual {v1, v0}, Landroid/content/Intent;->getStringExtra(Ljava/lang/String;)Ljava/lang/String;
                move-result-object v2
                invoke-virtual {p0, v2}, Lcom/unity3d/player/UnityPlayerActivity;->updateUnityCommandLineArguments(Ljava/lang/String;)Ljava/lang/String;
                move-result-object v2
                invoke-virtual {v1, v0, v2}, Landroid/content/Intent;->putExtra(Ljava/lang/String;Ljava/lang/String;)Landroid/content/Intent;
                new-instance v3, Lcom/unity3d/player/UnityPlayer;
                invoke-direct {v3, p0, p0}, Lcom/unity3d/player/UnityPlayer;-><init>(Landroid/content/Context;Lcom/unity3d/player/IUnityPlayerLifecycleEvents;)V
                iput-object v3, p0, Lcom/unity3d/player/UnityPlayerActivity;->mUnityPlayer:Lcom/unity3d/player/UnityPlayer;
                invoke-virtual {p0, v3}, Landroid/app/Activity;->setContentView(Landroid/view/View;)V
                invoke-virtual {v3}, Lcom/unity3d/player/UnityPlayer;->requestFocus()Z
                return-void
            """.trimIndent()
        )

        UnityPlayerActivityOnStartFingerprint.method.addInstructions(
            0,
            """
                invoke-super {p0}, Landroid/app/Activity;->onStart()V
                return-void
            """.trimIndent()
        )

        UnityPlayerActivityOnPauseFingerprint.method.addInstructions(
            0,
            """
                iget-object v0, p0, Lcom/unity3d/player/UnityPlayerActivity;->mUnityPlayer:Lcom/unity3d/player/UnityPlayer;
                invoke-virtual {v0}, Lcom/unity3d/player/UnityPlayer;->pause()V
                invoke-super {p0}, Landroid/app/Activity;->onPause()V
                return-void
            """.trimIndent()
        )

        UnityPlayerActivityOnStopFingerprint.method.addInstructions(
            0,
            """
                invoke-super {p0}, Landroid/app/Activity;->onStop()V
                return-void
            """.trimIndent()
        )

        UnityPlayerActivityOnDestroyFingerprint.method.addInstructions(
            0,
            """
                iget-object v0, p0, Lcom/unity3d/player/UnityPlayerActivity;->mUnityPlayer:Lcom/unity3d/player/UnityPlayer;
                invoke-virtual {v0}, Lcom/unity3d/player/UnityPlayer;->destroy()V
                invoke-super {p0}, Landroid/app/Activity;->onDestroy()V
                return-void
            """.trimIndent()
        )

        // Facebook's provider only initialises the SDK in `onCreate`; `FacebookInitProvider`
        // does the same a few providers later (inside its own try/catch), so returning `true`
        // here is enough. The CRUD methods are attachment-store plumbing the game never hits.
        FacebookContentProviderOnCreateFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, 0x1
                return v0
            """.trimIndent()
        )
        FacebookContentProviderQueryFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, 0x0
                return-object v0
            """.trimIndent()
        )
        FacebookContentProviderInsertFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, 0x0
                return-object v0
            """.trimIndent()
        )
        FacebookContentProviderDeleteFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, 0x0
                return v0
            """.trimIndent()
        )
        FacebookContentProviderUpdateFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, 0x0
                return v0
            """.trimIndent()
        )

        // Chrome-Custom-Tabs shell for FB login / ad clicks; the game never opens it. Keep it
        // from crashing if something does.
        FacebookCustomTabActivityOnCreateFingerprint.method.addInstructions(
            0,
            """
                invoke-super {p0, p1}, Landroid/app/Activity;->onCreate(Landroid/os/Bundle;)V
                invoke-virtual {p0}, Landroid/app/Activity;->finish()V
                return-void
            """.trimIndent()
        )
        FacebookCustomTabActivityOnDestroyFingerprint.method.addInstructions(
            0,
            """
                invoke-super {p0}, Landroid/app/Activity;->onDestroy()V
                return-void
            """.trimIndent()
        )

        // T7 — Firebase auto-init. Normal body already returns false; skip the try block that
        // dereferences a null vault string (`google_storage_bucket`).
        FirebaseInitProviderOnCreateFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, 0x0
                return v0
            """.trimIndent()
        )

        // T8–T11 — remaining SDK init providers installed after Firebase in the manifest.
        listOf(
            IronsourceLifecycleProviderOnCreateFingerprint,
            LevelPlayLifecycleProviderOnCreateFingerprint,
            VungleProviderOnCreateFingerprint,
            MbComponentLifecycleProviderOnCreateFingerprint,
        ).forEach { fingerprint ->
            fingerprint.method.addInstructions(
                0,
                """
                    const/4 v0, 0x1
                    return v0
                """.trimIndent()
            )
        }

        // T13/T14 — GMS Ads auto-init: both `MobileAds.initialize` overloads. These stop the
        // SDK from starting its own background init.
        GmsMobileAdsInitializeFingerprint.method.addInstructions(0, "return-void")
        GmsMobileAdsInitializeWithListenerFingerprint.method.addInstructions(0, "return-void")

        // T16 — the real choke point: `zzeu.zzD(Context)` creates the local GMS Ads client.
        // AppLovin's Google adapter calls `MobileAds.disableMediationAdapterInitialization`
        // during its own init, which calls `zzeu.zzm` → `zzD` → `new zzk(...)`; the `zzk`
        // constructor schedules `zzk.run()` → `zzi.run()` → `zzk.zzn()` → `zzbbg.zza()` →
        // `zzgaj.<clinit>` → `zzazk`'s reflective protobuf schema → `RuntimeException` on a
        // synthesised vault string → process death and the relaunch loop. Keeping `zzl` null
        // (the SDK's own uninitialised state) prevents any of that; every caller of `zzD`
        // already checks `if-nez zzl` afterwards.
        GmsAdsEnsureClientFingerprint.method.addInstructions(0, "return-void")

        // T15 — Gass requests (GMS Ads signal service). `zzazk`, the response model, cannot be
        // instantiated at all on a re-signed build: its protobuf builder resolves field names
        // by reflection and those names are vault values, so `<clinit>`/`zzl()` throws
        // `ExceptionInInitializerError`. Returning the SDK's own "service unavailable" default
        // is therefore not an option — every Gass request returns `null` instead, which is
        // exactly what `zzgsc` null-checks for and what `zzbbq`/`zzbcp` already produce from
        // their catch-all. No service bind, no `GassClient` thread, no model.
        GmsGassRequestFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, 0x0
                return-object v0
            """.trimIndent(),
        )

        // T12 — the rebuilt APK renumbers dex files, so the shipped baseline profile no
        // longer matches; ProfileInstaller NPEs on a background thread and kills the process
        // a few seconds into Unity startup. Disable the transcode/write entirely.
        ProfileInstallerWriteProfileFingerprint.method.addInstructions(0, "return-void")

        // T29 — THE remaining crash: `libpairipcore.so` still gets executed. PairIP rewrote 22
        // framework/SDK callbacks into `VMRunner.invoke("<program>", args)`, and those run on
        // the main thread in the first seconds of startup (WorkManager's network-constraint
        // receiver, Firebase Messaging's RegistrationIntentService/MessageForwardingService,
        // GameAnalytics' connectivity receiver, GMS Ads, ironSource, Fyber, MBridge, Facebook,
        // AndroidX). On a re-signed build the VM faults inside its FNV-1a opcode handler
        // (`signal 11 SIGSEGV, code 2 SEGV_ACCERR`, page-aligned fault address) and Unity's
        // handler kills the process: the relaunch-every-10-seconds loop.
        //
        // 20 of the 22 call sites discard the result; T30/T31 restore the two WorkManager
        // workers that unbox it. Nothing the game needs lives behind those callbacks, so the
        // bridge is disabled outright — the VM is never entered.
        val vmRunner = classDefBy("Lcom/pairip/VMRunner;")
        val vmInvoke = mutableClassDefBy(vmRunner).methods.first {
            it.name == "invoke" && it.parameterTypes.size == 2
        }
        vmInvoke.addInstructions(
            0,
            """
                const-string v0, "PairIP-VM"
                new-instance v1, Ljava/lang/StringBuilder;
                invoke-direct {v1}, Ljava/lang/StringBuilder;-><init>()V
                const-string v2, "skipped VM program "
                invoke-virtual {v1, v2}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
                invoke-virtual {v1, p0}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
                invoke-virtual {v1}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
                move-result-object v2
                invoke-static {v0, v2}, Landroid/util/Log;->i(Ljava/lang/String;Ljava/lang/String;)I
                const/4 v0, 0x0
                return-object v0
            """.trimIndent()
        )

        // T30/T31 — the two `Worker.doWork()` bodies that `check-cast` the VM result. Return
        // WorkManager's own `Result.success()` so the worker completes instead of NPE-ing.
        listOf(
            "Landroidx/work/impl/workers/CombineContinuationsWorker;",
            "Lcom/google/android/gms/ads/internal/offline/buffering/OfflinePingSender;",
        ).forEach { type ->
            mutableClassDefBy(type).methods.first { it.name == "doWork" }.addInstructions(
                0,
                """
                    invoke-static {}, Landroidx/work/ListenableWorker${'$'}Result;->success()Landroidx/work/ListenableWorker${'$'}Result;
                    move-result-object v0
                    return-object v0
                """.trimIndent()
            )
        }
    }
}
