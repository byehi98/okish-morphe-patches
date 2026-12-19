package app.vector.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

/**
 * Vector 3.1.0 (`com.nekki.vector`) — React Native shell + HTML5/WebGL game.
 *
 * The whole game (economy, entitlements, ads, cheats) is plain JavaScript under
 * `assets/www/`, served to the WebView from `assets/www/index.html`. Every patch
 * in this bundle is therefore a `rawResourcePatch` editing text assets, which
 * makes them ABI-independent.
 *
 * Input may be either the APKCube `.apks` bundle or an APKPure `.xapk` bundle.
 * The APKCube 3.1.0 bundle carries BOTH `split_config.arm64_v8a.apk` and
 * `split_config.armeabi_v7a.apk` (plus all locale/density splits); the APKPure
 * xapk variants are built from the same `assets/www/` payload. morphe-cli merges
 * the splits itself, so either bundle is patched directly.
 *
 * Two 3.1.0 builds are in the wild: versionCodes 5000297 and 5000299 (APKPure
 * and APKCube). Both are accepted; the JS patches avoid version-specific
 * minified identifiers (see [app.vector.shared.applyRegexTextReplacements]).
 */
object Constants {
    val COMPATIBILITY_VECTOR = Compatibility(
        name = "Vector",
        packageName = "com.nekki.vector",
        apkFileType = ApkFileType.APKS,
        // Bright green (#00E676) sampled from the Vector launcher icon.
        appIconColor = 0x00E676,
        targets = listOf(
            // versionCode 5000297
            AppTarget(version = "3.1.0")
        )
    )
}
