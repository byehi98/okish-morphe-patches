package app.deadtarget.patches.unlock

import app.deadtarget.patches.shared.Constants.COMPATIBILITY_DEAD_TARGET
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.rawResourcePatch
import java.io.File
import java.io.RandomAccessFile
import kotlin.io.readBytes

/**
 * Dead Target: Offline Games 3D 4.189.0 — All items owned (arm64-v8a + armeabi-v7a).
 *
 * Every gun, gun skin, glove and drone shows as unlocked and can be equipped. The save file
 * is not changed. This is a pure static edit of every `lib/<abi>/libil2cpp.so` the bundle
 * ships.
 *
 * ============================================================================
 * DUAL-ABI SUPPORT (why this file has two anchor tables)
 * ============================================================================
 * 4.189.0 (versionCode 589009267) is published in two shapes:
 *   * APKPure / config splits — the **armeabi-v7a** split only (`base` +
 *     `UnityDataAssetPack.apk` + `config.armeabi_v7a.apk`), libil2cpp.so = 76,491,708 B of
 *     **A32/ARM** code.
 *   * Other mirrors / re-split bundles (e.g. `apkcube`, and what `apkeep` downloads today)
 *     — **both** `config.arm64_v8a.apk` and `config.armeabi_v7a.apk`, so the merged APK
 *     contains `lib/arm64-v8a/libil2cpp.so` (85,267,240 B of **AArch64**) *and* the 32-bit
 *     library.
 *
 * The previous revision hard-coded `get("lib/armeabi-v7a/libil2cpp.so", true)` and then
 * unconditionally `readBytes()`. On an arm64-only merged APK that path does not exist, so
 * the patch died with `FileNotFoundException: .../lib/armeabi-v7a/libil2cpp.so`. Both ABI
 * paths are now probed while the *other* architectures of the same release are left
 * untouched:
 *   * `get(path, true)` returns a `File` even for a missing entry, so `exists()` gates the
 *     read — a single-ABI APK patches its one library and never touches the absent path;
 *   * the merged APK of the compiling download is patched for **every** ABI it contains,
 *     so the game works on arm64 devices and arm32 devices alike;
 *   * if neither path exists the patch aborts with an explicit error instead of an ENOENT.
 *
 * ============================================================================
 * ADDRESSING
 * ============================================================================
 * * armeabi-v7a: `RVA == FILE OFFSET` (`RVA:`/`Offset:`/`VA:` identical for every method).
 * * arm64-v8a: the executable LOAD segment is offset by 0x4000, so
 *   `file offset = VA - 0x4000`. The anchors below are matched by content, so the delta is
 *   only provenance.
 *
 * All fifteen sites were re-derived from Il2CppDumper runs against both shipped libraries.
 *
 * ============================================================================
 * THE FIFTEEN SITES AND WHAT EACH ONE FIXES
 * ============================================================================
 * Ownership in the 32-bit build is still "id present in a collection":
 *   * `Dictionary<int,int>.ContainsKey` — one shared generic implementation at 0x02D4E0A0,
 *     used by the guns (UserData.inventory), drones (UserData.droneInventory) and the
 *     raid-boss item list.
 *   * `List<int>.Contains` — the shared instantiation at 0x033288AC, used for
 *     UserData.listHandSkin (gloves).
 *
 *  | # | Site | RVA = offset | Edit | Why |
 *  |---|------|--------------|------|-----|
 *  | 1 | DSystem.IsGunUnlock(int) entry | 0x013ADA0C | `mov r0,#1; bx lr` | gun tile "owned" predicate (tail-`b` into ContainsKey) |
 *  | 2 | DSystem.IsOwnGlove(string) entry | 0x0139594C | `mov r0,#1; bx lr` | glove icon check by picName |
 *  | 3 | DSystem.CheckHaveGun(int) entry | 0x013A647C | `mov r0,#1; bx lr` | gun-skin ownership (tail-`b` into ContainsKey) |
 *  | 4 | DroneItemCtrl.Refresh inline call | 0x0197C2A0 | `bl`→`mov r0,#1` | drone tile icon |
 *  | 5 | GloveItemCtrl.Refresh inline call | 0x019A1400 | `bl List.Contains`→`mov r0,#1` | glove tile icon |
 *  | 6 | WeaponShopView.IsOwnedItem(int) entry | 0x01215E50 | `mov r0,#1; bx lr` | gun shop button shows Equip/Upgrade, not Buy |
 *  | 7 | DSystem.FixedWrongEquipWeapon branch | 0x013A23B8 | `bne`→`b` | keep the equipped gun slot instead of repairing it away |
 *  | 8 | DSystem.GetOwnedGunConfigById gate | 0x013A2A28 | `beq`→`nop` | do not return null for an un-owned gun |
 *  | 9 | DSystem.GetCurEquipedGunBattle inventory gate | 0x013A2EC4 | `beq`→`nop` | same, on the battle-prep path |
 *  | 10 | RaidbossSelectionView.CheckItemLocked entry | 0x011C633C | `mov r0,#0; bx lr` | raid-boss items never locked (predicate is inverted) |
 *  | 11 | GlovesView.RefreshButtons inline call | 0x0114393C | `bl HasGlove`→`mov r0,#1` | gloves shop Equip button |
 *  | 12 | ControlGloveSkin.RefreshButtons inline call | 0x01699280 | `bl`→`mov r0,#1` | gloves in-battle Equip button |
 *  | 13 | DroneShopView.SetupButtonEquip inline call | 0x0113F5FC | `bl`→`mov r0,#1` | drone Equip button appears |
 *  | 14 | DroneShopView.SetupButtonUnlock inline call | 0x0113F7BC | `bl`→`mov r0,#1` | drone caption/price label (cosmetic; drop this one freely) |
 *  | 15 | GlovesView.RefreshButtons inline List.Contains | 0x01143764 | `bl`→`mov r0,#1` | gloves menu Equip button instead of Get |
 *
 * Notes that matter when re-targeting a future build:
 *  * Sites 4, 5, 11–15 are **mid-function** edits. The 4-byte `bl` is replaced by a
 *    complete 4-byte `mov r0,#1` (no `nop` filler needed on ARM32), so the enclosing method
 *    runs on with `r0 = 1` and takes its "owned" path.
 *  * Site 7 replaces `bne` (`1A 00 00 11`) with the unconditional `b` of the same
 *    displacement (`EA 00 00 11`, target 0x013A2404), so an equipped slot is kept even when
 *    the gun id is absent from `inventory`. `nop` would be wrong here — it falls into the
 *    repair block.
 *  * Sites 8 and 9 replace `beq` with the ARM `nop` hint (`E3 20 F0 00`), so control falls
 *    through into the happy path that already sits at the next instruction. Safe because
 *    `DUtil.GetLevelItem` returns a static default level for an un-owned id instead of
 *    throwing or returning null.
 *  * Site 10's predicate returns `!inventory.ContainsKey(id)`, so "never locked" is a
 *    constant **false**, not true.
 *  * 4.189.0 wraps the GlovesView check in `ProgressRoadHelper.HasGlove(HandSkinRecord)` at
 *    0x0114393C (arm32) / 0x02041A14 (arm64); site 11 stubs that call instead of the older
 *    inline `List<int>.Contains`.
 *  * Site 11 only forces the later HasGlove check, which toggles Btn_Get's interactable
 *    flag. GlovesView.RefreshButtons chooses between Btn_Use (Equip) and Btn_Get (Get)
 *    earlier via `listHandSkin.Contains(curGloveIndex)`, so site 15 forces that call to
 *    true as well; otherwise the menu stays on the "Get" button.
 *
 * ============================================================================
 * ANCHOR UNIQUENESS
 * ============================================================================
 * 4-byte instruction encodings are useless as anchors (`mov r0,#1` occurs thousands of
 * times), and even the handful of 12-byte prologues are shared (e.g. `IsGunUnlock` and
 * `CheckHaveGun` have identical first instructions). Each site therefore carries a 36- or
 * 48-byte window verified to occur **exactly once** in the 76 MB library, and the window
 * always starts at the offset that will be written, so the match also pins *which*
 * instruction is being replaced. A missing or ambiguous window aborts the patch before a
 * single byte is written.
 *
 * ============================================================================
 * DELIVERY
 * ============================================================================
 * `PatchEngine` merges the XAPK splits into one APK first, then a `rawResourcePatch`
 * anywhere in the set forces `ResourceMode.RAW_ONLY`, so `get("lib/armeabi-v7a/
 * libil2cpp.so", true)` resolves the raw-extracted library. Every write is same-length in
 * place (8-over-8 at the five entry sites, 4-over-4 at the ten inline sites — 80 bytes
 * total), so `detectFileChanges()` picks each up via `lastModified` and
 * `ApkUtils.applyTo` overlays them into the rebuilt, re-signed APK.
 *
 * ============================================================================
 * SCOPE
 * ============================================================================
 * * No ads (`../ads/InstantRewardedVideoPatch.kt`), no currency
 *   (`./UnlimitedCurrencyPatch.kt`).
 * * No `DSystem.EnableGod` / `EnablePhoenix` / `showcheat` — those need a runtime companion
 *   `.so` for the cheat methods and are deliberately out of scope.
 * * Both shipped architectures are covered; there is no "arm64 missing" blind spot any more.
 *
 * Discovery: a top-level `val … = rawResourcePatch(…)` IS a public static Patch-valued
 * field, which is what `PatchLoader` scans, so list-patches shows exactly one
 * "All items owned" entry for Dead Target.
 */
