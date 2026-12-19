package app.lemmings.patches.iap

import app.lemmings.patches.shared.Constants.COMPATIBILITY_LEMMINGS
import app.lemmings.patches.shared.NativeBytePatcher
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.rawResourcePatch

/**
 * Lemmings: Puzzle Survival 9.6.2 · **VIP Unlock** — VIP reads as owned/active
 * client-side without purchase. Companion to `lemmingsNativeGrantHookPatch`
 * (`LemmingsNativeGrantHookPatch.kt` — store grant via the game's own reward
 * chain): that covers the store grant funnel; THIS patch covers the
 * subscription/VIP flag.
 *
 * Unity IL2CPP title: every VIP UI read in the game funnels through ONE
 * native method with `(tag=4, period=4)` — 25 caller files verified (all VIP
 * banners, popups, resurrect, store, reward wheels, energy bar, XP system,
 * pinball save, referral, MakerHub, instruction unlocks).
 *
 * **Scope for 9.6.2: arm64-v8a + armeabi-v7a.** The 9.6.2 APKCube `.apks` bundle
 * ships base + `split_config.arm64_v8a.apk` + `split_config.armeabi_v7a.apk`
 * (versionCode 8072), and both native splits are patched. The two anchors are
 * byte-identical to 9.5.1 on both ABIs (prologues unchanged) — only the file
 * offsets moved with the new build:
 *   * arm64: PRIMARY **0x1CC0160**, BACKUP **0x1CC0064**
 *     (9.5.1 was 0x1C89E28 / 0x1C89E8C)
 *   * armv7: PRIMARY **0xE5ECB8**, BACKUP **0xE5EB74**
 *     (9.5.1 was 0xE42C40 / 0xE42CB0)
 * PRIMARY still calls BACKUP at the top, and the body still reads `this+0x38` /
 * `this+0x40` (arm64) and `this+0x20` / `this+0x24` (armv7).
 *
 * Rebase method for 9.6.2: Il2CppDumper (metadata v39) resolved
 * `Subscriptions::IsSubscriptionActive` and `Subscriptions::HasActiveVipTrial`
 * directly from the split's libil2cpp.so + global-metadata.dat; prologues were
 * then byte-verified with capstone on both ABIs. 9.6.2 arm64 lib md5
 * `42456c0ed1c346ba48d2dad6c9ef5dc0` (71,733,312 bytes); 9.6.2 armv7 lib md5
 * `c5b9f5fc64194a513b5da509c3af12ee` (60,496,868 bytes).
 *
 * ============================================================================
 * PRIMARY — `Subscriptions::IsSubscriptionActive` → return true at entry
 * ============================================================================
 * * The CENTRAL VIP/subscription gate. Body: `BL HasActiveVipTrial` → true ⇒
 *   return 1 (early-true path); else `Data.IsSubscriptionActive` on the local
 *   save field (`this+0x38` arm64 / `this+0x20` armv7) → true ⇒ return 1;
 *   else tail-calls the same check on the Nebula/server-override field
 *   (`this+0x40` arm64 / `this+0x24` armv7).
 * * arm64 file offset **0x1CC0160** for 9.6.2 (`VA = file + 0x4000`, lib md5
 *   `42456c0ed1c346ba48d2dad6c9ef5dc0`; 9.5.1 was 0x1C89E28). Entry bytes
 *   (9.6.2 lib, capstone-verified):
 *   `FE 57 BE A9  F4 4F 01 A9  F3 03 02 2A  F4 03 01 2A`
 *   (`stp x30,x21,[sp,#-32]! ; stp x20,x19,[sp,#16] ; mov w19,w2 ; mov w20,w1`)
 *   — byte-identical prologue to 9.5.1, and the body still calls the trial
 *   check (`HasActiveVipTrial` at 0x1CC0064).
 * * Patch: word0/word1 → return-true stub — the trial check, the local-save
 *   read and the Nebula-override tail-call never run.
 *   * arm64 `mov w0,#1 ; ret` = `20008052 C0035FD6`
 * * Guard: arm64 all 16 bytes must match exactly. Mismatch → BACKUP is still
 *   attempted; both mismatch on an ABI → loud [PatchException], never a blind
 *   write.
 *
 * ============================================================================
 * BACKUP — `Subscriptions::HasActiveVipTrial` → return true at entry
 * ============================================================================
 * * The trial shortcut at the top of PRIMARY (`TBNZ → TRUE`): forcing it true
 *   makes PRIMARY return true without touching PRIMARY's bytes, through the
 *   same choke point with an even smaller method. Bundled together with
 *   PRIMARY (disjoint offsets): either one alone is sufficient; both applied is
 *   belt and suspenders against a partially-drifted rebuild.
 * * arm64 file offset **0x1CC0064** for 9.6.2 (9.5.1 was 0x1C89E8C). Entry
 *   bytes:
 *   `FE 7F BF A9  E1 23 00 91  …`
 *   (`stp x30,xzr,[sp,#-16]! ; add x1,sp,#8` — the 3rd word is the
 *   `bl TryGetTrialData`, relocation-sensitive, excluded from the mask).
 * * Patch: same return-true stub as PRIMARY (8 bytes).
 * * Guard: first 8 bytes exact. Mismatch → logged, PRIMARY still stands.
 *
 * Success/grant paths provably untouched: `ShowRewardReceipt`, `ProcessPurchase`
 * and the `AddSubscription` purchase-completion writers are separate methods;
 * the writes are 8 + 8 bytes at two file offsets per ABI.
 *
 * Delivery: top-level `rawResourcePatch` (pure-native DeadTarget shape — no
 * DEX half, so no `bytecodePatch` wrapper needed), ONE listing entry
 * "Lemmings: VIP Unlock", RAW_ONLY forces lib/ extraction so
 * `get("lib/<abi>/libil2cpp.so", true)` resolves.
 *
 * Device test: VIP banners/popups/badges read active; store VIP slots light
 * up; no purchase flow involved.
 */
