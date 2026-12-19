package app.deadtrigger.patches.billing

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.util.cloneMutable
import app.morphe.util.returnEarly
import app.deadtrigger.patches.il2cpp.NativeIapVerifierBypass
import app.deadtrigger.patches.shared.Constants.COMPATIBILITY_DEAD_TRIGGER

/**
 * Dead Trigger 2.3.5 — Free Store / Free IAP (scope: IAP only; ads are a separate patch).
 *
 * ============================================================================
 * WHY THIS LIVES ENTIRELY IN JAVA
 * ============================================================================
 * Dead Trigger is Unity IL2CPP. The purchase *decision* is native C#
 * (`IAPRequestPurchase` → `Billing.Buy_Internal` → `IAPProcessBoughtItem`), but it talks to the
 * Play Billing library through a thin, JNI-bound Java bridge:
 *
 *   C#  AndroidJavaClass("com.madfingergames.billing.BillingManager")
 *       requestPurchase(productId, productType, UnityCallback proxy)
 *         -> startCommand -> connect -> queryProductDetailsAsync
 *         -> BillingClient.launchBillingFlow   <-- the ONLY real payment UI in the app
 *         -> UnityCallback.onResult(code, PurchaseInfo)
 *
 * `com.madfingergames.billing.*` names are hardcoded C# strings, so they are JNI-bound and
 * cannot be obfuscated — the fingerprints for them are stable across updates.
 *
 * Java performs **no receipt validation** (no HTTP in `com.madfingergames.*`, no
 * `Security.verify`/SHA1withRSA outside Google LVL/SDK internals), so a fabricated
 * `PurchaseInfo` handed to `UnityCallback.onResult` is delivered to C# exactly like a real one.
 *
 * ============================================================================
 * 2.3.4 → 2.3.5: WHAT CHANGED IN THE BRIDGE (and in this file)
 * ============================================================================
 * 2.3.5 migrated the app to `com.android.billingclient:billing@@9.1.0`, which renamed/split parts
 * of the bridge (see the table at the top of Fingerprints.kt). Concretely:
 *
 *  - `querySkuDetails(...)` is now `queryProductDetails(...)` (T5), and the billing client no
 *    longer accepts a `SkuDetails` object — 2.3.5 needs `ProductDetails`.
 *  - `onProductDetailsResponse` takes `QueryProductDetailsResult` instead of `List` (T1b).
 *  - Everything the C# side receives is wrapped in the app's own DTOs:
 *    `PurchaseInfo(Purchase)` / `ProductInfo(ProductDetails)` (+`BillingManager.toProductInfoList`).
 *    So every fabricated object below is now wrapped before it is delivered — the C# side calls
 *    `getOrderId/getProductId/getPurchaseToken/getSignature/getOriginalJson/getPurchaseTime`
 *    (purchase) and `getProductId/getType/getTitle/getDescription/getPrice/...` (catalog) on it.
 *  - The static that `requestPurchase` writes is `mTargetProductId` (2.3.4: `mTargetSku`).
 *
 * ============================================================================
 * TARGETS PATCHED (all together — they are mutually required)
 * ============================================================================
 *  T1  requestPurchase(String,String,UnityCallback)V          (.registers 4, STATIC)
 *      PRIMARY. Body replaced: build a fabricated `Purchase` around the REAL tapped product id
 *      (p0), wrap it in `PurchaseInfo` and deliver `p2.onResult(0, purchaseInfo)` directly, then
 *      return-void. Play is never launched, nothing is charged.
 *      `Purchase.<init>(String,String)` is public and only stores the JSON + parses a
 *      `JSONObject` (billing 9.1.0 Purchase.smali:24 — no signature check), but the JSON MUST
 *      carry a `"productIds"` array, which `Purchase.zza()` reads via `getProducts()`.
 *      Register budget: 5 locals + 3 params → cloneMutable(additionalRegisters = 4).
 *
 *  T1b BillingManager$4$1.onProductDetailsResponse(BillingResult,QueryProductDetailsResult)V
 *      (.registers 4, instance) ASYNC FALLBACK / CHOKE. This listener holds the app's only
 *      `launchBillingFlow` call site (verified with rg over the smali), so replacing its body
 *      means real payment UI can never open even along an unanticipated path. With T1 active it
 *      is never instantiated, so it is defensive code rather than a second delivery — it is kept
 *      because it is also the ready-made *async* deliverer (it runs on the UI thread) if the
 *      synchronous T1 callback ever turns out to misbehave from inside the JNI frame.
 *      Register budget: 6 locals → cloneMutable(additionalRegisters = 5).
 *
 *  T2  consumePurchase(String,UnityCallback)V                    (.registers 3, STATIC)
 *      REQUIRED COMPANION. C# consumes consumables after a grant; `consumeAsync` rejects the
 *      fabricated token with Play error 5 and the grant is dropped (proven on device for
 *      Into the Dead 2). Body replaced with `p1.onResult(0, null)` — identical to what the real
 *      `BillingManager$5$1.onConsumeResponse` forwards. Fits the existing register file.
 *
 *  T3  queryPurchases(String,UnityCallback)V                     (.registers 3, STATIC)
 *      Restore/ownership query. A sideloaded build gets `[]` from Play, so the `Weekly`
 *      subscription reads as unowned. Body replaced: build a fabricated `Weekly` `Purchase`,
 *      wrap it in `PurchaseInfo`, put it in a `java.util.ArrayList` and `p1.onResult(0, list)`.
 *      The productType param (p0) is deliberately IGNORED — returning the owned subscription for
 *      *both* the "subs" and "inapp" queries guarantees C# sees the ownership whichever way it
 *      asks. Token is fixed (`morphe-weekly`) on purpose: it is stable across launches.
 *      Register budget: 6 locals → cloneMutable(additionalRegisters = 5).
 *
 *  T4  connect(UnityCallback)V                                 (.registers 3, STATIC)
 *      Availability gate. Without a working Play Store the real `startConnection` reports an
 *      error and C# disables the store (`IAPServiceAvailable`). Body replaced with
 *      `p0.onResult(0, null)` — identical to `BillingManager$2$1.onBillingSetupFinished` on
 *      success. Fits existing registers, no expansion.
 *
 *  T5  queryProductDetails(String[],String,UnityCallback)V       (.registers 4, STATIC)
 *      Included beyond the "optional" label for a concrete safety reason: it is the only
 *      `startCommand` caller left unpatched otherwise, and `startCommand`'s not-ready path wraps
 *      the request in `BillingManager$7` and calls `connect($7)`. Patched `connect` answers 0
 *      (OK), `$7.onResult` therefore takes its SUCCESS branch and runs the original Runnable →
 *      `BillingManager$3.run()`, which dereferences the still-NULL `mBillingClient` in
 *      `queryProductDetailsAsync` (it is only assigned in `BillingManager$2.run()`, which patched
 *      `connect` never reaches) → NPE crash. Patching this entry point keeps `startCommand`
 *      permanently unreachable (its only callers are T1/T2/T3/T5, all patched) and doubles as
 *      the fake price catalog so the store UI stays usable without Play.
 *
 *      HOW THE FAKE CATALOG IS BUILT (changed in 2.3.5): the C# side now consumes
 *      `ArrayList<ProductInfo>`, and `ProductInfo` can only be built from a
 *      `com.android.billingclient.api.ProductDetails`. In billing 9.1.0 that class is final with
 *      a **package-private** `ProductDetails(String json)` constructor
 *      (billing@@9.1.0 ProductDetails.smali:44 — throws unless `productId` AND `type` are
 *      non-empty, every other field is `opt*`-based), so we cannot `new` it from
 *      `com.madfingergames.billing`. The injected loop therefore instantiates it through
 *      `Class.getDeclaredConstructor(String.class)` + `setAccessible(true)` + `newInstance`, then
 *      wraps it in `ProductInfo` (that constructor IS package-private but same-package, so the
 *      direct `invoke-direct` is legal). The JSON mirrors the real one:
 *      `{"productId","type","title","name","description","oneTimePurchaseOfferDetails":
 *      {"formattedPrice","priceAmountMicros","priceCurrencyCode"}}`. `offerIdToken` is omitted on
 *      purpose: `ProductInfo.getOfferToken()` then yields null, and the only consumer
 *      (`BillingManager$4$1`) skips `setOfferToken` when it is empty.
 *      Register budget: 13 locals → cloneMutable(additionalRegisters = 12).
 *
 *  T6  isGoogleStoreInstalled()Z                               (.registers 2, STATIC)
 *      Forced to `true` so the shop is reachable on devices without Play Store. No-op on
 *      Play-equipped devices (already true).
 *
 * Not patched: `BillingManager$1.onPurchasesUpdated` (real-flow listener — unreachable because
 * the client object is never even built), `onPurchaseError` (only reachable from T1b's original
 * body), `openGoogleStore` (explicit user action, no payment), `acknowledgePurchase` (there is NO
 * acknowledge API in this bridge at all — rg finds none), `buildProductQuery`/`toProductInfoList`
 * (only called from the patched bodies) and `startCommand` itself (dead once T1/T2/T3/T5 are
 * patched).
 *
 * ============================================================================
 * NATIVE-STAGE CAVEAT — IAPVerifier (RESOLVED: inline dependency below)
 * ============================================================================
 * The C# side contains an `IAPVerifier` plus an embedded RSA public key; Java validates nothing,
 * so this patch delivers the fabricated receipt successfully — but the native stage then drops
 * it. CONFIRMED on device (2.3.4): `IAP.IAPVerifier.<VerifyTransaction_Platform>d__5` does a
 * purely LOCAL RSA-SHA1 check (no server, no network anywhere in the chain),
 * `Convert.FromBase64String("morphe-signature")` throws `FormatException`, the catch handler
 * callbacks `CantVerify(0)`, and `Billing.Buy_Internal d__33` maps that to
 * `EBuyState.Failure(2)` → `m_LastBuyResult != Success` → the d__79 grant gate never calls
 * `IAPProcessBoughtItem` → grant dropped (logcat: `Verify transaction done: CantVerify` →
 * `Buy end Failure`). 2.3.5 keeps the identical code shape (re-verified with Il2CppDumper +
 * capstone on both ABIs — same state machines, only shifted).
 *
 * The native companion that forces the verdict lives in
 * `../il2cpp/NativeIapVerifierBypass.kt` (static libil2cpp.so edit, both ABIs) and is attached to
 * THIS patch as an inline `dependsOn(rawResourcePatch{…})` dependency — the CrossyRoad "ONE
 * listing entry" shape. BytecodePatchContext has no file API (`get(path)` exists only on
 * ResourcePatchContext), so the two halves must be two Patch objects; they are wired together as
 * parent + dependency instead of two separately selectable patches. Enabling "Dead Trigger Free
 * Store" runs BOTH halves; disabling it runs neither.
 */