@Suppress("unused")
val allItemsOwnedPatch = rawResourcePatch(
    name = "All items owned",
    description = "Every gun, skin, glove and drone shows as unlocked, and you can equip any " +
        "of them. Your save file is not changed.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_DEAD_TARGET)

    execute {
        // Probe every ABI the merged bundle actually ships (alphabetical order keeps logs
        // deterministic). exists() gates readBytes(): get() hands back a File even when the
        // entry is absent, which is exactly how the old code crashed on arm64-only APKs.
        var patched = 0
        for ((abi, anchors) in listOf(
            "arm64-v8a" to ARM64_ITEM_ANCHORS,
            "armeabi-v7a" to ARM32_ITEM_ANCHORS,
        )) {
            val lib = get("lib/$abi/libil2cpp.so", true)
            if (!lib.exists()) {
                println("Dead Target all items owned: lib/$abi/libil2cpp.so absent — skipping ABI")
                continue
            }
            applyItemAnchors(lib, anchors, abi)
            patched++
        }
        if (patched == 0) {
            throw PatchException(
                "Dead Target all items owned: neither lib/arm64-v8a/libil2cpp.so nor " +
                    "lib/armeabi-v7a/libil2cpp.so is present — unsupported app version or " +
                    "split layout?",
            )
        }
        println("Dead Target all items owned: applied to $patched ABI(s)")
    }
}

