package app.ninjaarashi3.patches.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.SupportedAbi

object Constants {
    /**
     * Ninja Arashi 3 1.6 (versionCode 9) — Unity 6 / IL2CPP (global-metadata v39).
     *
     * Distributed as an **APKS** bundle:
     *  - `base.apk`                  — DEX + `assets/bin/Data/Managed/Metadata/global-metadata.dat`
     *  - `split_config.arm64_v8a.apk`  — `lib/arm64-v8a/libil2cpp.so` (68 MB)
     *  - `split_config.armeabi_v7a.apk` — `lib/armeabi-v7a/libil2cpp.so` (58 MB)
     *  - `split_UnityDataAssetPack.apk` — Addressables content
     *
     * `apkFileType = APKS` is mandatory: the base APK has no `lib/` directory at all,
     * so a plain-APK patch run would see no `libil2cpp.so`. morphe-cli merges every
     * split, and the patched output keeps both ABIs (installs on either architecture).
     *
     * Unlike Ninja Arashi 2, this build ships **Google PairIP** (`com.pairip.*` in
     * classes2.dex: `application.Application`, `licensecheck.LicenseClient`, ...).
     * It is the Java/LVL tier only — no `libpairipcore.so`, no `VMRunner` — so the
     * license gate is plain DEX bytecode and can be stubbed. Without that stub a
     * re-signed APK is closed by `LicenseActivity` + `System.exit(0)`.
     *
     * Both ABI splits carry the same versionCode, so either architecture satisfies
     * the target.
     */
    val COMPATIBILITY_NINJA_ARASHI_3 = Compatibility(
        name = "Ninja Arashi 3",
        packageName = "com.bpg.ninjaarashi3",
        apkFileType = ApkFileType.APKS,
        targets = listOf(
            AppTarget(
                version = "1.6",
                versionCodes = mapOf(
                    SupportedAbi.ARM64_V8A to 9,
                    SupportedAbi.ARMEABI_V7A to 9,
                ),
            )
        )
    )
}
