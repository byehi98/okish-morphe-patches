package app.pianotiles2.patches.billing

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.rawResourcePatch
import app.pianotiles2.shared.Constants.COMPATIBILITY_PIANO_TILES_2
import java.io.File

/**
 * Piano Tiles 2 1.13.8 — **Free store items** (in-game currency prices set to 0).
 *
 * ### The table
 *
 * `assets/data/table/store.csv` is the local store catalogue the engine reads at boot:
 *
 * ```
 * id,item_type,item_content,buy_mode,productid,icon,price,max_purchase_times_per_day
 * ```
 *
 * `buy_mode` is the payment route (1 = IAP, 2 = video, 3 = diamonds, 4 = coins) and `price`
 * is the cost in that currency. The shipped 1.13.8 rows are:
 *
 * ```
 * 17 relive_001      buy_mode=4 (coins)    price=120
 * 18 slow_001        buy_mode=4 (coins)    price=75
 * 19 miss_001        buy_mode=4 (coins)    price=75
 * 20 speed_001       buy_mode=4 (coins)    price=75
 * 21 exp_boost_001   buy_mode=4 (coins)    price=100
 * 22 exp_boost_002   buy_mode=3 (diamonds) price=0   (already free)
 * ```
 *
 * Setting `price` to `0` on every non-IAP row (buy_mode 2/3/4) makes revives and the
 * speed/miss/exp boosts free, while `buy_mode=1` real-money products keep their price — their
 * grant is server-verified, so making them "free" locally would only produce a failed
 * transaction.
 *
 * ### Why editing the CSV is enough
 *
 * The table is local-only: `assets/data/flight_android` and `assets/data/config_android` never
 * reference `.csv` or `/table/` (verified), so the remote flight config (`flight: 16713`) does
 * not overwrite prices. Nothing here touches tracked counters, so unlike balance edits it does
 * not go through `KaAnticheatValue`'s verifier.
 *
 * ### Editing rules
 *
 * The file ships with CRLF line endings, a header row, a Chinese comment row, then the data
 * rows, and **no trailing newline** on the last line. This patch:
 *
 *  - splits on the file's own line ending and re-joins with it, so CRLF and the missing
 *    trailing newline are preserved exactly;
 *  - locates `id` / `buy_mode` / `productid` / `price` by header name and fails loudly if the
 *    header changes;
 *  - only rewrites rows that parse as data (numeric `id`, `buy_mode`, `price`) with
 *    `buy_mode` in 2/3/4 and `price != 0`, leaving the header/comment rows and quoting
 *    untouched;
 *  - is idempotent: when every eligible row already costs `0` it logs and does not rewrite.
 */
private const val STORE_TABLE = "assets/data/table/store.csv"

/** Splits one CSV line on commas outside double quotes, keeping quotes and field text as-is. */
private fun splitCsvLine(line: String): List<String> {
    val fields = mutableListOf<String>()
    val current = StringBuilder()
    var inQuotes = false
    for (char in line) {
        when {
            char == '"' -> {
                inQuotes = !inQuotes
                current.append(char)
            }
            char == ',' && !inQuotes -> {
                fields += current.toString()
                current.clear()
            }
            else -> current.append(char)
        }
    }
    fields += current.toString()
    return fields
}

@Suppress("unused")
val pianoTiles2FreeStorePatch = rawResourcePatch(
    name = "Free store items",
    description = "Revives and the speed/miss/exp boosts cost 0 coins or diamonds in the " +
        "store. Real-money products keep their price.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_PIANO_TILES_2)

    execute {
        val file: File = get(STORE_TABLE, true)
        val original = file.readText()

        val eol = if (original.contains("\r\n")) "\r\n" else "\n"
        val lines = original.split(eol).toMutableList()
        if (lines.isEmpty()) {
            throw PatchException("Free store items: $STORE_TABLE is empty — unsupported version?")
        }

        val header = splitCsvLine(lines[0])
        val idIndex = header.indexOf("id")
        val buyModeIndex = header.indexOf("buy_mode")
        val productIndex = header.indexOf("productid")
        val priceIndex = header.indexOf("price")
        if (idIndex < 0 || buyModeIndex < 0 || productIndex < 0 || priceIndex < 0) {
            throw PatchException(
                "Free store items: unexpected header in $STORE_TABLE (${lines[0]}); expected" +
                    " id, buy_mode, productid and price columns — unsupported version?"
            )
        }

        var changed = 0
        for (index in 1 until lines.size) {
            val fields = splitCsvLine(lines[index])
            if (fields.size != header.size) continue

            val id = fields[idIndex].toIntOrNull() ?: continue
            val buyMode = fields[buyModeIndex].toIntOrNull() ?: continue
            val price = fields[priceIndex].toIntOrNull() ?: continue

            // buy_mode 1 is IAP (server-verified grant); 2 = video, 3 = diamonds, 4 = coins.
            if (buyMode !in 2..4 || price == 0) continue

            val updated = fields.toMutableList()
            updated[priceIndex] = "0"
            lines[index] = updated.joinToString(",")
            println(
                "Free store items: row $id (${fields[productIndex]}) price $price -> 0" +
                    " (buy_mode=$buyMode)"
            )
            changed++
        }

        if (changed == 0) {
            println("Free store items: all eligible rows already cost 0 in $STORE_TABLE, skipping")
            return@execute
        }

        file.writeText(lines.joinToString(eol))
        println("Free store items: set $changed price(s) to 0 in $STORE_TABLE")
    }
}
