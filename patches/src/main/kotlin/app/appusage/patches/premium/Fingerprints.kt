package app.appusage.patches.premium

import app.morphe.patcher.Fingerprint
import com.android.tools.smali.dexlib2.AccessFlags

// ── Entitlement model (App Usage 6.21) ───────────────────────────────────────
// DexGuard re-maps every identifier on each release, so the 6.20 names
// (`Lbgc;`, fields 轛/魒/驔/孌, methods 驔()/孌()) are gone in 6.21. The shape is
// unchanged, only the identifiers moved:
//
//   Lbgc; (6.20)                → Lbzt; (6.21)
//   field 轛 purchased          → 譺   (read as "already bought" by the dialog)
//   field 魒 free/unlicensed    → ؤ   ← master lock
//   field 驔 ad-free trial      → 魒   (written by AdFreeRewardedVideoWnd)
//   field 孌 sync               → 饟   (cleared by the reset paths)
//   method 驔(Context) isPro    → 饟(Context)   (nextInt(800)  < 456)
//   method 孌(Context) paywall  → 魒(Context)   (nextInt(1000) < 543)
//
// (DexGuard does not preserve field declaration order, so the names above are
// derived from usage, not from the `<init>` order — the `Lbzt` constructor
// allocates them in the order 譺, 魒, 饟, ؤ.)
//
// `Lbzt` is the only singleton holding four AtomicBoolean entitlement flags
// (verified: only the anti-tamper branches, the startup write and the reset
// paths call `ؤ.set(...)`), and both accessors are still the same anti-analysis
// coin flip:
//
//   饟: return nextInt(800)  < 456 ? packageName == ffl.蠿 (".pro" build) : !ؤ.get()
//   魒: return nextInt(1000) < 543 ? ؤ.get()                            : packageName == ffl.鰫
//
// so the answer flips at random between launches on the free package. Forcing
// the two methods deterministically is mandatory — pinning `ؤ` alone would leave
// ~57% of the gates answering "not pro".
//
// `ؤ` is only ever set to true in five places, and four of them are inside the
// anti-tamper `if (hash != -1105923880)` branch (LicWnd.コ ×2, ixm.<init>,
// AppOpts2Wnd.onDestroy), which "Spoof original signature" makes unreachable.
// The remaining one is the unconditional write in `Lffl;->onCreate()V` below,
// which this patch removes.

/**
 * `Lbzt;->饟(Landroid/content/Context;)Z` — isPro (6.20 `Lbgc;->驔`).
 *
 * smali: classes/bzt.smali. `.registers 4`.
 * Anchor: `const/16 v1, 0x320` + `Ljava/util/Random;->nextInt(I)I`.
 */
object IsProFingerprint : Fingerprint(
    definingClass = "Lbzt;",
    name = "饟",
    returnType = "Z",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("Landroid/content/Context;"),
)

/**
 * `Lbzt;->魒(Landroid/content/Context;)Z` — free-build / paywall gate
 * (6.20 `Lbgc;->孌`).
 *
 * smali: classes/bzt.smali. `.registers 4`.
 * Anchor: `const/16 v1, 0x3e8` + `Ljava/util/Random;->nextInt(I)I`.
 */
object IsFreeBuildFingerprint : Fingerprint(
    definingClass = "Lbzt;",
    name = "魒",
    returnType = "Z",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("Landroid/content/Context;"),
)

/**
 * `Lvj;->齺(Landroid/app/Activity;)V` — "Upgrade to PRO" dialog
 * (6.20 `Ldfw;->臡`).
 *
 * smali: classes/vj.smali, `.registers 12`. Body starts with
 * `if (p0 == null) return; if (!ؤ.get()) return; if (譺.get()) return;` and
 * then inflates the dialog that logs `show_purchase_dlg`. Called from ~18
 * windows.
 */
object ShowPurchaseDialogFingerprint : Fingerprint(
    definingClass = "Lvj;",
    name = "齺",
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    parameters = listOf("Landroid/app/Activity;"),
)

/**
 * `Lffl;->onCreate()V` — the Application class (6.20 `Lgs;`). `Lffl` is abstract
 * and instantiated as `com.a0soft.gphone.uninstaller.free.MainApp`; it also owns
 * the `Random` used by `Lbzt`.
 *
 * smali: classes2/ffl.smali:627. `.registers 10`, public final, one
 * `return-void` at the end and a single `AtomicBoolean->set(Z)V` call in the
 * whole method:
 *
 *   sget-object v7, Lbzt;->躎:Lbzt;
 *   iget-object v7, v7, Lbzt;->ؤ:Ljava/util/concurrent/atomic/AtomicBoolean;
 *   invoke-virtual {v7, v6}, Ljava/util/concurrent/atomic/AtomicBoolean;->set(Z)V
 *
 * `v6` is `const/4 v6, 0x1` and is reused later in the method, so the value
 * register cannot be overwritten with 0. Removing the invoke is the only edit
 * that leaves every other register intact.
 */
object ApplicationOnCreateFingerprint : Fingerprint(
    definingClass = "Lffl;",
    name = "onCreate",
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = emptyList(),
)
