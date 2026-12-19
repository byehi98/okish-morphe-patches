package app.deadtrigger.patches.billing

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags

/*
 * Dead Trigger 2.3.5 (com.madfingergames.deadtrigger) — IAP fingerprints.
 *
 * All targets live in `com.madfingergames.billing.*`, the thin Java BillingClient bridge the
 * Unity IL2CPP layer calls over JNI (C# hardcodes the class/method strings, so these names are
 * JNI-bound and cannot be obfuscated). Every fingerprint below was re-verified instruction by
 * instruction against `analysis/dead-trigger/work/smali6/` (classes6.dex) before writing —
 * filter ORDER is the exact order the matching `invoke-*` instructions appear in the smali file.
 *
 * ════════════════════════════════════════════════════════════════════════════
 * 2.3.4 → 2.3.5 BRIDGE REWRITE (why this file changed)
 * ════════════════════════════════════════════════════════════════════════════
 * 2.3.4 shipped an old Play Billing client (`SkuDetails` / `querySkuDetailsAsync`). 2.3.5 ships
 * `com.android.billingclient:billing@@9.1.0`, so the bridge was rewritten:
 *
 *   - `querySkuDetails(String[],String,UnityCallback)` → `queryProductDetails(String[],String,UnityCallback)`
 *     (source line 117) — same 3 params / STATIC / .registers 4, but the Runnable moved from
 *     `BillingManager$3` to... still `BillingManager$3`, and its listener is `BillingManager$3$1`.
 *   - `ProductDetailsResponseListener.onProductDetailsResponse` second parameter is now
 *     `Lcom/android/billingclient/api/QueryProductDetailsResult;` (was `Ljava/util/List;`).
 *   - `BillingManager.toProductInfoList(List)` converts the billing objects into the app's own
 *     `com.madfingergames.billing.ProductInfo` / `PurchaseInfo` DTOs before crossing into C#.
 *   - The static that requestPurchase writes is now `mTargetProductId` (was `mTargetSku`).
 *
 * Everything else — `requestPurchase`, `consumePurchase`, `queryPurchases`, `connect`,
 * `isGoogleStoreInstalled`, `startCommand`, the `$2$1/$5$1/$6$1` listeners, and the single
 * `launchBillingFlow` call site in `BillingManager$4$1` — is structurally identical to 2.3.4.
 *
 * Filter verification table (2.3.5, classes6.dex smali line numbers):
 *
 * | Target | Method | .registers | Filters (in smali order)                     |
 * |--------|--------|-----------|-----------------------------------------------|
 * | T1     | requestPurchase                  | 4 | $4.<init>:139 → startCommand:141     |
 * | T1b    | $4$1.onProductDetailsResponse    | 4 | setProductDetails:165 → launchBillingFlow:176 |
 * | T2     | consumePurchase                  | 3 | $5.<init>:189 → startCommand:191     |
 * | T3     | queryPurchases                   | 3 | $6.<init>:209 → startCommand:211     |
 * | T4     | connect                          | 3 | $2.<init>:69  → runOnUiThread:71     |
 * | T5     | queryProductDetails              | 4 | $3.<init>:117 → startCommand:119     |
 * | T6     | isGoogleStoreInstalled           | 2 | const-string "com.android.vending":?  |
 */

/**
 * T1 (PRIMARY) — `BillingManager.requestPurchase(String productId, String productType, UnityCallback)V`.
 *
 * Single entry point for every store buy tap from C#. Body is replaced by the patch with a
 * fabricated `Purchase` → `PurchaseInfo` + direct `UnityCallback.onResult(0, purchaseInfo)`,
 * so Play payment is never launched.
 *
 * Confirmed smali: classes6/com/madfingergames/billing/BillingManager.smali (.registers 4 —
 * static, so 1 local `v0` + p0=productId, p1=productType, p2=callback). Filter order verified:
 * `invoke-direct {v0, p0, p1, p2}, BillingManager$4;-><init>` precedes
 * `invoke-static {p2, v0}, BillingManager;->startCommand`.
 */
object RequestPurchaseFingerprint : Fingerprint(
    definingClass = "Lcom/madfingergames/billing/BillingManager;",
    name = "requestPurchase",
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    parameters = listOf("Ljava/lang/String;", "Ljava/lang/String;", "Lcom/madfingergames/billing/UnityCallback;"),
    filters = listOf(
        methodCall(definingClass = "Lcom/madfingergames/billing/BillingManager\$4;", name = "<init>"),
        methodCall(definingClass = "Lcom/madfingergames/billing/BillingManager;", name = "startCommand"),
    ),
)

