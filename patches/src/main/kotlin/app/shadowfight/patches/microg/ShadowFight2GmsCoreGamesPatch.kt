package app.shadowfight.patches.microg

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.shadowfight.patches.shared.Constants.COMPATIBILITY_SHADOW_FIGHT_2
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21c
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference
import org.w3c.dom.Element

private const val GMS_PACKAGE = "com.google.android.gms"

/**
 * Morphe MicroG 8.0+ ships under the `app.morphe.android.gms` application id (MicroG 7 and
 * older used `app.revanced.android.gms`).
 */
private const val MICROG_PACKAGE = "app.morphe.android.gms"

/**
 * Shadow Fight 2's original Play signing certificate SHA-1, lowercase hex as returned by
 * `apksigner verify --print-certs base.apk` on the untouched APK. Morphe MicroG reads it from the
 * `SPOOFED_PACKAGE_SIGNATURE` meta-data, hex-decodes it in `spoofBytesSignature`, and sends it to
 * Google as `client_sig` — that is what makes Nekki's OAuth client (package + original cert) match
 * again on a re-signed build.
 */
private const val ORIGINAL_SIGNER_SHA1 = "5d40d39626be112f1c5295a44b664e2de179f6bc"

// ── Games v2 (play-services-games-v2@@21.0.0) — REQUIRED ────────────────────

/** Games-v2 connect/sign-in client (`GamesSignInClient`); logcat shows it as `GamesConnectSrv`. */
private const val GAMES_V2_CONNECT_CLIENT = "Lcom/google/android/gms/internal/games_v2/zzp;"
private const val GAMES_V2_CONNECT_ACTION = "$GMS_PACKAGE.games.internal.connect.service.START"

/** Games API client used by `PlayGames.getGamesClient().requestServerSideAccess(...)`. */
private const val GAMES_API_CLIENT = "Lcom/google/android/gms/games/internal/zzah;"
private const val GAMES_API_ACTION = "$GMS_PACKAGE.games.service.START"

// ── Legacy Google Sign-In (play-services-auth@@20.7.0) — BEST EFFORT ────────

/** Interactive Google Sign-In GMS client (defensive; only hit if the sheet is ever shown). */
private const val SIGNIN_CLIENT = "Lcom/google/android/gms/auth/api/signin/internal/zbe;"
private const val SIGNIN_CLIENT_ACTION = "$GMS_PACKAGE.auth.api.signin.service.START"

/** Fallback activity that re-dispatches the interactive sign-in intent to GMS. */
private const val SIGNIN_HUB_ACTIVITY = "Lcom/google/android/gms/auth/api/signin/internal/SignInHubActivity;"
private const val SIGNIN_HUB_ACTION = "$GMS_PACKAGE.auth.GOOGLE_SIGN_IN"

private const val ERROR_PREFIX = "Shadow Fight 2 Play Games via Morphe MicroG"