/**
 * One guarded byte-range replacement in `libil2cpp.so`.
 *
 * [anchorHex] is the ORIGINAL 36/48-byte window (must occur exactly ONCE in the library);
 * [replacementHex] is written over the first bytes of that window — 8 bytes at the five
 * function-entry sites, 4 bytes at the nine mid-function sites.
 *
 * Named `ItemAnchor`, not `Anchor`, because this file shares package
 * `app.deadtarget.patches.unlock` with `UnlimitedCurrencyPatch.kt`, which already declares a
 * private top-level `Anchor`. Kotlin reports a hard `Redeclaration` for a second same-named
 * private top-level class in one package. The shape is identical, only the identifier
 * differs; the same reasoning renames [ARM32_ITEM_ANCHORS] / [applyItemAnchors] and is why
 * the stub constants below are named after what they *do* rather than reusing
 * `STUB_INT64`/`STUB_INT32` (the file-private helpers `hex`, `indexOfAll`, `toHex` are
 * legitimately duplicated and deliberately kept byte-identical).
 */
private class ItemAnchor(
    /** Human label used in logs and [PatchException] messages. */
    val label: String,
    /** Virtual address from Il2CppDumper's script.json (= file offset in this ELF). */
    val va: Long,
    /** Exact file offset — identical to [va] for this 32-bit ELF. */
    val fileOffset: Long,
    /** Hex of the ORIGINAL window — must occur exactly once, or the patch aborts. */
    val anchorHex: String,
    /** Hex of the replacement written at that window's first bytes. */
    val replacementHex: String,
)

/**
 * `mov r0,#1 ; bx lr` (E3 A0 00 01 / E1 2F FF 1E) — for the five **function-entry** sites.
 */
private const val BOOL_TRUE = "0100A0E31EFF2FE1"

/**
 * `mov r0,#0 ; bx lr` — site 10 only, the inverted predicate.
 */
private const val BOOL_FALSE = "0000A0E31EFF2FE1"

/**
 * `mov r0,#1` alone, **no `ret`** — for the nine **mid-body** sites. Replaces the 4-byte
 * `bl` that would have consulted the ownership collection, so the enclosing method runs on
 * with `r0 = 1` and takes its "owned" path (at the tile sites it has to load `_iconOwned`
 * and call `SetActive`; at the equip-button sites it has to reach
 * `Btn_Use`/`_btnEquip.gameObject.SetActive(true)`).
 */
private const val BOOL_TRUE_W = "0100A0E3"

/**
 * `b #+0x44` — site 7 only. Replaces the `bne +0x44` in `DSystem.FixedWrongEquipWeapon`
 * with an unconditional branch to the same target (0x0137F754), so an equipped slot is kept
 * even when the gun id is absent from `inventory`.
 *
 * Byte order matters: A32 stores the instruction word little-endian, so `b +0x44`
 * (word 0xEA000011) is written `11 00 00 EA`. The original constant, `EA 00 00 11`, decoded
 * to `andeq r0, r0, sl, ror #1` — a harmless no-op that left the slot to be repaired away.
 */
private const val BRANCH_KEEP_SLOT = "110000EA"

/**
 * ARM `nop` hint (E3 20 F0 00) — sites 8 and 9. Replaces the `beq` "not owned → return
 * null" early-out in the two gun-record resolvers, so control falls through to the happy
 * path already sitting at the next instruction.
 */
private const val NOP_FALLTHROUGH = "00F020E3"

// ─────────────────────────────────────────────────────────────────────────────
// AArch64 encodings (arm64-v8a). Little-endian instruction words:
//   mov w0, #1        = 52 80 00 20
//   mov w0, #0        = 52 80 00 00
//   ret               = D6 5F 03 C0
//   nop               = D5 03 20 1F
// The branch values are computed for the individual call sites below.
// ─────────────────────────────────────────────────────────────────────────────

/** `mov w0,#1 ; ret` — arm64 function-entry stub (8 bytes). */
private const val BOOL_TRUE_64 = "20008052C0035FD6"

/** `mov w0,#0 ; ret` — arm64 inverted-predicate entry stub (8 bytes). */
private const val BOOL_FALSE_64 = "00008052C0035FD6"

/** `mov w0,#1` alone, no `ret` — arm64 mid-body `bl` replacement (4 bytes). */
private const val BOOL_TRUE_W_64 = "20008052"

/**
 * `b 0x0220CD04` from 0x0220CCDC — site 7 on arm64. The original is
 * `tbnz w0,#0,0x0220CD04` ("owned → keep the equipped slot"); the unconditional branch
 * keeps that slot for un-owned ids too.
 */
private const val BRANCH_KEEP_SLOT_64 = "0A000014"

/** AArch64 `nop` — arm64 sites 8 and 9. */
private const val NOP_FALLTHROUGH_64 = "1F2003D5"

