package app.ninjaarashi.patches.iap

import app.morphe.patcher.patch.rawResourcePatch
import app.ninjaarashi.patches.shared.AbiEdits
import app.ninjaarashi.patches.shared.Constants.COMPATIBILITY_NINJA_ARASHI
import app.ninjaarashi.patches.shared.NativeAnchor
import app.ninjaarashi.patches.shared.applyNativeEdits

/**
 * Ninja Arashi 1.9.5 · **Free In-App Purchases** — the four shop buttons grant their
 * item directly, with no Play Billing sheet.
 *
 * Unity 6.2 / IL2CPP: `InappCanvas.BuyGolds/BuyDiamonds/BuyRemoveAds/BuyHalo` are
 * UnityEvent button targets (**0 direct `bl` callers**) and each one simply tail-calls
 * `IAPManager.BuyProductID(...)`. Each entry is redirected to the game's own local grant
 * method with a 4–8 byte branch placed over the method prologue:
 *
 * | Button | ABI | file offset | replacement | meaning |
 * |---|---|---|---|---|
 * | `BuyGolds` | arm64 | `0x156C868` | `movz w1,#0x4E20 ; b AddGolds` | grant 20,000 coins |
 * | `BuyGolds` | armv7 | `0xAFCDD4` | `movw r1,#0x4E20 ; b AddGolds` | grant 20,000 coins |
 * | `BuyDiamonds` | arm64 | `0x156C8B8` | `movz w1,#0x7D0 ; b AddDM` | grant 2,000 diamonds |
 * | `BuyDiamonds` | armv7 | `0xAFCE38` | `movw r1,#0x7D0 ; b AddDM` | grant 2,000 diamonds |
 * | `BuyRemoveAds` | arm64 | `0x156C908` | `b AddRemoveAds` | unlock ad-free |
 * | `BuyRemoveAds` | armv7 | `0xAFCE98` | `b AddRemoveAds` | unlock ad-free |
 * | `BuyHalo` | arm64 | `0x156C98C` | `b AddHalo` | unlock the Halo pack |
 * | `BuyHalo` | armv7 | `0xAFCF28` | `b AddHalo` | unlock the Halo pack |
 *
 * Branch targets (verified by decoding each encoded `b`, and by patching a copy and
 * reading the result back):
 *
 * ```
 *             arm64                  armv7
 * AddGolds    0x156FC1C              0xAFBF24
 * AddDM       0x156FC68              0xAFBF78
 * AddRemoveAds 0x156FD08             0xAFC02C
 * AddHalo     0x156FDD4              0xAFC114
 * ```
 *
 * `AddGolds`/`AddDM` set the static pending-grant fields `InappCanvas.c` / `.d`, which
 * `InappCanvas.Update` applies on the next frame (`Coin += c`, `DM += d`, `Save()`), so
 * the balances are persisted normally and no receipt is ever checked. `AddRemoveAds` /
 * `AddHalo` write the prefs (`RemoveAds`, `Halo`, `iap_noads`, `iap_halo`) and set the
 * static `a` flag that forces `InappCanvas.Refresh()`, so the shop redraws as "owned".
 *
 * ============================================================================
 * INTERACTION WITH THE OTHER PATCHES
 * ============================================================================
 * `BuyRemoveAds` / `BuyHalo` duplicate what "Remove Ads" (pref pre-seed) already
 * achieves, but keep the shop UI consistent — tapping "purchase" succeeds and the tile
 * flips to owned. All three patches are independently selectable and order-independent.
 *
 * ============================================================================
 * OFFSETS
 * ============================================================================
 * `arm64-v8a`: `fileOffset = rva - 0x4000`. `armeabi-v7a`: `fileOffset = rva`; the lib
 * is **A32, not Thumb**. Every 48-byte verify window occurs exactly once in its library;
 * the helper re-counts at patch time and refuses to write anything unless all four
 * anchors of an ABI validate.
 */
private const val PATCH_NAME = "Ninja Arashi free in-app purchases"