/**
 * Shadow Fight 2 2.46.0 — **Play Games via Morphe MicroG** (opt-in, disabled by default).
 *
 * > **BAN RISK:** routing a *modified* client through Morphe MicroG makes Nekki's servers see a valid
 * > Google identity attached to an app whose signature/behaviour no longer matches the Play build.
 * > That breaks the game's terms of service and **can get the Google/game account banned**. Only
 * > use this experiment with a throwaway account, and only if you accept that risk. The patch is
 * > opt-in precisely because of this: `default = false`, so it never applies unless explicitly
 * > enabled. Nothing here makes online play safe or sanctioned.
 *
 * WHY: SF2's online stack is Google Play Games Services (GPGS) → server auth code → Nekki's
 * SmartFox backend. GPGS is bundled as `play-services-games-v2@@21.0.0` plus
 * `play-services-auth@@20.7.0`, and `com.google.games.bridge.*` drives games-v2 `PlayGames`.
 * On a re-signed build Google rejects the OAuth request because the package + signing certificate
 * no longer match Nekki's client (`Auth ... not registered to use OAuth2.0` on device). Morphe MicroG
 * (`app.morphe.android.gms`) implements the exact API SF2 calls — including
 * `IGamesService.requestServerSideAccess` — and, given the spoofed original certificate, presents
 * Nekki's client identity to Google again.
 *
 * This patch only redirects the **Games and Sign-In** service clients; Ads / Firebase /
 * measurement keep talking to real Google Play Services (the patched APK still needs real GMS
 * installed for those, and `GoogleApiAvailability` is deliberately untouched). It is not needed
 * for offline play.
 *
 * TARGETS (all resolved directly by class descriptor — no global string replacement, which would
 * also rewrite AdMob/Firebase/measurement):
 *
 *  1. `Lcom/google/android/gms/internal/games_v2/zzp;` — games-v2 connect/sign-in client.
 *     `getStartServiceAction()` → `app.morphe.android.gms.games.internal.connect.service.START`,
 *     and a `getStartServicePackage()` override returning `app.morphe.android.gms`.
 *  2. `Lcom/google/android/gms/games/internal/zzah;` — `IGamesService` client used by
 *     `requestServerSideAccess`. Action → `app.morphe.android.gms.games.service.START`, plus the
 *     same package override.
 *  3. `Lcom/google/android/gms/auth/api/signin/internal/zbe;` — legacy interactive Sign-In client.
 *     Action → `app.morphe.android.gms.auth.api.signin.service.START`, plus the package override.
 *  4. `Lcom/google/android/gms/auth/api/signin/internal/SignInHubActivity;` — the private
 *     `zbe(String)` fallback receives the *inbound* action (the original
 *     `com.google.android.gms.auth.GOOGLE_SIGN_IN` that `onCreate` already validated), overwrites
 *     its `p1` parameter with the microG action so the outbound `new Intent(p1)` targets
 *     `app.morphe.android.gms.auth.GOOGLE_SIGN_IN`, and rewrites the `setPackage` literal
 *     `com.google.android.gms` → `app.morphe.android.gms`. Morphe MicroG's `AuthSignInActivity` /
 *     `AuthSignInService` only declare the `app.morphe...` actions (verified against the 8.0.0
 *     manifest). `onCreate`'s inbound check is left untouched.
 *
 * WHY THE PACKAGE OVERRIDE (AND NOT `BaseGmsClient`): `BaseGmsClient` builds
 * `new Intent(action).setPackage(getStartServicePackage())`, with `getStartServicePackage()`
 * hardcoding `"com.google.android.gms"`. It is declared `protected` and non-final, so each client
 * can override it individually — patching `BaseGmsClient` itself would redirect every GMS client
 * in the app (ads, Firebase, availability checks). The dynamic `content://com.google.android.gms.
 * chimera` lookup returns null for the rewritten action and falls back to that explicit package,
 * so the chimera authority is **not** rewritten either.
 *
 * WHAT THIS PATCH DOES NOT DO: `getServiceDescriptor()` / `queryLocalInterface(...)` binder
 * descriptors (microG keeps the `com.google.android.gms.*` namespace), bundle keys
 * (`com.google.android.gms.games.key.*`, `.games.APP_ID`, `.games.version`), and any
 * ads/measurement/cloudmessaging literal are never touched.
 *
 * MANIFEST: declares `app.morphe.android.gms` in the existing `<queries>` block (targetSdk 35
 * hides it otherwise) and adds
 * `app.morphe.android.gms.SPOOFED_PACKAGE_SIGNATURE` = [ORIGINAL_SIGNER_SHA1] under
 * `<application>`. `SPOOFED_PACKAGE_NAME` is intentionally omitted — the app keeps its own
 * package name.
 *
 * REQUIREMENTS: Morphe MicroG 8.0+ installed and signed in with the Google account; the patched app must
 * **replace** the Play install (Google validates the package name). This is an experiment — the
 * microG <-> Nekki SmartFox backend exchange is not proven and needs a device test.
 */
