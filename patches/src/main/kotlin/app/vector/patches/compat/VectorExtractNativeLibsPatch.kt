package app.vector.patches.compat

import app.morphe.patcher.patch.resourcePatch
import app.vector.shared.Constants.COMPATIBILITY_VECTOR
import org.w3c.dom.Element

/**
 * Vector 3.1.0 — force extraction of the bundled ARM native libraries.
 *
 * The APK is built with `android:extractNativeLibs="false"` and ships the
 * libraries uncompressed. On a real ARM device the loader reads them straight
 * from the APK, which is fine. On an x86_64 emulator / Waydroid running the
 * ARM build through libhoudini, SoLoader resolves its `DirectApkSoSource` to
 * `base.apk!/lib/x86_64` (the host's first 64-bit ABI) and crashes with
 * `couldn't find DSO to load: libreactnative.so`, because the APK has no x86_64
 * libraries.
 *
 * Setting `extractNativeLibs="true"` makes PackageManager extract the
 * `lib/arm64-v8a` entries into the app's `nativeLibraryDir`; SoLoader's
 * `ApplicationSoSource` then finds them and libhoudini translates the ARM code.
 *
 * Harmless on real ARM devices (the libraries are simply extracted instead of
 * mapped from the APK).
 */
@Suppress("unused")
val vectorExtractNativeLibsPatch = resourcePatch(
    name = "Extract native libs (emulator)",
    description = "Sets android:extractNativeLibs=true so the ARM-only build can run on " +
        "x86_64 emulators/Waydroid with libhoudini. Not required on real ARM devices.",
    default = false,
) {
    compatibleWith(COMPATIBILITY_VECTOR)

    execute {
        document("AndroidManifest.xml").use { doc ->
            val application = doc.getElementsByTagName("application").item(0) as Element
            val current = application.getAttribute("android:extractNativeLibs")
            if (current == "true") {
                println("Vector native libs: extractNativeLibs already true")
                return@use
            }
            application.setAttribute("android:extractNativeLibs", "true")
            val previous = current.ifEmpty { "unset" }
            println("Vector native libs: set extractNativeLibs=true (was $previous)")
        }
    }
}