/**
 * The fifteen arm64-v8a sites (AArch64). Addresses are the Il2CppDumper VAs;
 * `fileOffset = VA - 0x4000`. Every window was verified to occur exactly once in the
 * 85,267,240-byte library.
 */
private val ARM64_ITEM_ANCHORS = listOf(
    // Site 1: gun tile icon. 0x02215824.
    ItemAnchor(
        label = "DSystem.IsGunUnlock -> true (gun tile icon)",
        va = 0x0221582c,
        fileOffset = 0x0221182c,
        anchorHex = "FE57BEA9F44F01A9557A0190A8AA7D39F303012A",
        replacementHex = BOOL_TRUE_64,
    ),
    // Site 2: gloves by picName. 0x02203428.
    ItemAnchor(
        label = "DSystem.IsOwnGlove(string) -> true (gloves: hand-skin picName check)",
        va = 0x02203430,
        fileOffset = 0x021ff430,
        anchorHex = "FE0F1DF8F65701A9F44F02A9D67A01D0555F0190C8967D39",
        replacementHex = BOOL_TRUE_64,
    ),
    // Site 3: gun skins. 0x0220FF84.
    ItemAnchor(
        label = "DSystem.CheckHaveGun -> true (gun skins)",
        va = 0x0220ff8c,
        fileOffset = 0x0220bf8c,
        anchorHex = "FE57BEA9F44F01A9757A01D0A8CA7D39F303012A",
        replacementHex = BOOL_TRUE_64,
    ),
    // Site 4: DroneItemCtrl.Refresh, `bl Dictionary<int,int>.ContainsKey` @0x02677158.
    ItemAnchor(
        label = "DroneItemCtrl.Refresh inline droneInventory.ContainsKey -> true (drone tile)",
        va = 0x02677160,
        fileOffset = 0x02673160,
        anchorHex = "F1EF4194682240F9080800B401000012E00308AA",
        replacementHex = BOOL_TRUE_W_64,
    ),
    // Site 5: GloveItemCtrl.Refresh, `bl List<int>.Contains` @0x026933E8.
    ItemAnchor(
        label = "GloveItemCtrl.Refresh inline listHandSkin.Contains -> true (glove tile icon)",
        va = 0x026933f0,
        fileOffset = 0x0268f3f0,
        anchorHex = "290856940200001420008052682640F9680300B4",
        replacementHex = BOOL_TRUE_W_64,
    ),
    // Site 6: WeaponShopView.IsOwnedItem entry. 0x020E0D90.
    ItemAnchor(
        label = "WeaponShopView.IsOwnedItem -> true (gun shop button: Equip/Upgrade not Buy)",
        va = 0x020e0d98,
        fileOffset = 0x020dcd98,
        anchorHex = "FE57BEA9F44F01A9F58301B0A8CE5B39F303012A",
        replacementHex = BOOL_TRUE_64,
    ),
    // Site 7: FixedWrongEquipWeapon, `tbnz w0,#0` @0x0220CCDC.
    ItemAnchor(
        label = "DSystem.FixedWrongEquipWeapon -> always keep the equipped gun slot",
        va = 0x0220cce4,
        fileOffset = 0x02208ce4,
        anchorHex = "4001003768DA40F9880900B4008940F9200900B4",
        replacementHex = BRANCH_KEEP_SLOT_64,
    ),
    // Site 8: GetOwnedGunConfigById, `tbz w0,#0` @0x0220D180.
    ItemAnchor(
        label = "DSystem.GetOwnedGunConfigById -> do not return null for an un-owned gun",
        va = 0x0220d188,
        fileOffset = 0x02209188,
        anchorHex = "C0060036E85E01B008D147F9000140F908E040B9",
        replacementHex = NOP_FALLTHROUGH_64,
    ),
    // Site 9: GetCurEquipedGunBattle, inventory `tbz w0,#0` @0x0220D4B4.
    // The earlier ContainsKey calls at 0x0220D30C / 0x0220D350 / 0x0220D3C0 operate on
    // userData.equipedItems (#0x110) and must NOT be touched (that migration block ends in Add()).
    ItemAnchor(
        label = "DSystem.GetCurEquipedGunBattle -> do not return null for an un-owned gun",
        va = 0x0220d4bc,
        fileOffset = 0x022094bc,
        anchorHex = "A0060036E85E01B008D147F9931240B9000140F9",
        replacementHex = NOP_FALLTHROUGH_64,
    ),
    // Site 10: RaidbossSelectionView.CheckItemLocked entry — predicate is inverted.
    ItemAnchor(
        label = "RaidbossSelectionView.CheckItemLocked -> false (raid-boss items never locked)",
        va = 0x020a3dfc,
        fileOffset = 0x0209fdfc,
        anchorHex = "FE57BEA9F44F01A9D48501D0356A01F088865239",
        replacementHex = BOOL_FALSE_64,
    ),
    // Site 11: GlovesView.RefreshButtons, `bl HasGlove` @0x02041A14.
    ItemAnchor(
        label = "GlovesView.RefreshButtons inline HasGlove -> true (gloves shop equip)",
        va = 0x02041a1c,
        fileOffset = 0x0203da1c,
        anchorHex = "B52C0194A0000036603640F9600D00B421008052",
        replacementHex = BOOL_TRUE_W_64,
    ),
    // Site 12: ControlGloveSkin.RefreshButtons, `bl List<int>.Contains` @0x0244F048.
    ItemAnchor(
        label = "ControlGloveSkin.RefreshButtons inline listHandSkin.Contains -> true (battle gloves equip)",
        va = 0x0244f050,
        fileOffset = 0x0244b050,
        anchorHex = "11195F94A0070036951240B902000014F5031F2A",
        replacementHex = BOOL_TRUE_W_64,
    ),
    // Site 13: DroneShopView.SetupButtonEquip, `bl ContainsKey` @0x0203E788.
    ItemAnchor(
        label = "DroneShopView.SetupButtonEquip inline droneInventory.ContainsKey -> true (drone equip button)",
        va = 0x0203e790,
        fileOffset = 0x0203a790,
        anchorHex = "65D25A94A80240F9F503002AE00308AA05874B94",
        replacementHex = BOOL_TRUE_W_64,
    ),
    // Site 14: DroneShopView.SetupButtonUnlock, `bl ContainsKey` @0x0203E8C8 (cosmetic).
    ItemAnchor(
        label = "DroneShopView.SetupButtonUnlock inline droneInventory.ContainsKey -> true (drone caption, label only)",
        va = 0x0203e8d0,
        fileOffset = 0x0203a8d0,
        anchorHex = "15D25A94685240F9281700B4A0000036746D01F0",
        replacementHex = BOOL_TRUE_W_64,
    ),
    // Site 15: GlovesView.RefreshButtons, `bl List<int>.Contains` @0x020418F4.
    // This is the gate that selects between Btn_Use (Equip) and Btn_Get (Get) for the
    // selected glove; the HasGlove call patched by site 11 only toggles Btn_Get's
    // interactable flag. Forcing Contains -> true binds the glove as owned so the Equip
    // button is shown instead of Get.
    ItemAnchor(
        label = "GlovesView.RefreshButtons inline listHandSkin.Contains -> true (gloves menu Equip button instead of Get)",
        va = 0x020418f4,
        fileOffset = 0x0203d8f4,
        anchorHex = "E84E6F94C0070036951240B902000014F5031F2A",
        replacementHex = BOOL_TRUE_W_64,
    ),
)