@Suppress("unused")
val shadowFight2GmsCoreGamesPatch = bytecodePatch(
    name = "[Experimental] Play Games via Morphe MicroG",
    description = "[EXPERIMENTAL / BAN RISK] Routes only the Play Games sign-in and Games API " +
        "clients to Morphe MicroG (app.morphe.android.gms) and spoofs the original Nekki signing " +
        "certificate, so a re-signed build can authenticate to the game's online backend. The " +
        "game's servers will see a valid Google identity for a modified app, which breaks the " +
        "game's terms of service and can get the account banned — use a throwaway account only. " +
        "Requires Morphe MicroG installed and signed in. Ads and Firebase stay on real Google Play " +
        "Services. Not needed for offline play.",
    default = false,
) {
    compatibleWith(COMPATIBILITY_SHADOW_FIGHT_2)

    // ── Manifest half — inline resourcePatch dependency ──────────────────────
    // One context type per patch: bytecodePatch gets BytecodePatchContext (no file API),
    // resourcePatch gets ResourcePatchContext (get/document/delete). Defined inline with
    // default = false so PatchLoader never lists it as a second entry.
    dependsOn(
        resourcePatch(
            name = "[Experimental] Play Games via Morphe MicroG (manifest)",
            description = "Declares app.morphe.android.gms in <queries> and adds the " +
                "SPOOFED_PACKAGE_SIGNATURE meta-data Morphe MicroG reads.",
            default = false,
        ) {
            compatibleWith(COMPATIBILITY_SHADOW_FIGHT_2)

            execute {
                document("AndroidManifest.xml").use { manifest ->
                    val root = manifest.documentElement
                    val application =
                        manifest.getElementsByTagName("application").item(0) as Element

                    // The 2.46.0 manifest already has a <queries> block listing
                    // com.google.android.gms; create one before <application> only if a future
                    // build drops it, and never touch the existing entries.
                    val queries = (manifest.getElementsByTagName("queries").item(0) as? Element)
                        ?: manifest.createElement("queries").also { created ->
                            root.insertBefore(created, application)
                        }

                    val declaredPackages = (0 until queries.childNodes.length)
                        .mapNotNull { queries.childNodes.item(it) as? Element }
                        .filter { element -> element.tagName == "package" }
                        .map { element -> element.getAttribute("android:name") }

                    if (MICROG_PACKAGE !in declaredPackages) {
                        queries.appendChild(
                            manifest.createElement("package").apply {
                                setAttribute("android:name", MICROG_PACKAGE)
                            },
                        )
                    }

                    // The spoofing contract. Morphe MicroG reads these from the *calling* app's
                    // manifest, so the key prefix is Morphe MicroG's package name, not Google's.
                    val metaDataName = "$MICROG_PACKAGE.SPOOFED_PACKAGE_SIGNATURE"
                    val existing = (0 until application.childNodes.length)
                        .mapNotNull { application.childNodes.item(it) as? Element }
                        .firstOrNull { element ->
                            element.tagName == "meta-data" &&
                                element.getAttribute("android:name") == metaDataName
                        }

                    if (existing != null) {
                        existing.setAttribute("android:value", ORIGINAL_SIGNER_SHA1)
                    } else {
                        application.appendChild(
                            manifest.createElement("meta-data").apply {
                                setAttribute("android:name", metaDataName)
                                setAttribute("android:value", ORIGINAL_SIGNER_SHA1)
                            },
                        )
                    }
                }
            }
        },
    )

    execute {
        // ── 1. games-v2 connect / sign-in client ─────────────────────────────
        mutableClassDefByOrNull(GAMES_V2_CONNECT_CLIENT)
            ?.let { client ->
                val action = client.requiredMethod("getStartServiceAction")
                action.requireConstStringRewrite(
                    from = GAMES_V2_CONNECT_ACTION,
                    to = MICROG_PACKAGE + GAMES_V2_CONNECT_ACTION.removePrefix(GMS_PACKAGE),
                    site = "$GAMES_V2_CONNECT_CLIENT.getStartServiceAction()",
                )
                client.injectStartServicePackage(GAMES_V2_CONNECT_CLIENT)
            }
            ?: error("$ERROR_PREFIX: $GAMES_V2_CONNECT_CLIENT not found — unexpected build?")

        // ── 2. games API client (requestServerSideAccess) ────────────────────
        mutableClassDefByOrNull(GAMES_API_CLIENT)
            ?.let { client ->
                val action = client.requiredMethod("getStartServiceAction")
                action.requireConstStringRewrite(
                    from = GAMES_API_ACTION,
                    to = MICROG_PACKAGE + GAMES_API_ACTION.removePrefix(GMS_PACKAGE),
                    site = "$GAMES_API_CLIENT.getStartServiceAction()",
                )
                client.injectStartServicePackage(GAMES_API_CLIENT)
            }
            ?: error("$ERROR_PREFIX: $GAMES_API_CLIENT not found — unexpected build?")

        // ── 3. Legacy interactive Sign-In client (best effort) ───────────────
        runCatching {
            val client = mutableClassDefByOrNull(SIGNIN_CLIENT)
                ?: error("$SIGNIN_CLIENT missing")
            val action = client.requiredMethod("getStartServiceAction")
            action.requireConstStringRewrite(
                from = SIGNIN_CLIENT_ACTION,
                to = MICROG_PACKAGE + SIGNIN_CLIENT_ACTION.removePrefix(GMS_PACKAGE),
                site = "$SIGNIN_CLIENT.getStartServiceAction()",
            )
            client.injectStartServicePackage(SIGNIN_CLIENT)
        }.onFailure { throwable ->
            warn("interactive Sign-In client skipped: ${throwable.message}")
        }

        // ── 4. SignInHubActivity fallback (best effort) ──────────────────────
        runCatching {
            val activity = mutableClassDefByOrNull(SIGNIN_HUB_ACTIVITY)
                ?: error("$SIGNIN_HUB_ACTIVITY missing")
            // The private `zbe(String)` method takes exactly one String. `onCreate(Bundle)` also
            // contains the GOOGLE_SIGN_IN literal (its inbound-action check) and must stay as-is:
            // `zbm.zbc` starts this activity with that original action, and zbe(String) is what
            // forwards it on. Matching the single-String signature keeps the rewrite deterministic.
            val method = activity.methods.firstOrNull { candidate ->
                candidate.parameters.size == 1 &&
                    candidate.parameters[0].type == "Ljava/lang/String;" &&
                    candidate.implementation?.instructions
                        ?.any { instruction -> instruction.isConstString(SIGNIN_HUB_ACTION) } == true
            } ?: error("no zbe(String) method carrying \"$SIGNIN_HUB_ACTION\"")

            // zbe(String) receives the *inbound* action — the original
            // `com.google.android.gms.auth.GOOGLE_SIGN_IN` that onCreate has already validated and
            // which `zbm.zbc` put on the intent that started this activity. zbe then builds
            // `new Intent(p1)` for the outbound hop to GMS, so overwrite the p1 parameter with the
            // microG action first: Morphe MicroG's AuthSignInActivity only declares the `app.morphe...`
            // action. Overwriting the parameter is legal and intentional; onCreate keeps its own
            // original inbound-action check untouched (rewriting that would make it finish early).
            method.addInstructions(
                0,
                "const-string p1, \"$MICROG_PACKAGE.auth.GOOGLE_SIGN_IN\"",
            )

            // Now make the outbound comparison and setPackage target microG. Exact-match only, so
            // the GOOGLE_SIGN_IN literal and the bare package literal are handled independently.
            val replaced = method.replaceConstStringOrNull(
                from = SIGNIN_HUB_ACTION,
                to = MICROG_PACKAGE + SIGNIN_HUB_ACTION.removePrefix(GMS_PACKAGE),
            ) + method.replaceConstStringOrNull(
                from = GMS_PACKAGE,
                to = MICROG_PACKAGE,
            )
            if (replaced < 2) {
                error("only $replaced of 2 const-string literals replaced")
            }
        }.onFailure { throwable ->
            warn("SignInHubActivity fallback skipped: ${throwable.message}")
        }
    }
}

