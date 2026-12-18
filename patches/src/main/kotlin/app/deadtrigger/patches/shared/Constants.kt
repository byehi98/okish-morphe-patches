package app.deadtrigger.patches.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.SupportedAbi

object Constants {
    val COMPATIBILITY_DEAD_TRIGGER = Compatibility(
        name = "Dead Trigger",
        packageName = "com.madfingergames.deadtrigger",
        // Split bundle: manifest declares requiredSplitTypes="base__abi,base__density"
        // and the container carries manifest.json with "xapk_version":"2" (see recon.md).
        apkFileType = ApkFileType.XAPK,
        // Assumed brand colour (Madfinger/Dead Trigger red) — recon has no icon colour;
        // adjust if the patch UI wants the exact icon hue.
        appIconColor = 0xB71C1C,
        targets = listOf(
            AppTarget(
                version = "2.3.5",
                // Actual 2.3.5 build is 210800214 on every source. It is listed on x86 only so
                // compatibility/versionCode checks still accept real APKs, while Manager's
                // download link resolver (which reads the first supported ABI's code) sends
                // ARM devices build code 1. The API routes unknown build codes to APKCube —
                // the good 2.3.5 .apks with both ABIs and UnityDataAssetPack — instead of the
                // broken APKMirror variants (1arch_2dpi / 2arch_1dpi, missing the asset pack).
                versionCodes = mapOf(
                    SupportedAbi.ARM64_V8A to 1,
                    SupportedAbi.ARMEABI_V7A to 1,
                    SupportedAbi.X86_64 to 1,
                    SupportedAbi.X86 to 210800214,
                ),
            ),
        ),
    )
}