/**
 * The fifteen sites. Every anchor window was verified to occur exactly once in the shipped
 * `libil2cpp.so`; the single hit is the documented file offset in all fifteen cases.
 */
private val ARM32_ITEM_ANCHORS = listOf(
    // ---- Site 1: GUN TILE ICON. Function entry: 0xE92D4070 `push {r4,r5,r6,lr}`, body
    // tail-`b`s into Dictionary<int,int>.ContainsKey at 0x02D4E0A0. Display only; the
    // equip/use gates are sites 6–10. 8-byte entry write.
    ItemAnchor(
        label = "DSystem.IsGunUnlock -> true (gun tile icon)",
        va = 0x013ad9fc,
        fileOffset = 0x013ad9fc,
        anchorHex =
            "70402DE964609FE50050A0E10140A0E1" +
                "06608FE00000D6E5000050E30400001A" +
                "4C009FE500009FE7C8BDEFEB0100A0E3",
        replacementHex = BOOL_TRUE,
    ),
    // ---- Site 2: GLOVES (primary). Function entry: 0xE92D4070 `push {r4,r5,r6,lr}`.
    // `IsOwnGlove(string glovename)` — a 36-byte window is already unique here.
    ItemAnchor(
        label = "DSystem.IsOwnGlove(string) -> true (gloves: hand-skin picName check)",
        va = 0x0139593c,
        fileOffset = 0x0139593c,
        anchorHex =
            "70402DE980619FE50040A0E10150A0E1" +
                "06608FE00000D6E5000050E30A00001A" +
                "68019FE5",
        replacementHex = BOOL_TRUE,
    ),
    // ---- Site 3: GUN SKINS. Function entry: 0xE92D4070 `push {r4,r5,r6,lr}`, tail-`b`
    // into the same ContainsKey at 0x02D4E0A0. Its first 36 bytes are identical to site 1,
    // so the 48-byte window is required.
    ItemAnchor(
        label = "DSystem.CheckHaveGun -> true (gun skins)",
        va = 0x013a646c,
        fileOffset = 0x013a646c,
        anchorHex =
            "70402DE964609FE50050A0E10140A0E1" +
                "06608FE00000D6E5000050E30400001A" +
                "4C009FE500009FE72CDBEFEB0100A0E3",
        replacementHex = BOOL_TRUE,
    ),
    // ---- Site 4: DRONES. *** MID-FUNCTION INLINE EDIT *** `bl 0x02D4E0A0`
    // (Dictionary<int,int>.ContainsKey) inside DroneItemCtrl.Refresh; `ldr r5,[r5,#0xA0]`
    // two instructions earlier pins UserData.droneInventory, `ldr r6,[r6,#0x8]` pins
    // DroneConfig.id. The result is moved to r5 and fed to `SetActive`. 4-byte write.
    ItemAnchor(
        label = "DroneItemCtrl.Refresh inline droneInventory.ContainsKey -> true (drone tile)",
        va = 0x0197c290,
        fileOffset = 0x0197c290,
        anchorHex =
            "C6474FEB206094E50050A0E1000056E3" +
                "0000001A3D84D8EB0600A0E10510A0E1" +
                "0020A0E3",
        replacementHex = BOOL_TRUE_W,
    ),
    // ---- Site 5: GLOVES TILE ICON. *** MID-FUNCTION INLINE EDIT *** `bl 0x033288AC`
    // (List<int>.Contains) inside GloveItemCtrl.Refresh; `ldr r7,[r7,#0x310]` pins
    // UserData.listHandSkin. Needed on top of site 2 because this tile inlines the test
    // instead of calling IsOwnGlove. The `mov r6,#1` at +0x10 is the game's OWN
    // gloveId==0 "always owned" shortcut, not something this patch writes. 4-byte write.
    ItemAnchor(
        label = "GloveItemCtrl.Refresh inline listHandSkin.Contains -> true (glove tile icon)",
        va = 0x019a13f0,
        fileOffset = 0x019a13f0,
        anchorHex =
            "711D66EB0060A0E1000000EA0160A0E3" +
                "247094E5000057E30000001AE3EFD7EB" +
                "0700A0E1",
        replacementHex = BOOL_TRUE_W,
    ),
    // ---- Site 6: GUNS SHOP ACTION BUTTON. Function entry: 0xE92D4070 `push {r4,r5,r6,lr}`.
    // Body tail-`b`s into ContainsKey at 0x02D4E0A0 after `ldr r5,[r5,#0xF4]`
    // (this._data.Inventory). The shop's only ownership predicate (9 call sites); its caller
    // picks the Equip/Upgrade wiring over the Unlock/Buy wiring. 48-byte window because the
    // first 36 bytes are shared with sites 1/3. 8-byte write.
    ItemAnchor(
        label = "WeaponShopView.IsOwnedItem -> true (gun shop button: Equip/Upgrade not Buy)",
        va = 0x01215e40,
        fileOffset = 0x01215e40,
        anchorHex =
            "70402DE954609FE50050A0E10140A0E1" +
                "06608FE00000D6E5000050E30400001A" +
                "3C009FE500009FE7B71CF6EB0100A0E3",
        replacementHex = BOOL_TRUE,
    ),
    // ---- Site 7: GUNS LOADOUT REPAIR. *** MID-FUNCTION BRANCH EDIT *** `bne 0x013A2404`
    // — "owned, keep the equipped slot" — right after `bl 0x02D4E0A0` + `cmp r0,#0` inside
    // DSystem.FixedWrongEquipWeapon. Replaced with an unconditional `b` to the same target,
    // so the slot is never overwritten with the fallback gun id. Runs on every
    // SetupEquipment(). 4-byte write, no `ret`.
    ItemAnchor(
        label = "DSystem.FixedWrongEquipWeapon -> always keep the equipped gun slot",
        va = 0x013a23a8,
        fileOffset = 0x013a23a8,
        anchorHex =
            "1100001AF85099E5000055E30000001A" +
                "F8EBEFEBB05095E5000054E30170A0E3" +
                "02700003",
        replacementHex = BRANCH_KEEP_SLOT,
    ),
    // ---- Site 8: GUN RECORD RESOLVER. *** MID-FUNCTION BRANCH EDIT *** `beq 0x013A2B30`
    // — "not in inventory -> return null" — right after ContainsKey inside
    // DSystem.GetOwnedGunConfigById. Replaced with `nop` so control falls through to the
    // happy path. 4-byte write, no `ret`.
    ItemAnchor(
        label = "DSystem.GetOwnedGunConfigById -> do not return null for an un-owned gun",
        va = 0x013a2a18,
        fileOffset = 0x013a2a18,
        anchorHex =
            "4000000A1C019FE500009FE7000090E5" +
                "741090E5000051E30000001A0AEAEFEB" +
                "0400A0E10010A0E39B9325EB0050A0E1",
        replacementHex = NOP_FALLTHROUGH,
    ),
    // ---- Site 9: GUN BATTLE-PREP RECORD RESOLVER. *** MID-FUNCTION BRANCH EDIT *** `beq
    // 0x013A2FC4` — "gunId not in UserData.inventory (#0x9C) -> return null" — right after
    // `Dictionary<int,int>.ContainsKey(userData.inventory, record.id)` inside
    // DSystem.GetCurEquipedGunBattle. Replaced with `nop` so control falls through to the
    // happy path (`ConfigManager.configUpgradeItem` + `ConfigUpgradeWeapon.GetConfigByIdLevel`).
    // 4-byte write, no `ret`.
    //
    // BEWARE when re-targeting: GetCurEquipedGunBattle contains earlier `ContainsKey` calls
    // on a different dictionary (userData.equipedItems #0xB0) at 0x013A2C0C / 0x013A2C7C
    // with sentinel keys -1/0. That guard is NOT an ownership check — it gates a one-shot
    // equip-slot migration block that ends in `Dictionary<int,int>.Add` at 0x013A2D38.
    // Nop'ing it makes the block re-run on a later call and throws
    // `ArgumentException: An item with the same key has already been added. Key: 1`
    // inside GunController.LoadAllGun -> ... -> this method.
    // The ownership gate is the inventory (#0x9C) `ContainsKey` at 0x013A2EBC / branch 0x013A2EC4.
    ItemAnchor(
        label = "DSystem.GetCurEquipedGunBattle -> do not return null for an un-owned gun",
        va = 0x013a2eb4,
        fileOffset = 0x013a2eb4,
        anchorHex =
            "3E00000A40019FE500009FE7084095E5" +
                "000090E5741090E5000051E30000001A" +
                "E2E8EFEB0400A0E10010A0E3739225EB",
        replacementHex = NOP_FALLTHROUGH,
    ),
    // ---- Site 10: RAID-BOSS MODE ITEM LOCK. Function entry: 0xE92D4830
    // `push {r4,r5,r11,lr}`, body `bl 0x02D4E0A0` then inverts the result — the predicate
    // returns !inventory.ContainsKey(id), so the constant is FALSE here, not true.
    // 48-byte window (the entry is shared with other 4-arg helpers). 8-byte write.
    ItemAnchor(
        label = "RaidbossSelectionView.CheckItemLocked -> false (raid-boss items never locked)",
        va = 0x011c632c,
        fileOffset = 0x011c632c,
        anchorHex =
            "30482DE990509FE50140A0E105508FE0" +
                "0000D5E5000050E30700001A7C009FE5" +
                "00009FE77D5BF7EB74009FE500009FE7",
        replacementHex = BOOL_FALSE,
    ),
    // ---- Site 11: GLOVES SHOP EQUIP BUTTON. *** MID-FUNCTION INLINE EDIT ***
    // `bl 0x011A794C` (ProgressRoadHelper.HasGlove) inside GlovesView.RefreshButtons;
    // `ldr r6,[r4,#0x68]` / `mov r0,r6` pins the HandSkinRecord argument. The following
    // `beq 0x01143954` is the not-owned path. 4-byte write, no `ret`.
    ItemAnchor(
        label = "GlovesView.RefreshButtons inline HasGlove -> true (gloves shop equip)",
        va = 0x0114392c,
        fileOffset = 0x0114392c,
        anchorHex =
            "029001EB000050E30200000A347094E5" +
                "0160A0E34D0000EA74529FE505509FE7" +
                "000095E5",
        replacementHex = BOOL_TRUE_W,
    ),
    // ---- Site 12: GLOVES IN-BATTLE EQUIP BUTTON. *** MID-FUNCTION INLINE EDIT *** the
    // same algorithm as site 11 in a different class (NGUI ControlGloveSkin). `bl 0x033288AC`
    // then `beq 0x0169941C` selects the not-owned path. NOT optional: equipping from the
    // battle screen never runs GlovesView.RefreshButtons.
    ItemAnchor(
        label = "ControlGloveSkin.RefreshButtons inline listHandSkin.Contains -> true (battle gloves equip)",
        va = 0x01699270,
        fileOffset = 0x01699270,
        anchorHex =
            "D13D72EB000050E36300000A085098E5" +
                "08049FE500009FE7000090E56D2449EB" +
                "0060A0E1",
        replacementHex = BOOL_TRUE_W,
    ),
    // ---- Site 13: DRONES SHOP EQUIP BUTTON — ESSENTIAL. *** MID-FUNCTION INLINE EDIT ***
    // `bl 0x02D4E0A0` (Dictionary<int,int>.ContainsKey) at the start of
    // DroneShopView.SetupButtonEquip; the result is moved to r4 and passed straight to
    // `SetActive`. 4-byte write.
    ItemAnchor(
        label = "DroneShopView.SetupButtonEquip inline droneInventory.ContainsKey -> true (drone equip button)",
        va = 0x0113f5ec,
        fileOffset = 0x0113f5ec,
        anchorHex =
            "EF3A70EB0040A0E1000099E5928B5EEB" +
                "0070A0E1000050E30000001A6477F9EB" +
                "F86097E5",
        replacementHex = BOOL_TRUE_W,
    ),
    // ---- Site 14: DRONES SHOP CAPTION — COSMETIC, AND THE ONE DROPPABLE SITE IN THIS
    // FILE. *** MID-FUNCTION INLINE EDIT *** `bl 0x02D4E0A0` then `cmp r6,#0` / `beq`
    // selects between two localization slots feeding the *unlock* button caption and its
    // price label — nothing else. Delete this single entry to revert it.
    ItemAnchor(
        label = "DroneShopView.SetupButtonUnlock inline droneInventory.ContainsKey -> true (drone caption, label only)",
        va = 0x0113f7ac,
        fileOffset = 0x0113f7ac,
        anchorHex =
            "7F3A70EB50509AE50060A0E1000055E3" +
                "0000001AF676F9EB000056E30300000A" +
                "000095E5",
        replacementHex = BOOL_TRUE_W,
    ),
    // ---- Site 15: GLOVES MENU EQUIP BUTTON. *** MID-FUNCTION INLINE EDIT ***
    // `bl 0x201AFDC` (List<int>.Contains) at the start of GlovesView.RefreshButtons; the
    // result decides whether Btn_Use (Equip) or Btn_Get (Get) is shown. Site 11 only patched
    // the later HasGlove call (Btn_Get interactable), leaving the button stuck on "Get".
    // Replacing the BL with `mov r0,#1` forces the owned path. 4-byte write.
    ItemAnchor(
        label = "GlovesView.RefreshButtons inline listHandSkin.Contains -> true (gloves menu Equip button instead of Get)",
        va = 0x01143764,
        fileOffset = 0x01143764,
        anchorHex =
            "1C5E3BEB000050E36200000A088099E5" +
                "2C049FE5",
        replacementHex = BOOL_TRUE_W,
    ),
)

