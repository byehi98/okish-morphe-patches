package app.pianotiles2.patches.premium

import app.morphe.patcher.patch.rawResourcePatch
import app.morphe.patches.all.misc.hex.HexPatchBuilder
import app.morphe.patches.all.misc.hex.hexPatch
import app.pianotiles2.shared.Constants.COMPATIBILITY_PIANO_TILES_2

/**
 * Piano Tiles 2 1.13.8 — **Unlock VIP** (native entitlement flip).
 *
 * ### Why the native library, not Java
 *
 * The purchase *grant* path is server-verified (`KaIapGoogleVerifyRequest` →
 * `api.kooappsservers.com`, keys in `assets/data/config_android`), so a forged Java receipt
 * will not survive. The entitlement *reads*, however, are pure local C++ getters on
 * `PianoIapManager` — they only consult in-memory save state and never contact the server:
 *
 * | symbol | arm64-v8a | armeabi-v7a (A32, not Thumb) |
 * |---|---|---|
 * | `PianoIapManager::isVip()` | `0x010cab48` | `0x00c33694` |
 * | `PianoIapManager::getSubscriberType()` | `0x010c854c` | `0x00c31024` |
 *
 * Both are still exported in `.dynsym`, so a future version can re-derive them with
 * `nm -D --defined-only libpiano.so | c++filt`. `.text` has `p_vaddr == p_offset` in both
 * ABIs, so RVA == file offset (verified with `readelf -S`).
 *
 * `isVip()` gates subscription content/benefits, and `getSubscriberType()` is what the UI
 * uses to pick the active tier — **3 is the top/active VIP tier** (lower values are
 * expired/lesser tiers). Forcing both keeps the UI and the engine consistent, so the VIP
 * badges, VIP albums and VIP-only benefits all light up without a server round-trip.
 *
 * ### Sites (each pattern occurs exactly once, same byte length after the edit)
 *
 * arm64 (`lib/arm64-v8a/libpiano.so`), 24 B anchors:
 *
 * ```
 * isVip()             @0x010cab48: ldrb w8,[x0,#0xf0] ; cbz w8, …   -> mov w0,#1 ; ret
 * getSubscriberType() @0x010c854c: ldrb w8,[x0,#0xf0] ; cbz w8, …   -> mov w0,#3 ; ret
 * ```
 *
 * armv7 (`lib/armeabi-v7a/libpiano.so`), 24 B anchors:
 *
 * ```
 * isVip()             @0x00c33694: ldrb r1,[r0,#0x7c] ; cmp r1,#0  -> mov r0,#1 ; bx lr
 * getSubscriberType() @0x00c31024: ldrb r1,[r0,#0x7c] ; cmp r1,#0  -> mov r0,#3 ; bx lr
 * ```
 *
 * The tail of each anchor stays in place as dead code behind the `ret`/`bx lr`, so no
 * surrounding instruction moves and the edit is exactly 8 bytes per site. `hexPatch` throws
 * when an anchor stops matching, so a stale anchor fails the build instead of shipping an
 * APK where VIP silently stays locked. `ignoreMissingTargetFiles = true` keeps the two ABI
 * halves independent even though this APK always ships both.
 *
 * ### Limits
 *
 * - The Play Billing sheet still appears for VIP products; only the entitlement is forced.
 * - `KaAnticheatManager` validates *gameplay* values (score/coins), not entitlement reads,
 *   so flipping getters does not trigger `result_page_cheating_detected`.
 */
private const val LIB_ARM64 = "lib/arm64-v8a/libpiano.so"
private const val LIB_ARMV32 = "lib/armeabi-v7a/libpiano.so"

/**
 * Native VIP sites for both ABIs. Every anchor is anchored on the original prologue bytes
 * and every replacement keeps the anchor's length, so the patch fails closed on a version
 * bump and the instruction stream around each site stays byte-identical.
 */
private val vipSites: HexPatchBuilder.() -> Unit = {
    // ── arm64-v8a ────────────────────────────────────────────────────────────────
    // PianoIapManager::isVip() @0x010cab48 -> mov w0, #1 ; ret
    "08 C0 43 39 C8 00 00 34 08 40 44 39 1F 01 00 71 28 00 80 52 08 15 88 1A" asPatternTo
        "20 00 80 52 C0 03 5F D6 08 40 44 39 1F 01 00 71 28 00 80 52 08 15 88 1A" inFile LIB_ARM64

    // PianoIapManager::getSubscriberType() @0x010c854c -> mov w0, #3 ; ret (top VIP tier)
    "08 C0 43 39 C8 00 00 34 08 40 44 39 1F 01 00 71 28 00 80 52 00 15 88 1A" asPatternTo
        "60 00 80 52 C0 03 5F D6 08 40 44 39 1F 01 00 71 28 00 80 52 00 15 88 1A" inFile LIB_ARM64

    // ── armeabi-v7a (A32 / ARM, not Thumb; file offset == RVA) ───────────────────
    // PianoIapManager::isVip() @0x00c33694 -> mov r0, #1 ; bx lr
    "7C 10 D0 E5 00 00 51 E3 04 00 00 0A 8C 00 D0 E5 01 10 A0 E3 00 00 50 E3" asPatternTo
        "01 00 A0 E3 1E FF 2F E1 04 00 00 0A 8C 00 D0 E5 01 10 A0 E3 00 00 50 E3" inFile LIB_ARMV32

    // PianoIapManager::getSubscriberType() @0x00c31024 -> mov r0, #3 ; bx lr (top VIP tier)
    "7C 10 D0 E5 00 00 51 E3 04 00 00 0A 8C 10 D0 E5 01 00 A0 E3 00 00 51 E3" asPatternTo
        "03 00 A0 E3 1E FF 2F E1 04 00 00 0A 8C 10 D0 E5 01 00 A0 E3 00 00 51 E3" inFile LIB_ARMV32
}

@Suppress("unused")
val pianoTiles2VipUnlockPatch = rawResourcePatch(
    name = "Unlock VIP",
    description = "Forces the native PianoIapManager to report an active VIP subscription " +
        "(isVip = true, subscriber type = 3), unlocking VIP albums, benefits and badges " +
        "without a server check.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_PIANO_TILES_2)

    dependsOn(hexPatch(ignoreMissingTargetFiles = true, block = vipSites))
}