/**
 * T1b (async fallback choke) — `BillingManager$4$1.onProductDetailsResponse(BillingResult, QueryProductDetailsResult)V`.
 *
 * Anonymous `ProductDetailsResponseListener` created only inside `BillingManager$4.run()`, i.e.
 * only on the real purchase path. It is the ONLY place in the whole app that calls
 * `BillingClient.launchBillingFlow` (rg over the smali confirms a single call site) — so
 * replacing its body guarantees the Play payment UI can never open, even if some path we have
 * not seen constructs the listener.
 *
 * With T1 active this listener is never instantiated (T1 never creates `BillingManager$4`), so
 * this is dead-but-defensive code; it is also the ready-made *async* delivery path (it runs on
 * the UI thread) should the synchronous T1 callback ever prove to misbehave from within the JNI
 * frame — in that case T1's body patch would be reverted to keep the original `$4` handoff and
 * this target becomes the active deliverer.
 *
 * NOTE vs 2.3.4: parameter 2 is `QueryProductDetailsResult` in 2.3.5 (billing 9.1.0), not `List`.
 *
 * Confirmed smali: classes6/com/madfingergames/billing/BillingManager$4$1.smali (.registers 4 —
 * instance, p0=this, p1=BillingResult, p2=QueryProductDetailsResult, locals v0). Filter order
 * verified: `BillingFlowParams$ProductDetailsParams$Builder.setProductDetails` precedes
 * `BillingClient.launchBillingFlow`.
 */
object ProductDetailsResponseFingerprint : Fingerprint(
    definingClass = "Lcom/madfingergames/billing/BillingManager\$4\$1;",
    name = "onProductDetailsResponse",
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC),
    parameters = listOf(
        "Lcom/android/billingclient/api/BillingResult;",
        "Lcom/android/billingclient/api/QueryProductDetailsResult;",
    ),
    filters = listOf(
        methodCall(
            definingClass = "Lcom/android/billingclient/api/BillingFlowParams\$ProductDetailsParams\$Builder;",
            name = "setProductDetails",
        ),
        methodCall(definingClass = "Lcom/android/billingclient/api/BillingClient;", name = "launchBillingFlow"),
    ),
)

/**
 * T2 — `BillingManager.consumePurchase(String purchaseToken, UnityCallback)V`.
 *
 * C# consumes consumables right after a grant; `BillingClient.consumeAsync` rejects the fake
 * token (Play error 5) and the grant is dropped. Body is replaced with a direct
 * `onResult(0, null)`, which is byte-for-byte what the real
 * `BillingManager$5$1.onConsumeResponse` forwards (response code, null data).
 *
 * Confirmed smali: BillingManager.smali (.registers 3 — static, 1 local `v0`,
 * p0=token, p1=callback). Filter order verified: `BillingManager$5;-><init>` precedes
 * `startCommand`.
 */
object ConsumePurchaseFingerprint : Fingerprint(
    definingClass = "Lcom/madfingergames/billing/BillingManager;",
    name = "consumePurchase",
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    parameters = listOf("Ljava/lang/String;", "Lcom/madfingergames/billing/UnityCallback;"),
    filters = listOf(
        methodCall(definingClass = "Lcom/madfingergames/billing/BillingManager\$5;", name = "<init>"),
        methodCall(definingClass = "Lcom/madfingergames/billing/BillingManager;", name = "startCommand"),
    ),
)

/**
 * T3 — `BillingManager.queryPurchases(String productType, UnityCallback)V`.
 *
 * C# restores owned items at startup and checks subscription (`Weekly`) ownership. A sideloaded
 * build gets `[]` back from Play, so the subscription state is lost. Body is replaced with a
 * fabricated `ArrayList<PurchaseInfo>` holding a `Weekly` purchase.
 *
 * NOTE vs 2.3.4: the callback payload must now be `PurchaseInfo` (the app wraps every
 * `com.android.billingclient.api.Purchase` in `PurchaseInfo` in `BillingManager$6$1`), because
 * the C# side calls `getOrderId`/`getProductId`/`getPurchaseToken`/`getSignature`/
 * `getOriginalJson`/`getPurchaseTime` on the object it receives.
 *
 * Confirmed smali: BillingManager.smali (.registers 3 — static, 1 local `v0`,
 * p0=productType, p1=callback). Filter order verified: `BillingManager$6;-><init>` precedes
 * `startCommand`.
 */
