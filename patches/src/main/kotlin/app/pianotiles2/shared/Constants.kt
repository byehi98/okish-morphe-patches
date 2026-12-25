package app.pianotiles2.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.SupportedAbi

object Constants {
    /**
     * Piano Tiles 2 1.13.9 (versionCode 482) — axmol (Cocos2d-x fork) engine.
     *
     * Distributed by APKCube as an `.apks` bundle whose `base.apk` is a **single universal
     * APK** (the seven `split_config.*.apk` files are optional density overlays, not
     * required splits), shipping `lib/arm64-v8a/libpiano.so` (33,658,160 B) and
     * `lib/armeabi-v7a/libpiano.so` (28,901,916 B). Game logic, entitlements (VIP, purchases) and the ad state machine live
     * in those libraries; the nine DEX files only contain SDK glue (Play Billing wrapper, ad
     * mediators, Firebase, Play Games), so every patch here is either a byte-anchored native
     * edit per ABI or a small hook on the Java/native bridge.
     *
     * Both ABIs carry the same versionCode, so either architecture satisfies the target; the
     * native patches apply to whichever library the APK ships.
     *
     * Icon colour `0x1B6FE0` is the blue of the launcher icon's tiles
     * (`res/mipmap-xxhdpi/ic_launcher.png`, dominant blues `#60B0E0`/`#60A0D0` and the app's own
     * `colorPrimary #2c98f0`).
     */
    val COMPATIBILITY_PIANO_TILES_2 = Compatibility(
        name = "Piano Tiles 2",
        packageName = "com.kooapps.pianotiles2gp",
        apkFileType = ApkFileType.APK,
        appIconColor = 0x1B6FE0,
        targets = listOf(
            AppTarget(
                version = "1.13.9",
                versionCodes = mapOf(
                    SupportedAbi.ARM64_V8A to 482,
                    SupportedAbi.ARMEABI_V7A to 482,
                ),
            )
        ),
    )
}