/**
 * Applies every [ItemAnchor] to [lib], guarded by a unique-anchor search.
 *
 * Two-phase so a bad build fails with **zero** bytes written:
 *  1. the library is slurped once and every window is searched for, requiring **exactly
 *     one** occurrence;
 *  2. each resolved offset is re-read through a [RandomAccessFile], compared against the
 *     original bytes, and only then overwritten.
 *
 * Every write is the same length as the bytes it replaces — 8-over-8 at the five entry
 * sites, 4-over-4 at the nine mid-function sites, 76 bytes in total — so the patcher's
 * `lastModified`-keyed change diff picks it up.
 */
private fun applyItemAnchors(lib: File, anchors: List<ItemAnchor>, abi: String) {
    println(
        "Dead Target all items owned: patching lib/$abi/libil2cpp.so " +
            "(${lib.length()} bytes)",
    )
    val bytes = lib.readBytes()

    // Phase 1 — resolve every anchor, or abort before touching anything.
    val writes = anchors.map { anchor ->
        val needle = hex(anchor.anchorHex)
        val replacement = hex(anchor.replacementHex)
        val hits = indexOfAll(bytes, needle)
        when {
            hits.isEmpty() -> throw PatchException(
                "Dead Target all items owned: ${anchor.label} — ${needle.size}-byte anchor " +
                    "not found in ${lib.name} (size=${bytes.size}). Expected file offset 0x" +
                    "${anchor.fileOffset.toString(16)} (VA 0x${anchor.va.toString(16)}). " +
                    "Unsupported app version or ABI?",
            )

            hits.size > 1 -> throw PatchException(
                "Dead Target all items owned: ${anchor.label} — ${needle.size}-byte anchor is " +
                    "AMBIGUOUS (${hits.size} occurrences: " +
                    hits.joinToString(", ") { "0x" + it.toString(16) } +
                    "). Refusing to guess — unsupported app version?",
            )
        }
        val at = hits[0].toLong()
        if (at + replacement.size > bytes.size) {
            throw PatchException(
                "Dead Target all items owned: ${anchor.label} — resolved file offset 0x" +
                    "${at.toString(16)} is past end of ${lib.name} (size=${bytes.size}) — " +
                    "app layout changed?",
            )
        }
        val original = needle.copyOf(replacement.size)
        if (!bytes.copyOfRange(at.toInt(), at.toInt() + replacement.size).contentEquals(original)) {
            throw PatchException(
                "Dead Target all items owned: ${anchor.label} — anchor mismatch at VA 0x" +
                    "${anchor.va.toString(16)} (file 0x${at.toString(16)}): expected " +
                    "${toHex(original)} vs found " +
                    "${toHex(bytes.copyOfRange(at.toInt(), at.toInt() + replacement.size))}. " +
                    "libil2cpp.so layout changed — unsupported app version?",
            )
        }
        if (at != anchor.fileOffset) {
            println(
                "Dead Target all items owned: ${anchor.label} — NOTE: unique anchor resolved " +
                    "to 0x${at.toString(16)}, documented file offset is 0x" +
                    "${anchor.fileOffset.toString(16)} (VA 0x${anchor.va.toString(16)}).",
            )
        }
        Triple(anchor, at, replacement)
    }

    // Phase 2 — guarded in-place writes.
    RandomAccessFile(lib, "rw").use { raf ->
        for ((anchor, at, replacement) in writes) {
            val original = hex(anchor.anchorHex).copyOf(replacement.size)
            raf.seek(at)
            val actual = ByteArray(replacement.size)
            raf.readFully(actual)
            if (!actual.contentEquals(original)) {
                throw PatchException(
                    "Dead Target all items owned: ${anchor.label} — original bytes changed " +
                        "between resolve and write at file 0x${at.toString(16)}: expected " +
                        "${toHex(original)} vs found ${toHex(actual)}.",
                )
            }
            raf.seek(at)
            raf.write(replacement)
            println(
                "Dead Target all items owned: VA 0x${anchor.va.toString(16)} " +
                    "(file 0x${at.toString(16)}), ${replacement.size}-byte edit: " +
                    "${toHex(original)} -> ${anchor.replacementHex}  [${anchor.label}]",
            )
        }
    }
}

/** Every offset at which [needle] occurs in [haystack]. */
private fun indexOfAll(haystack: ByteArray, needle: ByteArray): List<Int> {
    if (needle.isEmpty() || needle.size > haystack.size) return emptyList()
    val hits = mutableListOf<Int>()
    var i = 0
    val last = haystack.size - needle.size
    while (i <= last) {
        var j = 0
        while (j < needle.size && haystack[i + j] == needle[j]) j++
        if (j == needle.size) {
            hits.add(i)
            i += needle.size // anchors cannot overlap themselves
        } else {
            i += j + 1
        }
    }
    return hits
}

/** Parses a plain hex string (no separators) into bytes. */
private fun hex(s: String): ByteArray =
    s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

/** "XX XX XX XX" formatter for mismatch messages. */
private fun toHex(bytes: ByteArray): String =
    bytes.joinToString(" ") { (it.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase() }