// ── arm64-v8a ───────────────────────────────────────────────────────────────
private val ARM64_ANCHORS = listOf(
    NativeAnchor(
        label = "InappCanvas.BuyGolds -> AddGolds(20000)",
        rva = 0x1570868,
        fileOffset = 0x156C868,
        verifyHex = "FE0F1EF8F44F01A9B3E500F014D600D068BA7C39947240F9C800003700D600D0" +
            "007040F949E6FA972800805268BA3C39",
        // movz w1, #0x4E20 (20000) ; b 0x156FC1C (AddGolds)
        replacementHex = "01C48952ECFCFF17",
    ),
    NativeAnchor(
        label = "InappCanvas.BuyDiamonds -> AddDM(2000)",
        rva = 0x15708B8,
        fileOffset = 0x156C8B8,
        verifyHex = "FE0F1EF8F44F01A9B3E500F014D600D068BE7C39947240F9C800003700D600D0" +
            "007040F935E6FA972800805268BE3C39",
        // movz w1, #0x7D0 (2000) ; b 0x156FC68 (AddDM)
        replacementHex = "01FA8052EBFCFF17",
    ),
    NativeAnchor(
        label = "InappCanvas.BuyRemoveAds -> AddRemoveAds()",
        rva = 0x1570908,
        fileOffset = 0x156C908,
        verifyHex = "FE0F1EF8F44F01A9B3E500F014D600B068C27C39942646F92801003700D600D0" +
            "007040F921E6FA9700D600B0002446F9",
        // b 0x156FD08 (AddRemoveAds)
        replacementHex = "00FDFF17",
    ),
    NativeAnchor(
        label = "InappCanvas.BuyHalo -> AddHalo()",
        rva = 0x157098C,
        fileOffset = 0x156C98C,
        verifyHex = "FE0F1EF8F44F01A9B3E500F014D600D068C67C3994C240F92801003700D600D0" +
            "007040F900E6FA9700D600D000C040F9",
        // b 0x156FDD4 (AddHalo)
        replacementHex = "12FDFF17",
    ),
)

// ── armeabi-v7a ─────────────────────────────────────────────────────────────
private val ARM32_ANCHORS = listOf(
    NativeAnchor(
        label = "InappCanvas.BuyGolds -> AddGolds(20000)",
        rva = 0xAFCDD4,
        fileOffset = 0xAFCDD4,
        verifyHex = "10402DE94C409FE504408FE00000D4E5000050E30400001A3C009FE500009FE7" +
            "7F0FFBEB0100A0E30000C4E52C009FE5",
        // movw r1, #0x4E20 (20000) ; b 0xAFBF24 (AddGolds)
        replacementHex = "201E04E351FCFFEA",
    ),
    NativeAnchor(
        label = "InappCanvas.BuyDiamonds -> AddDM(2000)",
        rva = 0xAFCE38,
        fileOffset = 0xAFCE38,
        // The `bl` displacement here is unique to BuyDiamonds (`660FFBEB`); a copy of the
        // BuyGolds window would not match. 48 B is exactly one occurrence in the lib.
        verifyHex = "10402DE948409FE504408FE00000D4E5000050E30400001A38009FE500009FE7" +
            "660FFBEB0100A0E30000C4E528009FE5",
        // movw r1, #0x7D0 (2000) ; b 0xAFBF78 (AddDM)
        replacementHex = "D01700E34DFCFFEA",
    ),
    NativeAnchor(
        label = "InappCanvas.BuyRemoveAds -> AddRemoveAds()",
        rva = 0xAFCE98,
        fileOffset = 0xAFCE98,
        // Differs from BuyHalo only in the two `bl` displacements, which this 48 B window
        // covers — hence the window is unique even though the prologues are identical.
        verifyHex = "10402DE970409FE504408FE00000D4E5000050E30700001A60009FE500009FE7" +
            "4E0FFBEB58009FE500009FE74B0FFBEB",
        // b 0xAFC02C (AddRemoveAds)
        replacementHex = "63FCFFEA",
    ),
    NativeAnchor(
        label = "InappCanvas.BuyHalo -> AddHalo()",
        rva = 0xAFCF28,
        fileOffset = 0xAFCF28,
        verifyHex = "10402DE970409FE504408FE00000D4E5000050E30700001A60009FE500009FE7" +
            "2A0FFBEB58009FE500009FE7270FFBEB",
        // b 0xAFC114 (AddHalo)
        replacementHex = "79FCFFEA",
    ),
)

@Suppress("unused")
val ninjaArashiFreeInAppPurchasesPatch = rawResourcePatch(
    name = "Free In-App Purchases",
    description = "The four shop buttons grant their item directly instead of opening Google " +
        "Play billing: 20,000 coins, 2,000 diamonds, Remove Ads and the Halo pack. No payment " +
        "sheet appears and the purchases are saved normally.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_NINJA_ARASHI)

    execute {
        applyNativeEdits(
            patchName = PATCH_NAME,
            targets = listOf(
                AbiEdits("arm64-v8a", ARM64_ANCHORS),
                AbiEdits("armeabi-v7a", ARM32_ANCHORS),
            ),
        )
        println(
            "$PATCH_NAME: InappCanvas.BuyGolds/BuyDiamonds/BuyRemoveAds/BuyHalo now branch" +
                " straight to the local grant methods on every shipped ABI (static in-place" +
                " edit, no launch code).",
        )
    }
}