@Suppress("unused")
val lemmingsVipUnlockPatch = rawResourcePatch(
    name = "Lemmings: VIP Unlock",
    description = "Unlocks VIP status without paying. VIP banners, rewards and bonuses show as active — no subscription needed.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_LEMMINGS)

    execute {
        var patchedAbis = 0
        for (abi in LemmingsVipAbi.all) {
            val lib = get("lib/${abi.id}/libil2cpp.so", true)
            if (!lib.exists()) {
                println("Lemmings VIP unlock: lib/${abi.id}/libil2cpp.so absent — skipping ABI.")
                continue
            }
            applyVipAnchors(lib, abi)
            patchedAbis++
        }
        for (abiId in LemmingsVipAbi.unsupported) {
            val lib = runCatching { get("lib/$abiId/libil2cpp.so", true) }.getOrNull() ?: continue
            if (lib.exists()) {
                println(
                    "Lemmings VIP unlock: WARNING lib/$abiId/libil2cpp.so is present but 9.6.2 " +
                        "$abiId offsets are not derived — this ABI is left UNPATCHED.",
                )
            }
        }
        if (patchedAbis == 0) {
            throw PatchException(
                "Lemmings VIP unlock: no libil2cpp.so found in any supported ABI split " +
                    "(arm64-v8a, armeabi-v7a) — unexpected split layout?",
            )
        }
    }
}

/** Per-ABI VIP anchor set: both sites + the ABI's own return-true stub. */
private class LemmingsVipAbi(
    val id: String,
    val versionNote: String,
    val primaryOffset: Long,
    val primaryOrig: String,
    val primaryLabel: String,
    val backupOffset: Long,
    val backupOrig: String,
    val backupLabel: String,
    val trueStub: String,
) {
    companion object {
        /**
         * 9.6.2 arm64 (md5 42456c0ed1c346ba48d2dad6c9ef5dc0, VA = file + 0x4000).
         * Entry prologues are position-independent (no ADR/BL in the guard).
         */
        val ARM64 = LemmingsVipAbi(
            id = "arm64-v8a",
            versionNote = "9.6.2 arm64 (Il2CppDumper v39 offsets)",
            primaryOffset = 0x1CC0160L,
            primaryOrig = "FE57BEA9F44F01A9F303022AF403012A",
            primaryLabel = "Subscriptions::IsSubscriptionActive (PRIMARY)",
            backupOffset = 0x1CC0064L,
            backupOrig = "FE7FBFA9E1230091",
            backupLabel = "Subscriptions::HasActiveVipTrial (BACKUP)",
            trueStub = "20008052C0035FD6", // mov w0,#1 ; ret
        )

        /**
         * 9.6.2 armeabi-v7a (md5 c5b9f5fc64194a513b5da509c3af12ee, VA == file
         * offset). ARM state (A32), not Thumb. Both anchors are byte-identical
         * to 9.5.1; PRIMARY still begins `bl BACKUP`, so only the absolute
         * offsets moved.
         */
        val ARM32 = LemmingsVipAbi(
            id = "armeabi-v7a",
            versionNote = "9.6.2 armeabi-v7a (Il2CppDumper v39 offsets)",
            primaryOffset = 0xE5ECB8L,
            primaryOrig = "F0482DE90240A0E10150A0E10060A0E1",
            primaryLabel = "Subscriptions::IsSubscriptionActive (PRIMARY)",
            backupOffset = 0xE5EB74L,
            backupOrig = "10402DE908D04DE2",
            backupLabel = "Subscriptions::HasActiveVipTrial (BACKUP)",
            trueStub = "0100A0E31EFF2FE1", // mov r0,#1 ; bx lr
        )

        /** Both 9.6.2 ABI splits are supported. */
        val all = listOf(ARM64, ARM32)

        /** ABIs whose 9.6.2 offsets are not derived yet — none. */
        val unsupported = emptyList<String>()
    }
}

/**
 * Applies the VIP true-stubs for one ABI: PRIMARY first, then BACKUP (disjoint
 * methods — both are applied when both anchors match). Throws
 * [PatchException] (no write) if NEITHER anchor matches — a moved build must
 * fail loudly, never corrupt the lib.
 */
private fun applyVipAnchors(lib: java.io.File, abi: LemmingsVipAbi) {
    val tag = "Lemmings VIP unlock [${abi.id}]"
    println("$tag: patching ${lib.name} (${lib.length()} bytes; ${abi.versionNote})")

    val primary = NativeBytePatcher.apply(
        lib, abi.primaryOffset, abi.primaryOrig, abi.trueStub, abi.primaryLabel, tag,
    )
    val backup = NativeBytePatcher.apply(
        lib, abi.backupOffset, abi.backupOrig, abi.trueStub, abi.backupLabel, tag,
    )
    if (!primary && !backup) {
        throw PatchException(
            "$tag: NEITHER anchor matched " +
                "(PRIMARY file 0x${abi.primaryOffset.toString(16)}, " +
                "BACKUP file 0x${abi.backupOffset.toString(16)}). " +
                "libil2cpp.so layout changed — unsupported app version?",
        )
    }
    if (!primary) {
        println(
            "$tag: PRIMARY anchor mismatch — BACKUP applied, " +
                "VIP still unlocks through the trial shortcut.",
        )
    }
    if (!backup) {
        println(
            "$tag: BACKUP anchor mismatch — PRIMARY applied, " +
                "VIP unlocks through the central gate.",
        )
    }
}
