package app.vitamahjong.patches.ads

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Match
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags

// ============================================================================
// Vita Mahjong 3.49.0 — MEeVii ad SDK + Learnings bridge.
//
//   analysis/vita-mahjong/base349/smali5 = MEeVii SDK core (se/o mixer, R8)
//   analysis/vita-mahjong/base349/smali8 = Learnings bridge + MEeVii strategy
//                                          layer (readable .source names)
//
// `Lye/a`, `Ldf/a`, `Laf/a`, `Lue/b` and `Lse/o` are R8-obfuscated MEeVii
// descriptors. Their short names are therefore version-pinned to *this* SDK
// build, which is why every fingerprint below is anchored on structure — the
// ordered call sequence or an exact diagnostic string — and not on the name
// alone. The name / descriptor is only the last, cheapest discriminator.
//
// 3.49.0 restructure (3.48.0 → 3.49.0) — the SDK was re-layered:
//
//   .source names are now shipped, so the layer is unambiguous:
//
//   BaseLoadStrategy.java   → Lye/a   (abstract; implements the new Lte/a
//                                       *interface*, owns field
//                                       c:IADListener, h()String, show()Lhf/i;)
//   RewardLoadApi.java      → Ldf/a   extends Lye/a, abstract s() hook
//   RewardLoadImpl.java     → Ldf/b   extends Ldf/a
//   InterLoadApi.java       → Laf/a   extends Lye/a, abstract s() hook
//   InterLoadImpl.java      → Laf/b   extends Laf/a
//   BaseAd.java             → Lue/b   abstract wrapper implementing Lte/a,
//                                       delegates to the strategy in field a
//   StrategyFactory.java    → Lve/a   d()→RewardLoadImpl, e()→InterLoadImpl
//   MeeviiMixer             → Lse/o   o(...)Z / p(String)Z gates
//
//   Previous build (3.48.0) mapping, for reference:
//     Lte/a BaseLoadStrategy → now Lye/a
//     Lye/a RewardLoadApi    → now Ldf/a
//     Lve/a InterLoadApi     → now Laf/a
//     Lne/o MeeviiMixer      → now Lse/o
//     Lpe/b load strategy    → now Lue/b
//     Lbf/i ad session       → now Lhf/i
//     Lne/e config type      → now Lse/e
//
//   The template hook was renamed `r(CosmosAdapter,Lhf/i;)Lhf/i;` →
//   `s(CosmosAdapter,Lhf/i;)Lhf/i;`, and the two format `show()` bodies moved
//   from the concrete classes onto the abstract RewardLoadApi / InterLoadApi
//   (`Ldf/a` / `Laf/a`), which is where they are patched below.
//
//   classes8/com/learnings/unity/unikit/module/AdModuleBridge.smali
//                         showBanner(String,int,int,String,boolean,String)V
//                         (unchanged in 3.49.0)
// ============================================================================

/**
 * `Ldf/a.show()Lhf/i;` — rewarded-video display (`RewardLoadApi.java`).
 *
 * Shipped body (`.registers 5`, `p0 = v4`) calls, in this exact order:
 *
 * ```
 * Lye/a.r()V                       (reset / pre-show bookkeeping)
 * Lye/a.i()Lhf/i;                  (take the loaded session)
 * Lye/a.e(Lhf/i;)V                 (onADWillShow path)
 * Lye/a.m(Lhf/i;)V                 (onADShow path)
 * Ldf/a.s(CosmosAdapter,Lhf/i;)Lhf/i;  (abstract per-format template hook)
 * ```
 *
 * The ordered call chain plus the concrete `s()` resolution is the stable
 * structural marker. `r`, `i`, `e` and `m` are declared on the `Lye/a` base;
 * `s` is the abstract hook each format subclass implements, so it is resolved
 * on `Ldf/a` itself and is what separates rewarded from interstitial.
 *
 * `accessFlags` is kept only as PUBLIC — the helper names on `Lye/a` are
 * reshuffled between SDK builds, so nothing else is pinned.
 *
 * `.catch`: the method owns one `.catchall {:try_start_1a .. :try_end_21}
 * :catchall_22` around `m()` + `s()`. The new implementation is built as a
 * fresh `MutableMethodImplementation`, so that handler is dropped together with
 * the body it belonged to (see `VitaMahjongAdsPatches.kt`).
 */
object RewardedShowFingerprint : Fingerprint(
    definingClass = "Ldf/a;",
    name = "show",
    returnType = "Lhf/i;",
    accessFlags = listOf(AccessFlags.PUBLIC),
    parameters = listOf(),
    filters = listOf(
        methodCall(definingClass = "Lye/a;", name = "r"),
        methodCall(definingClass = "Lye/a;", name = "i"),
        methodCall(definingClass = "Lye/a;", name = "e"),
        methodCall(definingClass = "Lye/a;", name = "m"),
        methodCall(definingClass = "Ldf/a;", name = "s"),
    )
)

