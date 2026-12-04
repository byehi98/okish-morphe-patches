package app.shadowfight.patches.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

object Constants {
    /**
     * Shadow Fight 2 2.46.0 (com.nekki.shadowfight) ships as an APKM: `base.apk` with 8 DEX
     * files plus `split_config.arm64_v8a` and `split_config.armeabi_v7a` (both ABIs present).
     *
     * [ApkFileType.APKM] makes resource/native patches resolve files from the merged split set,
     * which matters for the (separately added) IL2CPP verify-layer patch that edits
     * `lib/<abi>/libil2cpp.so` in both ABI configs.
     */
    val COMPATIBILITY_SHADOW_FIGHT_2 = Compatibility(
        name = "Shadow Fight 2",
        packageName = "com.nekki.shadowfight",
        apkFileType = ApkFileType.APKM,
        appIconColor = 0xE03A2F,
        targets = listOf(
            AppTarget(version = "2.46.0")
        )
    )
}
