package app.vector.patches.heroes

import app.morphe.patcher.patch.rawResourcePatch
import app.vector.shared.Constants.COMPATIBILITY_VECTOR
import app.vector.shared.insertStatementBeforeLine
import app.vector.shared.wwwFile

/**
 * Vector 3.1.0 — Unlock all heroes.
 *
 * `level.js` reads `globalThis.VECTOR_ALL_HEROES` once while building the
 * progress store (`JN(...)`), and the hero-ownership predicate becomes
 * `allHeroes || P.includes(e)`. Seeding the flag before `level.js` loads marks
 * the whole shipped roster (`VECTOR_HEROES`) as owned, including paid heroes.
 *
 * This does not unlock hero trails or skins — those are entitlements, so combine
 * with "Unlock FULL edition" for FULL-only cosmetics.
 *
 * The flag is inserted immediately before the unique
 * `window.VECTOR_PLATFORM = "android";` line, inside the same inline config
 * script that seeds the other `window.VECTOR_*` globals, so ordering relative to
 * `level.js` is guaranteed.
 */
@Suppress("unused")
val vectorAllHeroesPatch = rawResourcePatch(
    name = "Unlock all heroes",
    description = "Marks every hero in the shipped roster as owned by setting " +
        "window.VECTOR_ALL_HEROES before the game boots. Hero trails and skins are " +
        "entitlements and need the FULL edition patch.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_VECTOR)

    execute {
        insertStatementBeforeLine(
            file = get(wwwFile("index.html"), true),
            label = "Vector heroes",
            anchorLine = "window.VECTOR_PLATFORM = \"android\";",
            statement = "window.VECTOR_ALL_HEROES = true;",
            alreadyPresent = "window.VECTOR_ALL_HEROES",
        )
    }
}
