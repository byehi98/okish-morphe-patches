package app.lemmings.patches.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

object Constants {
    val COMPATIBILITY_LEMMINGS = Compatibility(
        name = "Lemmings: Puzzle Survival",
        packageName = "com.sadpuppy.lemmings",
        // APKCube .apks bundle: base.apk + split_config.arm64_v8a.apk /
        // split_config.armeabi_v7a.apk native splits (morphe-cli resolves the
        // bundle itself).
        apkFileType = ApkFileType.APKS,
        // Sampled from the app icon: warm sunset-orange accent
        // (dominant icon tone, with a dark-navy secondary).
        appIconColor = 0xFFAD71,
        targets = listOf(
            AppTarget(version = "9.6.2"),
        ),
    )
}
