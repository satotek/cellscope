package dev.satotek.cellscope.ui.more

import android.content.res.AssetManager
import org.json.JSONArray
import org.json.JSONObject

internal data class OssLicense(val spdxId: String, val name: String, val url: String?)

internal data class OssLibrary(
    val id: String,
    val name: String,
    val version: String?,
    val authors: String?,
    val website: String?,
    val licenses: List<OssLicense>,
)

/**
 * Reads the AboutLibraries plugin output (`R.raw.aboutlibraries`). The plugin owns the list and the
 * metadata; licence texts come from `assets/licenses` because the plugin's own are SPDX templates
 * with the copyright line left blank, which MIT and BSD notices must not be.
 */
internal object OssLibraries {

    fun parse(json: String): List<OssLibrary> {
        val root = JSONObject(json)
        val licenses = root.optJSONObject("licenses") ?: JSONObject()
        val libraries = root.getJSONArray("libraries").objects().map { lib ->
            OssLibrary(
                id = lib.getString("uniqueId"),
                name = lib.optString("name").ifBlank { lib.getString("uniqueId") },
                version = lib.optString("artifactVersion").ifBlank { null },
                authors = lib.optJSONArray("developers")?.objects()
                    ?.mapNotNull { it.optString("name").ifBlank { null } }
                    ?.distinct()?.joinToString(", ")?.ifBlank { null },
                website = lib.optString("website").ifBlank { null },
                licenses = lib.optJSONArray("licenses")?.strings().orEmpty().map { key ->
                    val l = licenses.optJSONObject(key)
                    OssLicense(
                        spdxId = l?.optString("spdxId")?.ifBlank { null } ?: key,
                        name = l?.optString("name")?.ifBlank { null } ?: key,
                        url = l?.optString("url")?.ifBlank { null },
                    )
                }.distinctBy { it.spdxId },
            )
        }
        // MapLibre publishes geojson and turf under one display name; the artifact tells them apart.
        val shared = libraries.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys
        return libraries
            .map { if (it.name in shared) it.copy(name = "${it.name} (${it.id.substringAfter(':')})") else it }
            .sortedBy { it.name.lowercase() }
    }

    /** A library's own notice first, so MIT and BSD show the real copyright holders. */
    fun textAssets(library: OssLibrary, license: OssLicense): List<String> = listOf(
        "licenses/${library.id.replace(':', '_')}/${license.spdxId}.txt",
        "licenses/${license.spdxId}.txt",
    )

    fun text(assets: AssetManager, library: OssLibrary, license: OssLicense): String? = textAssets(library, license).firstNotNullOfOrNull { name ->
        runCatching { assets.open(name).bufferedReader().use { reflow(it.readText()) } }.getOrNull()
    }

    /**
     * Licence files are hard-wrapped at ~80 columns, which leaves ragged half-lines on a phone.
     * Joins the wrapped lines of each paragraph; list items and `====` / `----` underlines keep
     * their own lines so numbering and headings survive.
     */
    fun reflow(text: String): String = text.replace("\r\n", "\n").trim()
        .split(PARAGRAPH_BREAK)
        .joinToString("\n\n") { paragraph ->
            val out = StringBuilder()
            var previous = ""
            paragraph.lines().map(String::trim).forEach { line ->
                val ownLine = LIST_ITEM.matches(line) || UNDERLINE.matches(line) || UNDERLINE.matches(previous)
                if (out.isNotEmpty()) out.append(if (ownLine) '\n' else ' ')
                out.append(line)
                previous = line
            }
            out.toString()
        }

    private val PARAGRAPH_BREAK = Regex("""\n\s*\n""")
    private val LIST_ITEM = Regex("""^(\*|-|\d+(\.\d+)*\.|\([a-z0-9]+\))\s.*""")
    private val UNDERLINE = Regex("""^[=-]{3,}$""")

    private fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONArray.strings() = (0 until length()).mapNotNull { optString(it).ifBlank { null } }
}
