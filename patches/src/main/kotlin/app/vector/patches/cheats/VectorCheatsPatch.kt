package app.vector.patches.cheats

import app.morphe.patcher.patch.rawResourcePatch
import app.vector.shared.Constants.COMPATIBILITY_VECTOR
import app.vector.shared.insertStatementBeforeLine
import app.vector.shared.wwwFile

/**
 * Vector 3.1.0 — Enable the shipped cheats panel.
 *
 * `assets/www/cheat-gate.js` defines:
 *
 *     cheatsAllowed() = devBuild() || serverCheats()
 *     devBuild()      = globalThis.VECTOR_BUILD_TYPE === "dev" || isLocalPage(...)
 *
 * `isLocalPage` is false on Android (the page is served from
 * `appassets.androidplatform.net`, not a local file), so the flag is the only
 * switch that matters. Because `VECTOR_WEB` is true and `iap` is enabled,
 * `debugFullAllowed()` also becomes true, which registers the Progress cheats in
 * `level.js`: FULL toggle (`devSetFull`), heroes, trails, levels, `skins-open`
 * and `locations-tab`, alongside the Run/VFX/Payments/Popups/Push/Debug
 * sections.
 *
 * The panel and `lil-gui.esm.js` are already shipped; nothing else is needed.
 * Open it from Settings → CHEATS or with the backquote (`) key.
 *
 * `VECTOR_BUILD_TYPE` has only three readers in 3.1.0 (`cheat-gate.js`, the
 * `level.js` analytics `channel`, and `pulse.js` env), so the side effects are
 * limited to the analytics channel label.
 */
@Suppress("unused")
val vectorCheatsPatch = rawResourcePatch(
    name = "Enable cheats panel",
    description = "Enables the cheats/developer panel that ships inside the game " +
        "(Settings → CHEATS or the backquote key): FULL toggle, heroes, trails, levels, " +
        "skins and locations, plus run/VFX/payments/popups/debug sections.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_VECTOR)

    execute {
        insertStatementBeforeLine(
            file = get(wwwFile("index.html"), true),
            label = "Vector cheats",
            anchorLine = "window.VECTOR_PLATFORM = \"android\";",
            statement = "window.VECTOR_BUILD_TYPE = \"dev\";",
            alreadyPresent = "window.VECTOR_BUILD_TYPE",
        )
    }
}