object QueryPurchasesFingerprint : Fingerprint(
    definingClass = "Lcom/madfingergames/billing/BillingManager;",
    name = "queryPurchases",
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    parameters = listOf("Ljava/lang/String;", "Lcom/madfingergames/billing/UnityCallback;"),
    filters = listOf(
        methodCall(definingClass = "Lcom/madfingergames/billing/BillingManager\$6;", name = "<init>"),
        methodCall(definingClass = "Lcom/madfingergames/billing/BillingManager;", name = "startCommand"),
    ),
)

/**
 * T4 — `BillingManager.connect(UnityCallback)V`.
 *
 * `startConnection` on a device without a working Play Store reports an error and C# then
 * disables the whole store (`IAPServiceAvailable` gate). Body is replaced with
 * `onResult(0, null)` — exactly what the real `BillingManager$2$1.onBillingSetupFinished`
 * forwards on success.
 *
 * Confirmed smali: BillingManager.smali (.registers 3 — static, locals v0/v1, p0=callback).
 * Filter order verified: `new-instance $2` → `invoke-direct $2.<init>` →
 * `invoke-virtual Activity.runOnUiThread`.
 */
object ConnectFingerprint : Fingerprint(
    definingClass = "Lcom/madfingergames/billing/BillingManager;",
    name = "connect",
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    parameters = listOf("Lcom/madfingergames/billing/UnityCallback;"),
    filters = listOf(
        methodCall(definingClass = "Lcom/madfingergames/billing/BillingManager\$2;", name = "<init>"),
        methodCall(definingClass = "Landroid/app/Activity;", name = "runOnUiThread"),
    ),
)

/**
 * T5 — `BillingManager.queryProductDetails(String[] productIds, String productType, UnityCallback)V`.
 *
 * (2.3.4 name: `querySkuDetails` — renamed by the billing 9.1.0 migration, same shape.)
 *
 * Not optional in practice: this is the only `startCommand` caller the patch does not otherwise
 * neutralise, and `startCommand`'s "not ready" path wraps the request in `BillingManager$7` and
 * hands it to `connect(...)`. Patched `connect` answers 0 (OK), which makes `$7.onResult` take
 * the success branch and run the original `Runnable` → `BillingManager$3.run()` →
 * `queryProductDetailsAsync` on the still-NULL `mBillingClient` (it is only assigned in
 * `BillingManager$2.run()`, which our patched `connect` never reaches) → NPE. Patching this
 * entry point keeps `startCommand` permanently unreachable (its four callers are
 * T1/T2/T3/T5, all patched) and doubles as the fake price catalog so the store UI stays usable
 * without Play.
 *
 * Confirmed smali: BillingManager.smali (.registers 4 — static, 1 local `v0`,
 * p0=productIds, p1=productType, p2=callback). Filter order verified: `BillingManager$3;-><init>`
 * precedes `startCommand`.
 */
object QueryProductDetailsFingerprint : Fingerprint(
    definingClass = "Lcom/madfingergames/billing/BillingManager;",
    name = "queryProductDetails",
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    parameters = listOf("[Ljava/lang/String;", "Ljava/lang/String;", "Lcom/madfingergames/billing/UnityCallback;"),
    filters = listOf(
        methodCall(definingClass = "Lcom/madfingergames/billing/BillingManager\$3;", name = "<init>"),
        methodCall(definingClass = "Lcom/madfingergames/billing/BillingManager;", name = "startCommand"),
    ),
)

/**
 * T6 — `BillingManager.isGoogleStoreInstalled()Z`.
 *
 * Reports whether the `com.android.vending` package is resolvable. C# uses it as an availability
 * gate for the whole shop; on non-Play devices it returns false and the store never opens. The
 * patch forces `true` so the (fully faked) purchase pipeline is always reachable. Harmless on
 * Play-equipped devices, where it already returns true.
 *
 * Confirmed smali: BillingManager.smali (`.method public static isGoogleStoreInstalled()Z`,
 * .registers 2 — no parameters). Access flags verified as PUBLIC|STATIC; the stable filter is the
 * package-name literal.
 */
object IsGoogleStoreInstalledFingerprint : Fingerprint(
    definingClass = "Lcom/madfingergames/billing/BillingManager;",
    name = "isGoogleStoreInstalled",
    returnType = "Z",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    parameters = listOf(),
    filters = listOf(
        string("com.android.vending"),
    ),
)
