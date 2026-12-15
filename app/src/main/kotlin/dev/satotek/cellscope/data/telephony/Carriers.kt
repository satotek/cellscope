package dev.satotek.cellscope.data.telephony

import android.content.Context
import org.json.JSONObject

/**
 * The network a PLMN belongs to, as people name it: "au" for both KDDI's LTE 440-50 and NR 440-54.
 *
 * Android cannot supply this. The name in a cell's identity is whatever the network broadcasts,
 * or the SIM's own label (IIJ for docomo's 440-10), or just the digits; so the app carries a table
 * built from Wikipedia by tools/update_plmn.py.
 */
data class Carrier(val iso: String, val name: String) {
    /** Groups PLMNs of one brand within a country; the same brand abroad stays separate. */
    val key: String get() = "$iso/$name"

    /** Regional-indicator flag for the ISO code, or empty for codes the table could not place. */
    val flag: String get() = flagOf(iso)

    companion object {
        /** Stands in for a PLMN the table lacks, so it can still be filtered on its own. */
        fun unknown(plmn: String): Carrier = Carrier("", plmn)

        fun flagOf(iso: String): String {
            if (iso.length != 2 || !iso.all { it in 'A'..'Z' }) return ""
            return iso.map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("")
        }
    }
}

object Carriers {
    private const val ASSET = "plmn.json"

    @Volatile private var table: Map<String, Carrier>? = null

    /**
     * "440-50" and "44050" both resolve; null when the table lacks it. A zero-padded "440-050" does
     * not: three-digit MNCs are real (310-260), so the padding cannot be told from the code.
     */
    fun of(context: Context, plmn: String): Carrier? = load(context)[normalise(plmn)]

    /** Like [of] but never loads: null until the table is in memory. Safe on the main thread. */
    fun peek(plmn: String): Carrier? = table?.get(normalise(plmn))

    val isLoaded: Boolean get() = table != null

    /** Never null: unknown PLMNs come back as their own number. */
    fun named(context: Context, plmn: String): Carrier = of(context, plmn) ?: Carrier.unknown(plmn)

    internal fun normalise(plmn: String): String = plmn.filter { it.isDigit() }

    private fun load(context: Context): Map<String, Carrier> {
        table?.let { return it }
        return synchronized(this) {
            table ?: runCatching {
                context.applicationContext.assets.open(ASSET).bufferedReader().use { parse(it.readText()) }
            }.getOrDefault(emptyMap()).also { table = it }
        }
    }

    internal fun parse(json: String): Map<String, Carrier> {
        val plmn = JSONObject(json).getJSONObject("plmn")
        // One instance per brand, so the ~2,500 entries share a few hundred objects.
        val interned = HashMap<Carrier, Carrier>()
        val out = HashMap<String, Carrier>(plmn.length() * 2)
        for (code in plmn.keys()) {
            val row = plmn.getJSONArray(code)
            val c = Carrier(row.getString(0), row.getString(1))
            out[code] = interned.getOrPut(c) { c }
        }
        return out
    }
}
