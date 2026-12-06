package app.playdigious.tmnt.patches.pairip

/**
 * Bodies of the 8 methods PairIP v2 virtualised through a static
 * `java.lang.reflect.Method` field instead of `VMRunner.invoke`. The fields were
 * populated by the signature-keyed startup VM, so on a re-signed build they are
 * `null` and the first callback (`MainActivity.onCreate`) throws an NPE.
 *
 * These are copied verbatim from the pre-PairIP 1.2.20 build (same app/library
 * code, just before the method-body virtualisation), with `.line`/`.registers`
 * directives stripped because the injected snippet keeps the stub method's own
 * frame. `RestoreReflectiveMethodBodies` installs them.
 */
internal object RestoredBodies {

    const val MAIN_ON_CREATE: String = """
            invoke-direct {p0, p1}, Lcrc64ce797c93931d6e91/MainActivity;->n_onCreate(Landroid/os/Bundle;)V
        
            return-void
    """

    const val MAIN_ON_DESTROY: String = """
            invoke-direct {p0}, Lcrc64ce797c93931d6e91/MainActivity;->n_onDestroy()V
        
            return-void
    """

    const val MAIN_ON_PAUSE: String = """
            invoke-direct {p0}, Lcrc64ce797c93931d6e91/MainActivity;->n_onPause()V
        
            return-void
    """

    const val MAIN_ON_RESUME: String = """
            invoke-direct {p0}, Lcrc64ce797c93931d6e91/MainActivity;->n_onResume()V
        
            return-void
    """

    const val ASSET_ON_CREATE: String = """
            invoke-super {p0}, Landroid/app/Service;->onCreate()V
        
            invoke-virtual {p0}, Lcom/google/android/play/core/assetpacks/AssetPackExtractionService;->getApplicationContext()Landroid/content/Context;
        
            move-result-object v0
        
            invoke-static {v0}, Lcom/google/android/play/core/assetpacks/zzd;->zza(Landroid/content/Context;)Lcom/google/android/play/core/assetpacks/zza;
        
            move-result-object v0
        
            invoke-interface {v0, p0}, Lcom/google/android/play/core/assetpacks/zza;->zzb(Lcom/google/android/play/core/assetpacks/AssetPackExtractionService;)V
        
            return-void
    """

    const val ASSET_ON_BIND: String = """
            iget-object p1, p0, Lcom/google/android/play/core/assetpacks/AssetPackExtractionService;->zza:Lcom/google/android/play/core/assetpacks/zzb;
        
            return-object p1
    """

    const val REVOCATION_ON_BIND: String = """
            const-string v0, "com.google.android.gms.auth.api.signin.RevocationBoundService.disconnect"
        
            invoke-virtual {p1}, Landroid/content/Intent;->getAction()Ljava/lang/String;
        
            move-result-object v1
        
            invoke-virtual {v0, v1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
        
            move-result v0
        
            const-string v1, "RevocationService"
        
            if-nez v0, :cond_2e
        
            invoke-virtual {p1}, Landroid/content/Intent;->getAction()Ljava/lang/String;
        
            move-result-object v0
        
            const-string v2, "com.google.android.gms.auth.api.signin.RevocationBoundService.clearClientState"
        
            invoke-virtual {v2, v0}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
        
            move-result v0
        
            if-eqz v0, :cond_1b
        
            goto :goto_2e
        
            :cond_1b
            invoke-virtual {p1}, Landroid/content/Intent;->getAction()Ljava/lang/String;
        
            move-result-object p1
        
            invoke-static {p1}, Ljava/lang/String;->valueOf(Ljava/lang/Object;)Ljava/lang/String;
        
            move-result-object p1
        
            const-string v0, "Unknown action sent to RevocationBoundService: "
        
            invoke-virtual {v0, p1}, Ljava/lang/String;->concat(Ljava/lang/String;)Ljava/lang/String;
        
            move-result-object p1
        
            invoke-static {v1, p1}, Landroid/util/Log;->w(Ljava/lang/String;Ljava/lang/String;)I
        
            const/4 p1, 0x0
        
            return-object p1
        
            :cond_2e
            :goto_2e
            const/4 v0, 0x2
        
            invoke-static {v1, v0}, Landroid/util/Log;->isLoggable(Ljava/lang/String;I)Z
        
            move-result v0
        
            if-eqz v0, :cond_46
        
            invoke-virtual {p1}, Landroid/content/Intent;->getAction()Ljava/lang/String;
        
            move-result-object p1
        
            invoke-static {p1}, Ljava/lang/String;->valueOf(Ljava/lang/Object;)Ljava/lang/String;
        
            move-result-object p1
        
            const-string v0, "RevocationBoundService handling "
        
            invoke-virtual {v0, p1}, Ljava/lang/String;->concat(Ljava/lang/String;)Ljava/lang/String;
        
            move-result-object p1
        
            invoke-static {v1, p1}, Landroid/util/Log;->v(Ljava/lang/String;Ljava/lang/String;)I
        
            :cond_46
            new-instance p1, Lcom/google/android/gms/auth/api/signin/internal/zbt;
        
            invoke-direct {p1, p0}, Lcom/google/android/gms/auth/api/signin/internal/zbt;-><init>(Landroid/content/Context;)V
        
            return-object p1
    """

