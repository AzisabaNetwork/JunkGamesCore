package net.azisaba.jg.plugin.arcade

import net.azisaba.jg.sdk.GuidePage
import org.bukkit.Material

/** The how-to-play pages of every game, from `guides.txt` in the jar. */
object Guides {
    private val pages: Map<String, List<GuidePage>> by lazy { parse(Guides::class.java.getResource("/guides.txt")!!.readText()) }

    fun of(id: String): List<GuidePage> = pages[id].orEmpty()

    /** `@id`, then one page per line: `icon|heading|text`. */
    fun parse(text: String): Map<String, List<GuidePage>> {
        val result = LinkedHashMap<String, MutableList<GuidePage>>()
        for (line in text.lines()) {
            if (line.isBlank() || line.startsWith("#")) continue
            if (line.startsWith("@")) {
                require(result.put(line.drop(1).trim(), ArrayList()) == null) { "$line is there twice" }
                continue
            }
            val (icon, heading, body) = line.split('|', limit = 3)
            result.values.last() += GuidePage(Material.valueOf(icon), mm(heading), mm(body))
        }
        return result
    }
}
