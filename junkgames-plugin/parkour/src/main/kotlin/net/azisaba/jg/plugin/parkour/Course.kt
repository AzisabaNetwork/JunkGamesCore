package net.azisaba.jg.plugin.parkour

import org.bukkit.ChatColor
import org.bukkit.Material
import org.bukkit.configuration.file.YamlConfiguration
import java.util.UUID

enum class CourseCategory(val icon: Material) {
    NORMAL(Material.WHITE_GLAZED_TERRACOTTA),
    SEGMENT(Material.LIGHT_BLUE_GLAZED_TERRACOTTA),
    BIOME(Material.GREEN_GLAZED_TERRACOTTA),
    UPDATE(Material.BLACK_GLAZED_TERRACOTTA),
    EXTEND(Material.BLUE_GLAZED_TERRACOTTA);

    /** `Normal`, `Update` … */
    val displayName: String = name[0] + name.substring(1).lowercase()

    val ranked: Boolean get() = this == UPDATE || this == EXTEND

    companion object {
        fun parse(text: String?): CourseCategory? = entries.firstOrNull { it.name.equals(text, true) }
    }
}

/** Colors of the ranks, by rank. */
val RANK_COLORS: List<ChatColor> = listOf(
    ChatColor.WHITE, ChatColor.GREEN, ChatColor.YELLOW, ChatColor.AQUA, ChatColor.DARK_GRAY, ChatColor.GOLD, ChatColor.GRAY,
    ChatColor.BLACK, ChatColor.BLUE, ChatColor.DARK_AQUA, ChatColor.DARK_RED, ChatColor.LIGHT_PURPLE, ChatColor.DARK_PURPLE, ChatColor.DARK_BLUE,
)

fun rankColor(rank: Int): String = RANK_COLORS[rank.coerceIn(0, RANK_COLORS.lastIndex)].toString()

/** A region of a course that is watched for players passing it. */
class CourseRegion(val course: Course, val kind: Kind, val region: BlockRegion) {
    enum class Kind { START, FINISH, CHECK }

    /** Precomputed outline for the particles. */
    val border: List<DoubleArray> = region.borderPoints()
    var position = 0
}

/**
 * A parkour course ("アスレ"). [name] keeps its leading color code (`§bUpdate1`)
 * and is also the file name of its data (`Parkours/<name>.yml`).
 *
 * Coordinates are stored relative to the lesser corner of [region] (the "Origin"), so a course can be
 * moved by editing only its origin. Courses named `Update<N>` / `Extend<N>` are rank-up courses.
 */
class Course(val name: String) {
    var enabled = false

    /** Made by [GeneratedCourses], which decides everything but records, rewards and [enabled]. */
    var generated = false
    var category = CourseCategory.NORMAL
    var borderColor = Rgb(0, 0, 0)
    var region = BlockRegion("world", 0, 0, 0, 0, 0, 0)
    var spawn = Pos("world", 0.0, 0.0, 0.0)
    var startLine: CourseRegion = CourseRegion(this, CourseRegion.Kind.START, region)
    var finishLine: CourseRegion = CourseRegion(this, CourseRegion.Kind.FINISH, region)

    /** Check areas by major number (index); a major number can have several areas (minor numbers). */
    val checkAreas: MutableList<MutableList<CourseRegion>> = mutableListOf()
    var rewards = intArrayOf(0, 0)
    var timeAttack = false
    var description = ""

    /** Best time (ms) of each player. */
    val records: MutableMap<UUID, Long> = HashMap()

    val prefixColor: String = Regex("(?i)§[0-9a-f]").find(name)?.value ?: "§f"
    val plainName: String = stripCodes(name)

    /** Rank of a rank-up course (`Update3` → 3), or null. */
    val rank: Int? = RANKED.matchEntire(plainName)?.groupValues?.get(2)?.toIntOrNull()

    val regions: List<CourseRegion> get() = listOf(startLine, finishLine) + checkAreas.flatten()

    fun majorOf(area: CourseRegion): Int = checkAreas.indexOfFirst { list -> list.any { it === area } }

    /** Reward for the first clear, or for later clears. */
    fun reward(clearedBefore: Boolean): Int = rewards[if (clearedBefore) minOf(1, rewards.lastIndex) else 0]

    fun topRecords(limit: Int = 10): List<Pair<UUID, Long>> =
        records.entries.sortedBy { it.value }.take(limit).map { it.key to it.value }