/**
 * Looks up a declared method by name (and parameter count). The classes patched here are
 * obfuscated, so the action/package methods are identified by their stable names — those override
 * `BaseGmsClient` and are not renamed.
 */
private fun MutableClass.requiredMethod(name: String, parameterCount: Int = 0): MutableMethod =
    methods.firstOrNull { method ->
        method.name == name && method.parameters.size == parameterCount
    } ?: error("$ERROR_PREFIX: ${this.type}->$name/$parameterCount not found")

/**
 * Adds `getStartServicePackage()` returning [MICROG_PACKAGE]. `BaseGmsClient` declares the base
 * method `protected` (not final), so a per-client override is legal; doing this per client avoids
 * redirecting every GMS client in the app.
 */
private fun MutableClass.injectStartServicePackage(site: String) {
    if (methods.any { method ->
            method.name == "getStartServicePackage" && method.parameters.isEmpty()
        }
    ) {
        error("$ERROR_PREFIX: $site already declares getStartServicePackage() — unexpected build?")
    }

    val method = MutableMethod(
        ImmutableMethod(
            type,
            "getStartServicePackage",
            emptyList(),
            "Ljava/lang/String;",
            AccessFlags.PROTECTED.value,
            null,
            null,
            MutableMethodImplementation(2),
        ),
    )
    method.addInstructions(
        0,
        """
            const-string v0, "$MICROG_PACKAGE"
            return-object v0
        """,
    )
    methods.add(method)
}

/** Rewrites every exact [from] `const-string` in the method, preserving the target register. */
private fun MutableMethod.replaceConstStringOrNull(from: String, to: String): Int {
    val instructions = implementation?.instructions ?: return 0
    val indices = instructions.indices.filter { index -> instructions[index].isConstString(from) }
    for (index in indices) {
        val register = getInstruction<OneRegisterInstruction>(index).registerA
        replaceInstruction(
            index,
            BuilderInstruction21c(
                Opcode.CONST_STRING,
                register,
                ImmutableStringReference(to),
            ),
        )
    }
    return indices.size
}

/**
 * [replaceConstStringOrNull] for a required site: aborts with a clear message if the literal is not
 * present, instead of silently shipping an unredirected client.
 */
private fun MutableMethod.requireConstStringRewrite(from: String, to: String, site: String) {
    if (replaceConstStringOrNull(from, to) == 0) {
        error("$ERROR_PREFIX: $site — \"$from\" const-string not found")
    }
}

private fun Instruction.isConstString(value: String): Boolean {
    if (opcode != Opcode.CONST_STRING) return false
    val reference = (this as? ReferenceInstruction)?.reference as? StringReference ?: return false
    return reference.string == value
}

/** Best-effort sites must not abort the patch; surface the reason in the build log instead. */
private fun warn(message: String) {
    println("[$ERROR_PREFIX] WARNING: $message")
}
