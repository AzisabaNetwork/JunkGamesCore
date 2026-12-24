package net.azisaba.jg.plugin.parkour

import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.GameRules
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.WorldCreator
import org.bukkit.block.data.MultipleFacing
import org.bukkit.entity.Display
import org.bukkit.entity.TextDisplay
import org.bukkit.generator.ChunkGenerator
import java.nio.file.Files
import java.time.LocalDate
import java.util.Random

/**
 * The world and the courses nobody has to build: made anew at every start from fixed seeds, so there
 * is nothing to install, back up or repair. Only records and settings are kept (in `Parkours/`).
 *
 * The courses stand side by side in lanes; a lane is filled with blocks when somebody first goes there.
 * On servers with hand-made courses only the daily ones are added.
 */
class GeneratedCourses(private val game: ParkourGame) {
    lateinit var world: World
        private set
    private class Lane(val course: Course, val plan: CoursePlan, val x: Int) {
        var built = false
    }

    private val lanes = HashMap<Int, Lane>()
    private var day: LocalDate = LocalDate.now()

    val lobby: Location get() = Location(world, -WIDTH + 0.5, 65.0, 0.5)

    /** On enable, after the course files were read and before players are. */
    fun setup() {
        val key = NamespacedKey(game, "generated")
        world = Bukkit.getWorld(key) ?: run {
            // our own namespace: nothing but this world lives here
            val old = Bukkit.getWorlds().first().worldPath.toAbsolutePath().normalize().parent.resolveSibling(key.namespace).resolve(key.key)
            if (Files.exists(old)) Files.walk(old).use { s -> s.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
            WorldCreator(key).generator(Empty).generateStructures(false).createWorld() ?: error("アスレのワールドを作れませんでした")
        }
        world.time = 6000
        for (rule in listOf(GameRules.ADVANCE_TIME, GameRules.ADVANCE_WEATHER, GameRules.SPAWN_MOBS)) world.setGameRule(rule, false)
        game.addWorld(world)
        buildLobby()

        val handMade = game.courses.all.any { !it.generated }
        val specs = if (handMade || !game.config.getBoolean("generated-courses", true)) emptyList() else CourseGenerator.standard()
        specs.forEachIndexed { i, spec -> add(spec, i) }
        addDaily()
        // courses of past days, or of an older generator
        game.courses.all.filter { c -> c.generated && lanes.values.none { it.course === c } }.forEach { game.courses.delete(it) }
        game.logger.info("自動生成のコースを ${lanes.size} 個用意しました")
        game.server.scheduler.runTaskTimer(game, Runnable { if (LocalDate.now() != day) nextDay() }, 1200, 1200)
    }

    private fun addDaily() {
        day = LocalDate.now()
        if (game.config.getBoolean("daily-courses", true)) CourseGenerator.daily(day).forEachIndexed { i, spec -> add(spec, DAILY + i) }
    }

    private fun add(spec: CourseSpec, slot: Int) {
        val before = game.courses[spec.name]
        if (before != null && !before.generated) return // somebody's own course of that name
        val plan = runCatching { CourseGenerator.plan(spec) }.getOrElse { return game.logger.warning("${spec.name} を生成できませんでした: ${it.message}") }
        val x = slot * WIDTH
        fun box(b: CoursePlan.Box) = BlockRegion.of(world.name, b.x1 + x, b.y1, b.z1, b.x2 + x, b.y2, b.z2)
        val course = Course(spec.name).apply {
            generated = true
            enabled = before?.enabled ?: true
            category = spec.category
            description = spec.description
            rewards = before?.rewards ?: spec.rewards
            timeAttack = true
            borderColor = Rgb(255, 200, 60)
            region = BlockRegion.of(
                world.name, plan.blocks.keys.minOf { it.x } + x, plan.lowest, plan.blocks.keys.minOf { it.z },
                plan.blocks.keys.maxOf { it.x } + x, plan.blocks.keys.maxOf { it.y } + 4, plan.blocks.keys.maxOf { it.z },
            )
            val first = plan.stands.first()
            spawn = if (plan.yaw == 0f) Pos(world.name, first.x + x + 0.5, first.y + 1.0, first.z - 1.0, plan.yaw) else Pos(world.name, first.x + x - 1.0, first.y + 1.0, first.z + 0.5, plan.yaw)
            startLine = newRegion(CourseRegion.Kind.START, box(plan.start))
            finishLine = newRegion(CourseRegion.Kind.FINISH, box(plan.finish))
            plan.checks.forEach { checkAreas += mutableListOf(newRegion(CourseRegion.Kind.CHECK, box(it))) }
            before?.let { records += it.records }
        }
        game.courses.replace(course)
        lanes[slot] = Lane(course, plan, x)
    }

    private fun laneAt(l: Location): Lane? = if (l.world == world) lanes[Math.floorDiv(l.blockX + WIDTH / 2, WIDTH)] else null

    /** Puts the blocks of the course at [l] into the world, the first time. */
    fun prepare(l: Location) {
        val lane = laneAt(l)?.takeIf { !it.built } ?: return
        lane.built = true
        for ((c, m) in lane.plan.blocks) {
            val block = world.getBlockAt(c.x + lane.x, c.y, c.z)
            block.setType(m, false)
            // bars stand alone: a thin post
            (block.blockData as? MultipleFacing)?.let { data ->
                data.allowedFaces.forEach { data.setFace(it, false) }
                block.setBlockData(data, false)
            }
        }
        text(Location(world, lane.course.spawn.x, lane.course.spawn.y + 3.2, lane.course.spawn.z), "${lane.course.name}\n§7赤い線を越えるとスタート")
    }

    /** Whether somebody at [l] has fallen off. */
    fun fallen(l: Location): Boolean {
        if (l.world != world) return false
        return l.y < (laneAt(l)?.plan?.lowest ?: CourseGenerator.BASE) - 6
    }

    private fun nextDay() {
        for (slot in lanes.keys.filter { it >= DAILY }) {
            val lane = lanes.remove(slot)!!
            for (user in game.users.loaded) {
                if (user.currentCourse !== lane.course) continue
                game.exitCourse(user)
                user.player?.takeIf { it.world == world }?.let { p ->
                    p.teleport(lobby)
                    p.chat("§e日付が変わったので、日替わりコースが新しくなりました！", "§eA new day: the daily courses have changed!")
                }
            }
            if (lane.built) {
                lane.plan.blocks.keys.forEach { world.getBlockAt(it.x + lane.x, it.y, it.z).setType(Material.AIR, false) }
                world.getNearbyEntitiesByType(TextDisplay::class.java, lane.course.spawn.toLocation()!!, 6.0).forEach { it.remove() }
            }
            game.courses.delete(lane.course)
        }
        addDaily()
    }

    private fun buildLobby() {
        val cx = -WIDTH
        for (x in -7..7) for (z in -7..7) {
            val d = x * x + z * z
            if (d > 56) continue
            world.getBlockAt(cx + x, 64, z).setType(if (d > 42) Material.SEA_LANTERN else if ((x + z) % 2 == 0) Material.SMOOTH_QUARTZ else Material.LIGHT_BLUE_CONCRETE, false)
            world.getBlockAt(cx + x, 63, z).setType(Material.QUARTZ_BLOCK, false)
        }
        if (world.getNearbyEntitiesByType(TextDisplay::class.java, lobby, 12.0).isEmpty()) {
            text(lobby.add(0.0, 2.6, 5.0), "§b§lParkour\n§fホットバーの5番「アスレ一覧」でコースを選ぼう\n§7毎日0時に日替わりコースが新しくなります")
        }
    }

    private fun text(l: Location, text: String) {
        world.spawn(l, TextDisplay::class.java) {
            it.text(legacy(text))
            it.billboard = Display.Billboard.CENTER
            it.backgroundColor = Color.fromARGB(90, 0, 0, 0)
        }
    }

    private object Empty : ChunkGenerator() {
        override fun getFixedSpawnLocation(world: World, random: Random) = Location(world, -WIDTH + 0.5, 65.0, 0.5)
    }

    private companion object {
        /** Distance between the courses. */
        const val WIDTH = 64

        /** The first lane of the daily courses. */
        const val DAILY = 100
    }
}
