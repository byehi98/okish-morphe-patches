package app.vector.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

/**
 * Vector 3.2.0 (`com.nekki.vector`) — React Native shell + HTML5/WebGL game.
 *
 * The whole game (economy, entitlements, ads, cheats) is plain JavaScript under
 * `assets/www/`, served to the WebView from `assets/www/index.html`. Every patch
 * in this bundle is therefore a `rawResourcePatch` editing text assets, which
 * makes them ABI-independent.
 *
 * Input is an APKMirror `.apkm` bundle. The 4arch 3.2.0 bundles carry BOTH
 * `split_config.arm64_v8a.apk` and `split_config.armeabi_v7a.apk` (plus x86,
 * x86_64, locale and density splits); morphe-cli merges the splits itself, so
 * the bundle is patched directly and the patched APK covers both ARM ABIs.
 *
 * Only the 3.2.0 build (versionCode 5000305) is kept in `targets`; the JS
 * patches avoid version-specific minified identifiers (see
 * [app.vector.shared.applyRegexTextReplacements]).
 */
object Constants {
    val COMPATIBILITY_VECTOR = Compatibility(
        name = "Vector",
        packageName = "com.nekki.vector",
        apkFileType = ApkFileType.APKM,
        // Bright green (#00E676) sampled from the Vector launcher icon.
        appIconColor = 0x00E676,
        targets = listOf(
            // versionCode 5000305
            AppTarget(version = "3.2.0")
        )
    )
}
