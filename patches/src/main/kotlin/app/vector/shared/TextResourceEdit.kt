package app.vector.shared

import app.morphe.patcher.patch.PatchException
import java.io.File

/**
 * Helpers for editing Vector's plain-text game assets (`assets/www/`).
 *
 * All five Vector patches are text edits, so they share two rules enforced here:
 *
 *  1. **Exactly one anchor.** Every anchor below is a version-specific literal
 *     that occurs exactly once in the 3.1.0 asset. If an app update duplicates
 *     or drops it, the patch fails loudly instead of corrupting the script.
 *  2. **Idempotent.** Resource patches run sequentially and several of them edit
 *     `index.html`, so each edit first checks for its own already-applied marker
 *     (or already-present flag) and skips when it is there.
 */
internal fun wwwFile(name: String): String = "assets/www/$name"

/** One literal, single-occurrence substitution inside a text asset. */
internal class TextReplacement(val anchor: String, val replacement: String)

/**
 * Applies [replacements] to [file] as one atomic edit: every anchor is verified
 * to occur exactly once before anything is written, then the file is written
 * once. Skips when all [alreadyApplied] markers are already present.
 */
internal fun applyTextReplacements(
    file: File,
    label: String,
    replacements: List<TextReplacement>,
    alreadyApplied: List<String>,
) {
    val original = file.readText()

    if (alreadyApplied.isNotEmpty() && alreadyApplied.all { original.contains(it) }) {
        println("$label: already applied in ${file.name}, skipping")
        return
    }

    replacements.forEach { replacement ->
        requireOccurrences(file, label, original, replacement.anchor, 1)
    }

    var updated = original
    replacements.forEach { replacement ->
        updated = updated.replace(replacement.anchor, replacement.replacement)
    }

    file.writeText(updated)
    println(
        "$label: ${replacements.size} replacement(s) in ${file.name} " +
            "(${original.length} -> ${updated.length} B)"
    )
}

/**
 * Inserts [statement] on its own line immediately before the unique line
 * containing [anchorLine], reusing that line's indentation. Skips when
 * [alreadyPresent] occurs anywhere in the file.
 */
internal fun insertStatementBeforeLine(
    file: File,
    label: String,
    anchorLine: String,
    statement: String,
    alreadyPresent: String,
) {
    val original = file.readText()

    if (original.contains(alreadyPresent)) {
        println("$label: flag already present in ${file.name}, skipping")
        return
    }

    requireOccurrences(file, label, original, anchorLine, 1)

    val anchorIndex = original.indexOf(anchorLine)
    val lineStart = original.lastIndexOf('\n', anchorIndex).let { if (it < 0) 0 else it + 1 }

    var indentEnd = lineStart
    while (indentEnd < anchorIndex &&
        (original[indentEnd] == ' ' || original[indentEnd] == '\t')
    ) {
        indentEnd++
    }
    val indent = original.substring(lineStart, indentEnd)

    val updated = original.substring(0, lineStart) +
        indent + statement + "\n" +
        original.substring(lineStart)

    file.writeText(updated)
    println("$label: inserted '$statement' into ${file.name} (${original.length} -> ${updated.length} B)")
}

/** Throws [PatchException] unless [needle] occurs exactly [expected] times in [text]. */
private fun requireOccurrences(
    file: File,
    label: String,
    text: String,
    needle: String,
    expected: Int,
) {
    val count = countOccurrences(text, needle)
    if (count != expected) {
        throw PatchException(
            "$label: expected exactly $expected occurrence(s) of \"$needle\" in " +
                "assets/www/${file.name}, found $count. The app version/asset layout " +
                "changed — re-verify the anchor before patching."
        )
    }
}

private fun countOccurrences(text: String, needle: String): Int {
    var count = 0
    var from = 0
    while (true) {
        val index = text.indexOf(needle, from)
        if (index < 0) return count
        count++
        from = index + needle.length
    }
}
