package app.thebonfire.patches.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

object Constants {
    /**
     * The Bonfire: Forsaken Lands 2.8.5 (versionCode 115).
     *
     * Published as an APKM bundle:
     *  - `base.apk`                      (all DEX / assets / global-metadata.dat; no `lib/`)
     *  - `split_config.arm64_v8a.apk`    (arm64-v8a native libs)
     *  - `split_config.armeabi_v7a.apk`  (armeabi-v7a native libs)
     *
     * morphe-cli merges the splits, so both `lib/<abi>/libil2cpp.so` entries are
     * available to the raw resource patch.
     */
    val COMPATIBILITY_THE_BONFIRE = Compatibility(
        name = "The Bonfire",
        packageName = "com.xigmagames.thebonfireFL",
        apkFileType = ApkFileType.APKM,
        appIconColor = 0xE25822,
        targets = listOf(
            AppTarget(version = "2.8.5")
        )
    )
}
