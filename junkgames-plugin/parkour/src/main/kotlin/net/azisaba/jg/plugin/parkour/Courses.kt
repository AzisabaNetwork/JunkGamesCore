package net.azisaba.jg.plugin.parkour

import org.bukkit.Location
import org.bukkit.configuration.file.YamlConfiguration
import java.io.File
import java.util.logging.Level

/**
 * All courses, and an index from chunks to the regions (start lines, finish lines, check areas)
 * of the enabled courses, so that a move only checks the regions of its chunk.
 */
class Courses(private val plugin: ParkourGame) {
    val folder = File(plugin.dataFolder, "Parkours")
    private val courses = LinkedHashMap<String, Course>()
    private val index = HashMap<String, HashMap<Long, MutableList<CourseRegion>>>()

    val all: Collection<Course> get() = courses.values

    fun load() {
        folder.mkdirs()
        courses.clear()
        index.clear()
        folder.listFiles { f -> f.isFile && f.name.endsWith(".yml") }?.sortedBy { it.name }?.forEach { file ->
            val name = file.name.removeSuffix(".yml")
            try {
                put(Course.load(name, YamlConfiguration.loadConfiguration(file)))
            } catch (e: Exception) {
                plugin.logger.log(Level.WARNING, "コース $name を読み込めませんでした", e)
            }
        }
        plugin.logger.info("${courses.size} 個のコースを読み込みました")
    }

    operator fun get(name: String): Course? = courses[name]

    /** Looks a course up by its name with or without color codes (`&b` / `§b`). */
    fun find(input: String): Course? {
        val translated = translateAmpersand(input)
        return courses[translated] ?: courses.values.firstOrNull { it.plainName.equals(stripCodes(translated), true) }
    }

    fun enabled(category: CourseCategory): List<Course> = courses.values.filter { it.enabled && it.category == category }

    fun create(name: String): Course {
        val course = Course(name)
        put(course)
        save(course)
        return course
    }

    /** Puts [course] in the place of the one with the same name. */
    fun replace(course: Course) {
        courses[course.name]?.let { unindex(it) }
        put(course)
    }

    fun delete(course: Course) {
        unindex(course)
        courses.remove(course.name)
        file(course).delete()
    }

    /** Re-indexes [course] after [change] (regions or the enabled flag may change). */
    fun update(course: Course, change: (Course) -> Unit) {
        unindex(course)
        change(course)
        if (course.enabled) indexAll(course)
    }

    fun file(course: Course) = File(folder, "${course.name}.yml")

    fun save(course: Course) {
        val yaml = YamlConfiguration()
        course.save(yaml)
        yaml.save(file(course))
    }

    /** Serializes now (main thread) and writes later (async), so a periodic save does not stall the server. */
    fun snapshot(): List<Pair<File, String>> = courses.values.map { course ->
        val yaml = YamlConfiguration()
        course.save(yaml)
        file(course) to yaml.saveToString()
    }

    fun saveAll() = courses.values.forEach { runCatching { save(it) }.onFailure { e -> plugin.logger.log(Level.WARNING, "コース ${it.name} を保存できませんでした", e) } }

    /** The region of the given kind that contains [l], if any. */
    fun regionAt(l: Location, kind: CourseRegion.Kind): CourseRegion? =
        index[l.world.name]?.get(BlockRegion.chunkKey(l))?.firstOrNull { it.kind == kind && l in it.region }

    private fun put(course: Course) {
        courses[course.name] = course
        if (course.enabled) indexAll(course)
    }

    private fun indexAll(course: Course) = course.regions.forEach { index(it) }

    fun index(r: CourseRegion) {
        val chunks = index.getOrPut(r.region.world) { HashMap() }
        r.region.chunkKeys().forEach { chunks.getOrPut(it) { ArrayList() } += r }
    }

    fun unindex(r: CourseRegion) {
        val chunks = index[r.region.world] ?: return
        r.region.chunkKeys().forEach { key -> chunks[key]?.let { list -> list.removeIf { it === r }; if (list.isEmpty()) chunks.remove(key) } }
    }

    private fun unindex(course: Course) = course.regions.forEach { unindex(it) }
}
