package app.fancypants.patches.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.SupportedAbi

object Constants {
    val COMPATIBILITY_FANCYPANTS = Compatibility(
        name = "Fancy Pants Adventures",
        packageName = "com.overthetopgames.fancypants",
        // Distributed as an XAPK/APKS bundle (base APK + config splits);
        // morphe-cli resolves the bundle itself, so pass the bundle directly.
        apkFileType = ApkFileType.XAPK,
        appIconColor = 0xFF9800,
        targets = listOf(
            // 1.0.53 / versionCode 71 — published splits for both arm64-v8a and
            // armeabi-v7a (the Uptodown bundle ships both ABI splits in one XAPK).
            AppTarget(
                version = "1.0.53",
                versionCodes = mapOf(
                    SupportedAbi.ARM64_V8A to 71,
                    SupportedAbi.ARMEABI_V7A to 71,
                ),
            )
        )
    )
}