    /** Records [time]; true if it is the player's first record or a new personal best. */
    fun record(uuid: UUID, time: Long): Boolean {
        val best = records[uuid]
        if (best != null && best <= time) return false
        records[uuid] = time
        return true
    }

    fun newRegion(kind: CourseRegion.Kind, region: BlockRegion) = CourseRegion(this, kind, region)

    fun save(yaml: YamlConfiguration) {
        val origin = region.origin
        yaml.set("Enable", enabled)
        if (generated) yaml.set("Generated", CourseGenerator.VERSION)
        yaml.set("Category", category.name)
        yaml.set("Origin", origin.serialize())
        yaml.set("Region", region.relativeTo(origin).serialize())
        yaml.set("Spawn", spawn.relativeTo(origin).serialize())
        yaml.set("Border color", borderColor.serialize())
        yaml.set("Start line", startLine.region.relativeTo(origin).serialize())
        yaml.set("Finish line", finishLine.region.relativeTo(origin).serialize())
        yaml.set("Check areas", null)
        checkAreas.forEachIndexed { major, areas ->
            yaml.set("Check areas.$major", areas.map { it.region.relativeTo(origin).serialize() })
        }
        if (checkAreas.isEmpty()) yaml.set("Check areas", emptyList<String>())
        yaml.set("Time attack", timeAttack)
        yaml.set("Rewards", rewards.joinToString(","))
        yaml.set("Description", description)
        yaml.set("Records", records.entries.sortedBy { it.value }.map { "${it.key},${it.value}" })
    }

    companion object {
        private val RANKED = Regex("^(Update|Extend)(\\d+)$")

        /** Reads what [save] writes. */
        fun load(name: String, yaml: YamlConfiguration): Course = Course(name).apply {
            enabled = yaml.getBoolean("Enable")
            generated = yaml.contains("Generated")
            category = CourseCategory.parse(yaml.getString("Category")) ?: CourseCategory.NORMAL
            RANKED.matchEntire(plainName)?.let { category = CourseCategory.valueOf(it.groupValues[1].uppercase()) }
            val origin = Pos.parse(yaml.getString("Origin")) ?: Pos("world", 0.0, 0.0, 0.0)
            region = (BlockRegion.parse(yaml.getString("Region")) ?: region).offset(origin)
            spawn = origin + (Pos.parse(yaml.getString("Spawn")) ?: Pos(origin.world, 0.0, 0.0, 0.0))
            borderColor = Rgb.parse(yaml.getString("Border color")) ?: borderColor
            startLine = newRegion(CourseRegion.Kind.START, (BlockRegion.parse(yaml.getString("Start line")) ?: region).offset(origin))
            finishLine = newRegion(CourseRegion.Kind.FINISH, (BlockRegion.parse(yaml.getString("Finish line")) ?: region).offset(origin))
            yaml.getConfigurationSection("Check areas")?.let { section ->
                section.getKeys(false).mapNotNull { k -> k.toIntOrNull()?.let { it to k } }.sortedBy { it.first }.forEach { (_, key) ->
                    val areas = section.getStringList(key).mapNotNull { BlockRegion.parse(it)?.offset(origin) }
                    if (areas.isNotEmpty()) checkAreas += areas.map { newRegion(CourseRegion.Kind.CHECK, it) }.toMutableList()
                }
            }
            timeAttack = yaml.getBoolean("Time attack")
            val outdated = generated && yaml.getInt("Generated") != CourseGenerator.VERSION
            rewards = (yaml.getString("Rewards") ?: "0,0").split(',').mapNotNull { it.trim().toIntOrNull() }.ifEmpty { listOf(0, 0) }.toIntArray()
            description = yaml.getString("Description") ?: ""
            // records are "uuid,time" lines; a "Records.<uuid>: time" map is read too
            val recordSection = yaml.getConfigurationSection("Records")
            if (recordSection != null) {
                for (key in recordSection.getKeys(false)) {
                    val uuid = runCatching { UUID.fromString(key) }.getOrNull() ?: continue
                    records[uuid] = recordSection.getLong(key)
                }
            } else {
                for (line in yaml.getStringList("Records")) {
                    val p = line.split(',')
                    val uuid = runCatching { UUID.fromString(p[0].trim()) }.getOrNull() ?: continue
                    records[uuid] = p.getOrNull(1)?.trim()?.toLongOrNull() ?: continue
                }
            }
            // times on a course that looks different now
            if (outdated) records.clear()
        }
    }
}