/**
 * `Laf/a.show()Lhf/i;` — interstitial display (`InterLoadApi.java`).
 *
 * Byte-for-byte the same shape as [RewardedShowFingerprint] apart from the
 * implementation class that owns the final `s(...)` override:
 *
 * ```
 * Lye/a.r()V → Lye/a.i()Lhf/i; → Lye/a.e(Lhf/i;)V → Lye/a.m(Lhf/i;)V
 *   → Laf/a.s(CosmosAdapter,Lhf/i;)Lhf/i;
 * ```
 *
 * Same single `.catchall` around `m()` + `s()`, same `.registers 5`.
 */
object InterstitialShowFingerprint : Fingerprint(
    definingClass = "Laf/a;",
    name = "show",
    returnType = "Lhf/i;",
    accessFlags = listOf(AccessFlags.PUBLIC),
    parameters = listOf(),
    filters = listOf(
        methodCall(definingClass = "Lye/a;", name = "r"),
        methodCall(definingClass = "Lye/a;", name = "i"),
        methodCall(definingClass = "Lye/a;", name = "e"),
        methodCall(definingClass = "Lye/a;", name = "m"),
        methodCall(definingClass = "Laf/a;", name = "s"),
    )
)

/**
 * `AdModuleBridge.showBanner(String,int,int,String,boolean,String)V`
 * (`classes8`).
 *
 * Called reflectively from Unity C# by exact public name + signature, so the
 * descriptor is stable. Shipped body (`.registers 13`) builds the banner
 * Runnable `Lcom/learnings/unity/unikit/module/n;` and hands it to
 * `UnityUtil.runOnUiThread`. The `runOnUiThread` call is the only non-obfuscated
 * anchor in the body and is used as the structural filter.
 *
 * `.catch`: none — a straight-line `new-instance` / `invoke-direct` /
 * `invoke-static` / `return-void`, which is why `returnEarly()` at index 0 is
 * safe here.
 */
object ShowBannerFingerprint : Fingerprint(
    definingClass = "Lcom/learnings/unity/unikit/module/AdModuleBridge;",
    name = "showBanner",
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    parameters = listOf(
        "Ljava/lang/String;",
        "I",
        "I",
        "Ljava/lang/String;",
        "Z",
        "Ljava/lang/String;",
    ),
    filters = listOf(
        methodCall(
            definingClass = "Lcom/learnings/unity/unikit/util/UnityUtil;",
            name = "runOnUiThread",
        )
    )
)

/**
 * MEeVii `isReady` gate — 3.49.0 keeps it at `Lse/o.o(String,String,String,Lse/e;)Z`
 * (`classes5`, 3.48.0 `Lne/o`, 3.47.0 `Lkd/o`), with the anchors unchanged in
 * spirit:
 *
 * Package-private, so the name alone is not usable as an anchor. It is uniquely
 * identified by its own diagnostic string followed by the load-strategy lookup
 * `Lue/b;->a(Lse/e;)Lhf/i;` (3.48.0 used `Lpe/b;->a(Lne/e;)Lhf/i;`, 3.44.1 used
 * `Lmd/b;->isReady()`):
 *
 * ```
 * const-string p3, "isReady error not find config for placementId  : "
 * ...
 * invoke-virtual {p1, p4}, Lue/b;->a(Lse/e;)Lhf/i;
 * ```
 *
 * Two spaces before the colon — verbatim, byte-for-byte, from
 * `smali5/se/o.smali`.
 */
object AdReadyFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Lse/e;",
    ),
    filters = listOf(
        string("isReady error not find config for placementId  : "),
        methodCall(definingClass = "Lue/b;", name = "a"),
    )
)

/**
 * MEeVii `isValid` gate — `Lse/o.p(String)Z` (`classes5`, 3.48.0 `Lne/o`).
 *
 * Package-private, uniquely identified by:
 *
 * ```
 * const-string v2, "isValid error not find config for placementId  : "
 * ...
 * invoke-virtual {p1}, Lue/b;->isValid()Lhf/i;
 * ```
 *
 * Two spaces before the colon, same as [AdReadyFingerprint].
 */
object AdValidFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf("Ljava/lang/String;"),
    filters = listOf(
        string("isValid error not find config for placementId  : "),
        methodCall(definingClass = "Lue/b;", name = "isValid"),
    )
)

/**
 * Throws [PatchException] unless [this] holds exactly one match.
 *
 * Morphe resolves a fingerprint to zero matches silently, and a patch that ships
 * with an unresolved hook still builds and still installs. For an ad patch that
 * failure mode is actively harmful — the offer keeps playing an advert while the
 * patch claims it was removed — so it is turned into a hard failure instead.
 */
internal fun List<Match>?.requireExactlyOne(target: String, patchName: String) {
    val count = this?.size ?: 0
    if (count != 1) {
        throw PatchException(
            "$patchName: $target matched $count time(s), expected exactly 1. The MEeVii ad" +
                " SDK / Learnings bridge has changed shape — refusing to emit an APK whose ad" +
                " behaviour is only half patched."
        )
    }
}