    const val EOS_ON_CREATE: String = """
            invoke-super {p0, p1}, Landroid/app/Activity;->onCreate(Landroid/os/Bundle;)V
        
            invoke-virtual {p0}, Lcom/epicgames/mobile/eossdk/EOSAuthHandlerActivity;->getPackageManager()Landroid/content/pm/PackageManager;
        
            move-result-object p1
        
            invoke-virtual {p0}, Lcom/epicgames/mobile/eossdk/EOSAuthHandlerActivity;->getPackageName()Ljava/lang/String;
        
            move-result-object v0
        
            invoke-virtual {p1, v0}, Landroid/content/pm/PackageManager;->getLaunchIntentForPackage(Ljava/lang/String;)Landroid/content/Intent;
        
            move-result-object p1
        
            if-nez p1, :cond_19
        
            sget-object p1, Lcom/epicgames/mobile/eossdk/EOSLog;->Eos:Lcom/epicgames/mobile/eossdk/EOSLogger;
        
            const-string v0, "Failed to get application intent"
        
            invoke-virtual {p1, v0}, Lcom/epicgames/mobile/eossdk/EOSLogger;->Error(Ljava/lang/String;)V
        
            return-void
        
            :cond_19
            invoke-virtual {p0}, Lcom/epicgames/mobile/eossdk/EOSAuthHandlerActivity;->getIntent()Landroid/content/Intent;
        
            move-result-object v0
        
            invoke-virtual {v0}, Landroid/content/Intent;->getData()Landroid/net/Uri;
        
            move-result-object v0
        
            if-eqz v0, :cond_c3
        
            invoke-virtual {v0}, Landroid/net/Uri;->getScheme()Ljava/lang/String;
        
            move-result-object v1
        
            if-eqz v1, :cond_60
        
            const-string v2, "."
        
            invoke-virtual {v1, v2}, Ljava/lang/String;->indexOf(Ljava/lang/String;)I
        
            move-result v2
        
            add-int/lit8 v2, v2, 0x1
        
            invoke-virtual {v1, v2}, Ljava/lang/String;->substring(I)Ljava/lang/String;
        
            move-result-object v2
        
            sget-object v3, Lcom/epicgames/mobile/eossdk/EOSAuthHandlerActivity;->ClientId:Ljava/lang/String;
        
            invoke-virtual {v3}, Ljava/lang/String;->toLowerCase()Ljava/lang/String;
        
            move-result-object v3
        
            invoke-virtual {v2, v3}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
        
            move-result v2
        
            if-nez v2, :cond_60
        
            sget-object p1, Lcom/epicgames/mobile/eossdk/EOSLog;->Eos:Lcom/epicgames/mobile/eossdk/EOSLogger;
        
            new-instance v0, Ljava/lang/StringBuilder;
        
            const-string v2, "Data scheme does not match client id. Scheme: "
        
            invoke-direct {v0, v2}, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V
        
            invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        
            const-string v1, " - ClientId: "
        
            invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        
            invoke-virtual {v0, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        
            invoke-virtual {v0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
        
            move-result-object v0
        
            invoke-virtual {p1, v0}, Lcom/epicgames/mobile/eossdk/EOSLogger;->Error(Ljava/lang/String;)V
        
            invoke-virtual {p0}, Lcom/epicgames/mobile/eossdk/EOSAuthHandlerActivity;->finishAndRemoveTask()V
        
            return-void
        
            :cond_60
            invoke-virtual {v0}, Landroid/net/Uri;->toString()Ljava/lang/String;
        
            move-result-object v0
        
            sput-object v0, Lcom/epicgames/mobile/eossdk/EOSAuthHandlerActivity;->LoginData:Ljava/lang/String;
        
            invoke-virtual {p1}, Landroid/content/Intent;->getPackage()Ljava/lang/String;
        
            move-result-object v0
        
            if-nez v0, :cond_74
        
            sget-object p1, Lcom/epicgames/mobile/eossdk/EOSLog;->Eos:Lcom/epicgames/mobile/eossdk/EOSLogger;
        
            const-string v0, "Failed to get application package name"
        
            invoke-virtual {p1, v0}, Lcom/epicgames/mobile/eossdk/EOSLogger;->Error(Ljava/lang/String;)V
        
            return-void
        
            :cond_74
            sget-object v1, Lcom/epicgames/mobile/eossdk/EOSAuthHandlerActivity;->LaunchActivity:Ljava/lang/String;
        
            if-eqz v1, :cond_a1
        
            invoke-virtual {v1}, Ljava/lang/String;->isEmpty()Z
        
            move-result v1
        
            if-nez v1, :cond_a1
        
            sget-object v1, Lcom/epicgames/mobile/eossdk/EOSLog;->Eos:Lcom/epicgames/mobile/eossdk/EOSLogger;
        
            new-instance v2, Ljava/lang/StringBuilder;
        
            const-string v3, "Launching Activity: "
        
            invoke-direct {v2, v3}, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V
        
            sget-object v3, Lcom/epicgames/mobile/eossdk/EOSAuthHandlerActivity;->LaunchActivity:Ljava/lang/String;
        
            invoke-virtual {v2, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        
            const-string v3, " - from package: "
        
            invoke-virtual {v2, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        
            invoke-virtual {v2, v0}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        
            invoke-virtual {v2}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
        
            move-result-object v2
        
            invoke-virtual {v1, v2}, Lcom/epicgames/mobile/eossdk/EOSLogger;->Verbose(Ljava/lang/String;)V
        
            sget-object v1, Lcom/epicgames/mobile/eossdk/EOSAuthHandlerActivity;->LaunchActivity:Ljava/lang/String;
        
            invoke-virtual {p1, v0, v1}, Landroid/content/Intent;->setClassName(Ljava/lang/String;Ljava/lang/String;)Landroid/content/Intent;
        
            goto :goto_b4
        
            :cond_a1
            sget-object v1, Lcom/epicgames/mobile/eossdk/EOSLog;->Eos:Lcom/epicgames/mobile/eossdk/EOSLogger;
        
            new-instance v2, Ljava/lang/StringBuilder;
        
            const-string v3, "Unable to determine launch activity. Launching package: "
        
            invoke-direct {v2, v3}, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V
        
            invoke-virtual {v2, v0}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        
            invoke-virtual {v2}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
        
            move-result-object v0
        
            invoke-virtual {v1, v0}, Lcom/epicgames/mobile/eossdk/EOSLogger;->Warning(Ljava/lang/String;)V
        
            :goto_b4
            const/high16 v0, 0x24080000
        
            invoke-virtual {p1, v0}, Landroid/content/Intent;->addFlags(I)Landroid/content/Intent;
        
            invoke-virtual {p0, p1}, Lcom/epicgames/mobile/eossdk/EOSAuthHandlerActivity;->startActivity(Landroid/content/Intent;)V
        
            const/4 p1, 0x0
        
            sput-object p1, Lcom/epicgames/mobile/eossdk/EOSAuthHandlerActivity;->LaunchActivity:Ljava/lang/String;
        
            invoke-virtual {p0}, Lcom/epicgames/mobile/eossdk/EOSAuthHandlerActivity;->finishAndRemoveTask()V
        
            return-void
        
            :cond_c3
            sget-object p1, Lcom/epicgames/mobile/eossdk/EOSLog;->Eos:Lcom/epicgames/mobile/eossdk/EOSLogger;
        
            const-string v0, "Incoming intent without data"
        
            invoke-virtual {p1, v0}, Lcom/epicgames/mobile/eossdk/EOSLogger;->Error(Ljava/lang/String;)V
        
            return-void
    """
}
