package app.magictiles3.patches.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

object Constants {
    /**
     * Magic Tiles 3 13.124.006 (versionCode 2022635210) — Unity IL2CPP (metadata v31).
     *
     * Published as an **APKM** bundle (`.apkm`): `base.apk` carries the 13 `classes*.dex`
     * files and `assets/bin/Data/Managed/Metadata/global-metadata.dat`, while the native
     * engine lives in the ABI splits:
     *
     *  - `split_config.arm64_v8a.apk`   → `lib/arm64-v8a/libil2cpp.so`
     *  - `split_config.armeabi_v7a.apk` → `lib/armeabi-v7a/libil2cpp.so`
     *  - `split_UnityDataAssetPack.apk` → Unity Addressables content
     *
     * There is no x86/x86_64 split in this bundle, and no PairIP / libpairipcore.
     * `apkFileType = APKM` is mandatory: the base APK has no `lib/` directory, so a
     * plain-APK patch run would see neither `libil2cpp.so` nor a complete install.
     *
     * No per-ABI `versionCodes` map is declared on purpose: both ABI splits share
     * versionCode 2022635210, and every patch here is keyed by per-ABI native anchors in
     * `libil2cpp.so`, so pinning an ABI would only make the bundle reject installs that
     * provide the other split.
     *
     * Icon colour `0x009CFF` is sampled from the launcher icon in the bundle
     * (`icon.png`, vivid blue `#009CFF` of the piano tiles against the dark `#1E1E1E`
     * background).
     */
    val COMPATIBILITY_MAGICTILES3 = Compatibility(
        name = "Magic Tiles 3",
        packageName = "com.youmusic.magictiles",
        apkFileType = ApkFileType.APKM,
        appIconColor = 0x009CFF,
        targets = listOf(
            AppTarget(version = "13.124.006")
        )
    )
}
