package app.headsoccer.patches.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

object Constants {
    val COMPATIBILITY_HEAD_SOCCER = Compatibility(
        name = "Head Soccer",
        packageName = "com.dnddream.headsoccer.android",
        // 8.0.2 ships as a split bundle (XAPK/APKS): base APK plus UnityDataAssetPack,
        // split_config.arm64_v8a and split_config.armeabi_v7a. morphe-cli is fed the
        // .apks directly and merges the splits itself.
        apkFileType = ApkFileType.APKS,
        // Sampled from the APK's own `icon.png`: the launcher art is Head Soccer's deep
        // navy ball (#041260) with a bright blue ring (#0496EC). #0496EC is the more
        // distinctive brand accent, so it drives the chip colour.
        appIconColor = 0x0496EC,
        targets = listOf(
            AppTarget(version = "8.0.2")
        ),
    )
}