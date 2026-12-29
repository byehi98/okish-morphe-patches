package app.appusage.patches.signature

import app.morphe.patcher.Fingerprint
import com.android.tools.smali.dexlib2.AccessFlags

// ── Signing-certificate accessors (App Usage 6.21) ───────────────────────────
// The app never compares certificate *names*: it compares two derived integers
// against constants baked into the DEX.
//
//   Arrays.hashCode(certDER)                    == -1105923880   (Signature.hashCode)
//   String.hashCode(SHA1hex(certDER).uppercase) == 559284713
//
// Both are properties of the ORIGINAL certificate, which is still recoverable
// from the APK Signing Block of the shipped bundle (v2/v3 only; the APK ships no
// v1 signature files). Re-signing with a different key therefore fails every
// check, and app-wide that is not cosmetic:
//
//   * the `icr`/`hx` path → schedules an `Lhx` coroutine that sleeps 1933 ms and
//     then calls `Ly31;->ఓ()V`, i.e. Process.killProcess(myPid) +
//     System.exit(10). This is the ~2 s anti-tamper kill that fires as soon as a
//     window is destroyed (MainWnd → DashboardWnd).
//   * LicWnd.ఓ / ixm.<init> / AppOpts2Wnd.onDestroy → flip the `Lbgc` free
//     flag (魒) back on.
//   * widget providers / workers, export, history queries → degraded paths.
//
// 6.21 re-mapped every DexGuard identifier (6.20: `Lrf0;->孌` Signature accessor,
// `Lj11;->灒` byte accessor). The 6.21 chain is:
//
//   Lp41;->戃(Context)Signature        ← new Signature(u41.躎(ctx))
//   Lp41;->驔(Context)[B               ← SHA-1 helper → Lyp2.ؤ([B)String
//     ↑
//     Lu41;->躎(Context)[B             ← cert DER, cached in u41.鱳
//       ↑
//       Lgi0;->魒(Context)Signature    ← the only direct PackageManager accessor
//
// Every one of the hash-constant sites resolves through `Lgi0;->魒` (directly) or
// `Lu41;->躎` (via `Lp41;->戃` / `Lp41;->驔`), so returning the original DER at
// these two points satisfies all of them at the source.
//
// Target A — smali classes/gi0.smali:137
//     .method public static 魒(Landroid/content/Context;)Landroid/content/pm/Signature;
//   Callers: sl2, LicWnd, ize, iht, u41.躎, b11.
//
// Target B — smali classes/u41.smali:3710
//     .method public final 躎(Landroid/content/Context;)[B
//   Callers: p41.戃, p41.驔, goc (lambda Runnable). `u41` is a DexGuard-merged
//   singleton class, but 躎 is the only cert-bytes accessor in it.
//
// Class/parameter names are DexGuard output, so the fingerprints intentionally
// pin the 6.21 mapping (the patch is declared compatible with 6.21 only);
// return type + parameter list keep them unambiguous inside their classes.

/** `Lgi0;->魒(Landroid/content/Context;)Landroid/content/pm/Signature;` */
object GetSignatureFingerprint : Fingerprint(
    definingClass = "Lgi0;",
    name = "魒",
    returnType = "Landroid/content/pm/Signature;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    parameters = listOf("Landroid/content/Context;"),
)

/** `Lu41;->躎(Landroid/content/Context;)[B` — cert DER, cached in `u41.鱳`. */
object GetSignatureBytesFingerprint : Fingerprint(
    definingClass = "Lu41;",
    name = "躎",
    returnType = "[B",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("Landroid/content/Context;"),
)