@Suppress("unused")
val deadTriggerFreeStorePatch = bytecodePatch(
    name = "Dead Trigger Free Store",
    description = "Free store: tap any gold or cash pack in the shop and it's yours instantly. For 2.3.5, source the APKCube APKS (includes UnityDataAssetPack and both arm64-v8a + armeabi-v7a splits) — the APKMirror 1arch_2dpi bundle lacks the asset pack and shows a black screen.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_DEAD_TRIGGER)

    // ══ Native IAP verifier half — inline rawResourcePatch dependency ═══════
    // Built in ../il2cpp/NativeIapVerifierBypass.kt. Its builder is a member of
    // an `internal object` (an INSTANCE method), which PatchLoader's discovery
    // (public STATIC fields/methods returning Patch) never sees — so the native
    // half is not a separate listing entry: this patch remains the ONLY
    // selectable Dead Trigger entry, and toggling it toggles both halves.
    dependsOn(NativeIapVerifierBypass.patch())

    execute {
        // =====================================================================
        // T1 — requestPurchase: fake the purchase, skip Play payment (PRIMARY)
        // =====================================================================
        // .registers 4 (static): 1 local `v0` + p0=productId, p1=productType, p2=callback.
        // The injected block needs five locals (StringBuilder / temp / Purchase /
        // PurchaseInfo / response code), so the method is cloned with +4 registers and
        // the original swapped out (locals become v0-v4, params p0-p2 move to the top).
        val requestPurchaseMethod = RequestPurchaseFingerprint.method
        val requestPurchaseExpanded = requestPurchaseMethod.cloneMutable(additionalRegisters = 4)
        mutableClassDefBy(requestPurchaseMethod.definingClass).methods.apply {
            remove(requestPurchaseMethod)
            add(requestPurchaseExpanded)
        }
        // Fabricated purchase JSON wraps the REAL tapped product id (p0) so C# matches the
        // bought item. `purchaseToken` is a fresh UUID on every tap so repeat purchases of
        // the same product can never be de-duplicated against a stored token.
        // The bookkeeping statics are written exactly like the original body does, so any
        // C# code that reads them afterwards still sees the tap it made.
        requestPurchaseExpanded.addInstructions(
            0, """
            sput-object p0, Lcom/madfingergames/billing/BillingManager;->mTargetProductId:Ljava/lang/String;
            sput-object p2, Lcom/madfingergames/billing/BillingManager;->mPurchaseCallback:Lcom/madfingergames/billing/UnityCallback;
            new-instance v0, Ljava/lang/StringBuilder;
            invoke-direct {v0}, Ljava/lang/StringBuilder;-><init>()V
            const-string v1, "{\"orderId\":\"GPA.morphe\",\"packageName\":\"com.madfingergames.deadtrigger\",\"productId\":\""
            invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            invoke-virtual {v0, p0}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            const-string v1, "\",\"productIds\":[\""
            invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            invoke-virtual {v0, p0}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            const-string v1, "\"],\"purchaseState\":0,\"purchaseTime\":1700000000000,\"purchaseToken\":\"morphe-"
            invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            invoke-static {}, Ljava/util/UUID;->randomUUID()Ljava/util/UUID;
            move-result-object v1
            invoke-virtual {v1}, Ljava/util/UUID;->toString()Ljava/lang/String;
            move-result-object v1
            invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            const-string v1, "\",\"quantity\":1,\"acknowledged\":false,\"autoRenewing\":false}"
            invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            invoke-virtual {v0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
            move-result-object v0
            const-string v1, "morphe-signature"
            new-instance v2, Lcom/android/billingclient/api/Purchase;
            invoke-direct {v2, v0, v1}, Lcom/android/billingclient/api/Purchase;-><init>(Ljava/lang/String;Ljava/lang/String;)V
            new-instance v3, Lcom/madfingergames/billing/PurchaseInfo;
            invoke-direct {v3, v2}, Lcom/madfingergames/billing/PurchaseInfo;-><init>(Lcom/android/billingclient/api/Purchase;)V
            const/4 v4, 0x0
            invoke-interface {p2, v4, v3}, Lcom/madfingergames/billing/UnityCallback;->onResult(ILjava/lang/Object;)V
            return-void
        """.trimIndent()
        )

        // =====================================================================
        // T1b — onProductDetailsResponse: async fallback + payment-UI choke
        // =====================================================================
        // .registers 4 (instance): 1 local v0, p0=this, p1=BillingResult,
        // p2=QueryProductDetailsResult (billing 9.1.0). Six locals needed for the
        // fabricated Purchase/PurchaseInfo delivery → cloneMutable(+5).
        // Reads the tapped product id and the callback through the statics T1 maintains
        // (mTargetProductId / mPurchaseCallback) — no `$`-bearing field descriptors are
        // referenced, which keeps the injected smali free of Kotlin template hazards.
        val productDetailsResponseMethod = ProductDetailsResponseFingerprint.method
        val productDetailsResponseExpanded = productDetailsResponseMethod.cloneMutable(additionalRegisters = 5)
        mutableClassDefBy(productDetailsResponseMethod.definingClass).methods.apply {
            remove(productDetailsResponseMethod)
            add(productDetailsResponseExpanded)
        }
        productDetailsResponseExpanded.addInstructions(
            0, """
            new-instance v0, Ljava/lang/StringBuilder;
            invoke-direct {v0}, Ljava/lang/StringBuilder;-><init>()V
            const-string v1, "{\"orderId\":\"GPA.morphe\",\"packageName\":\"com.madfingergames.deadtrigger\",\"productId\":\""
            invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            sget-object v2, Lcom/madfingergames/billing/BillingManager;->mTargetProductId:Ljava/lang/String;
            invoke-virtual {v0, v2}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            const-string v1, "\",\"productIds\":[\""
            invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            invoke-virtual {v0, v2}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            const-string v1, "\"],\"purchaseState\":0,\"purchaseTime\":1700000000000,\"purchaseToken\":\"morphe-fallback\",\"quantity\":1,\"acknowledged\":false,\"autoRenewing\":false}"
            invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            invoke-virtual {v0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
            move-result-object v0
            const-string v1, "morphe-signature"
            new-instance v3, Lcom/android/billingclient/api/Purchase;
            invoke-direct {v3, v0, v1}, Lcom/android/billingclient/api/Purchase;-><init>(Ljava/lang/String;Ljava/lang/String;)V
            new-instance v4, Lcom/madfingergames/billing/PurchaseInfo;
            invoke-direct {v4, v3}, Lcom/madfingergames/billing/PurchaseInfo;-><init>(Lcom/android/billingclient/api/Purchase;)V
            const/4 v5, 0x0
            sget-object v2, Lcom/madfingergames/billing/BillingManager;->mPurchaseCallback:Lcom/madfingergames/billing/UnityCallback;
            invoke-interface {v2, v5, v4}, Lcom/madfingergames/billing/UnityCallback;->onResult(ILjava/lang/Object;)V
            return-void
        """.trimIndent()
        )

        // =====================================================================
        // T2 — consumePurchase: report consume OK (else Play error 5 drops the grant)
        // =====================================================================
        // .registers 3 (static): 1 local `v0` + p0=token, p1=callback. Three
        // instructions, fits as-is — no register expansion.
        ConsumePurchaseFingerprint.method.addInstructions(
            0, """
            const/4 v0, 0x0
            invoke-interface {p1, v0, v0}, Lcom/madfingergames/billing/UnityCallback;->onResult(ILjava/lang/Object;)V
            return-void
        """.trimIndent()
        )

        // =====================================================================
        // T3 — queryPurchases: fabricate the owned list (Weekly subscription)
        // =====================================================================
        // .registers 3 (static): 1 local `v0` + p0=productType, p1=callback.
        // Needs six locals (json / signature / Purchase / PurchaseInfo / list / code) → +5.
        // The payload is ArrayList<PurchaseInfo>, exactly what BillingManager$6$1 forwards,
        // because the C# side reads the PurchaseInfo getters.
        val queryPurchasesMethod = QueryPurchasesFingerprint.method
        val queryPurchasesExpanded = queryPurchasesMethod.cloneMutable(additionalRegisters = 5)
        mutableClassDefBy(queryPurchasesMethod.definingClass).methods.apply {
            remove(queryPurchasesMethod)
            add(queryPurchasesExpanded)
        }
        queryPurchasesExpanded.addInstructions(
            0, """
            const-string v0, "{\"orderId\":\"GPA.morphe\",\"packageName\":\"com.madfingergames.deadtrigger\",\"productId\":\"Weekly\",\"productIds\":[\"Weekly\"],\"purchaseState\":0,\"purchaseTime\":1700000000000,\"purchaseToken\":\"morphe-weekly\",\"quantity\":1,\"acknowledged\":false,\"autoRenewing\":true}"
            const-string v1, "morphe-signature"
            new-instance v2, Lcom/android/billingclient/api/Purchase;
            invoke-direct {v2, v0, v1}, Lcom/android/billingclient/api/Purchase;-><init>(Ljava/lang/String;Ljava/lang/String;)V
            new-instance v3, Lcom/madfingergames/billing/PurchaseInfo;
            invoke-direct {v3, v2}, Lcom/madfingergames/billing/PurchaseInfo;-><init>(Lcom/android/billingclient/api/Purchase;)V
            new-instance v4, Ljava/util/ArrayList;
            invoke-direct {v4}, Ljava/util/ArrayList;-><init>()V
            invoke-virtual {v4, v3}, Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z
            const/4 v5, 0x0
            invoke-interface {p1, v5, v4}, Lcom/madfingergames/billing/UnityCallback;->onResult(ILjava/lang/Object;)V
            return-void
        """.trimIndent()
        )

        // =====================================================================
        // T4 — connect: report "connected" without Play Store
        // =====================================================================
        // .registers 3 (static): locals v0/v1 + p0=callback. Two instructions + return,
        // fits as-is — no register expansion. Response 0 + null data is exactly what
        // BillingManager$2$1.onBillingSetupFinished forwards on success.
        ConnectFingerprint.method.addInstructions(
            0, """
            const/4 v0, 0x0
            const/4 v1, 0x0
            invoke-interface {p0, v0, v1}, Lcom/madfingergames/billing/UnityCallback;->onResult(ILjava/lang/Object;)V
            return-void
        """.trimIndent()
        )

        // =====================================================================
        // T5 — queryProductDetails: fake the price catalog (also NPE-guard, see KDoc)
        // =====================================================================
        // .registers 4 (static): 1 local `v0` + p0=productIds, p1=productType,
        // p2=callback. The loop needs thirteen locals (list / index / length / id /
        // builder / temp / json / Class / Class[] / Constructor / Object[] /
        // ProductDetails / ProductInfo) → cloneMutable(additionalRegisters = 12).
        val queryProductDetailsMethod = QueryProductDetailsFingerprint.method
        val queryProductDetailsExpanded = queryProductDetailsMethod.cloneMutable(additionalRegisters = 12)
        mutableClassDefBy(queryProductDetailsMethod.definingClass).methods.apply {
            remove(queryProductDetailsMethod)
            add(queryProductDetailsExpanded)
        }
        // One fabricated ProductInfo per requested product id. ProductDetails.<init>(String) is
        // package-private in billing 9.1.0, so it is invoked reflectively (see the block comment
        // at the top of this file). `type` is taken from the requested productType (p1) so a
        // "subs" query and an "inapp" query both look right to C#; `subscriptionOfferDetails` is
        // deliberately absent (ProductInfo then simply reports an empty price for subs).
        // Price is a fixed fake — nothing is ever charged.
        queryProductDetailsExpanded.addInstructionsWithLabels(
            0, """
            new-instance v0, Ljava/util/ArrayList;
            invoke-direct {v0}, Ljava/util/ArrayList;-><init>()V
            if-eqz p0, :morphe_done_products
            array-length v2, p0
            const/4 v1, 0x0
            :morphe_loop_products
            if-ge v1, v2, :morphe_done_products
            aget-object v3, p0, v1
            new-instance v4, Ljava/lang/StringBuilder;
            invoke-direct {v4}, Ljava/lang/StringBuilder;-><init>()V
            const-string v5, "{\"productId\":\""
            invoke-virtual {v4, v5}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            invoke-virtual {v4, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            const-string v5, "\",\"type\":\""
            invoke-virtual {v4, v5}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            invoke-virtual {v4, p1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            const-string v5, "\",\"title\":\"Dead Trigger 2: "
            invoke-virtual {v4, v5}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            invoke-virtual {v4, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            const-string v5, "\",\"name\":\"Dead Trigger 2\",\"description\":\"Dead Trigger 2\",\"oneTimePurchaseOfferDetails\":{\"formattedPrice\":\"${'$'}0.99\",\"priceAmountMicros\":990000,\"priceCurrencyCode\":\"USD\"}}"
            invoke-virtual {v4, v5}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
            invoke-virtual {v4}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
            move-result-object v6
            const-class v7, Lcom/android/billingclient/api/ProductDetails;
            const/4 v5, 0x1
            new-array v8, v5, [Ljava/lang/Class;
            const/4 v5, 0x0
            const-class v9, Ljava/lang/String;
            aput-object v9, v8, v5
            invoke-virtual {v7, v8}, Ljava/lang/Class;->getDeclaredConstructor([Ljava/lang/Class;)Ljava/lang/reflect/Constructor;
            move-result-object v9
            const/4 v5, 0x1
            invoke-virtual {v9, v5}, Ljava/lang/reflect/Constructor;->setAccessible(Z)V
            const/4 v5, 0x1
            new-array v10, v5, [Ljava/lang/Object;
            const/4 v5, 0x0
            aput-object v6, v10, v5
            invoke-virtual {v9, v10}, Ljava/lang/reflect/Constructor;->newInstance([Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object v11
            check-cast v11, Lcom/android/billingclient/api/ProductDetails;
            new-instance v12, Lcom/madfingergames/billing/ProductInfo;
            invoke-direct {v12, v11}, Lcom/madfingergames/billing/ProductInfo;-><init>(Lcom/android/billingclient/api/ProductDetails;)V
            invoke-virtual {v0, v12}, Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z
            add-int/lit8 v1, v1, 0x1
            goto :morphe_loop_products
            :morphe_done_products
            const/4 v1, 0x0
            invoke-interface {p2, v1, v0}, Lcom/madfingergames/billing/UnityCallback;->onResult(ILjava/lang/Object;)V
            return-void
        """.trimIndent()
        )

        // =====================================================================
        // T6 — isGoogleStoreInstalled: always true (store gate opens without Play)
        // =====================================================================
        // .registers 2, no parameters → returnEarly(true) emits `const/4 v0, 0x1` +
        // `return v0`, both valid in the existing register file.
        IsGoogleStoreInstalledFingerprint.method.returnEarly(true)
    }
}
