package net.azisaba.jg.plugin.parkour

import org.bukkit.Material
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.random.Random

/** Block colours of a course. */
enum class Theme(val steps: List<Material>, val top: Material, val body: Material) {
    GRASS(listOf(Material.OAK_PLANKS, Material.MOSS_BLOCK, Material.BIRCH_PLANKS), Material.GRASS_BLOCK, Material.DIRT),
    DESERT(listOf(Material.SANDSTONE, Material.CUT_SANDSTONE, Material.ORANGE_TERRACOTTA), Material.SMOOTH_SANDSTONE, Material.SANDSTONE),
    SNOW(listOf(Material.SNOW_BLOCK, Material.PACKED_ICE, Material.SPRUCE_PLANKS), Material.SNOW_BLOCK, Material.PACKED_ICE),
    OCEAN(listOf(Material.PRISMARINE, Material.PRISMARINE_BRICKS, Material.DARK_PRISMARINE), Material.PRISMARINE_BRICKS, Material.PRISMARINE),
    CRIMSON(listOf(Material.CRIMSON_PLANKS, Material.NETHER_BRICKS, Material.RED_NETHER_BRICKS), Material.CRIMSON_NYLIUM, Material.NETHERRACK),
    END(listOf(Material.END_STONE_BRICKS, Material.PURPUR_BLOCK, Material.OBSIDIAN), Material.END_STONE_BRICKS, Material.END_STONE),
    MUSHROOM(listOf(Material.RED_MUSHROOM_BLOCK, Material.BROWN_MUSHROOM_BLOCK, Material.MUSHROOM_STEM), Material.MYCELIUM, Material.DIRT),
    CANDY(listOf(Material.PINK_CONCRETE, Material.WHITE_CONCRETE, Material.LIGHT_BLUE_CONCRETE), Material.PINK_WOOL, Material.WHITE_WOOL),
    STONE(listOf(Material.STONE_BRICKS, Material.POLISHED_ANDESITE, Material.SMOOTH_STONE), Material.STONE_BRICKS, Material.STONE),
    CITY(listOf(Material.QUARTZ_BLOCK, Material.GRAY_CONCRETE, Material.CYAN_CONCRETE), Material.SMOOTH_QUARTZ, Material.QUARTZ_BLOCK),
}

/** What to generate. The same spec always gives the same course. */
class CourseSpec(
    val name: String,
    val category: CourseCategory,
    val style: Style,
    /** 1 (anybody) to 13 (close to what is possible at all). */
    val level: Int,
    val jumps: Int,
    val theme: Theme,
    val description: String,
    val seed: Long = name.hashCode().toLong(),
    /** For [Style.DRILL]: blocks forwards and upwards of every jump. */
    val drill: Pair<Int, Int> = 3 to 0,
) {
    enum class Style { LINE, SPIRAL, DRILL }

    /** Coins for the first and for later clears. */
    val rewards: IntArray get() = (level * 20 + jumps).let { intArrayOf(it * 5, it) }
}

data class Cell(val x: Int, val y: Int, val z: Int)

/** Something to stand on: [half] blocks to each side of the middle. */
data class Stand(val x: Int, val y: Int, val z: Int, val half: Int = 0, val shape: Shape = Shape.BLOCK) {
    enum class Shape { BLOCK, SLAB, BARS }

    /** Height of the surface. */
    val surface: Double get() = if (shape == Shape.SLAB) y + 0.5 else y + 1.0
    private val reach: Double get() = if (shape == Shape.BARS) 0.0625 else half + 0.5

    /** Distance from edge to edge. */
    fun gapTo(o: Stand): Double = hypot(maxOf(0.0, abs(x - o.x) - reach - o.reach), maxOf(0.0, abs(z - o.z) - reach - o.reach))
}

/** A finished course, relative to its lane: blocks and the regions the game watches. */
class CoursePlan(val stands: List<Stand>, val blocks: Map<Cell, Material>, val slabs: Set<Cell>, val start: Box, val checks: List<Box>, val yaw: Float) {
    data class Box(val x1: Int, val y1: Int, val z1: Int, val x2: Int, val y2: Int, val z2: Int)

    val finish: Box get() = above(stands.last())
    val lowest: Int = blocks.keys.minOf { it.y }

    companion object {
        fun above(s: Stand) = Box(s.x - s.half, s.y + 1, s.z - s.half, s.x + s.half, s.y + 3, s.z + s.half)
    }
}

/**
 * Makes courses out of nothing. Every jump is checked against what a sprinting player can reach, so
 * a course can always be finished; the level decides how close to that limit it gets.
 */
object CourseGenerator {
    /** Raise when plans change, so that records of the old courses are dropped. */
    const val VERSION = 1
    const val BASE = 64
    private const val CHECK_EVERY = 12

    /** The widest gap that can be jumped, by how much higher the target is; null when too high. */
    fun limit(rise: Double): Double? = when {
        rise > 1.0 -> null
        rise > 0.5 -> 3.0
        rise > 0.0 -> 3.4
        rise > -1.0 -> 4.0
        rise > -2.0 -> 4.6
        else -> 5.0
    }

    fun possible(a: Stand, b: Stand): Boolean = limit(b.surface - a.surface)?.let { a.gapTo(b) <= it } == true

    fun plan(spec: CourseSpec): CoursePlan {
        for (attempt in 0..200) walk(spec, Random(spec.seed * 1000 + attempt))?.let { return dress(spec, it, Random(spec.seed)) }
        error("cannot generate ${spec.name}")
    }

    /** One jump after the other; out of a dead end, a few are taken back. */
    private fun walk(spec: CourseSpec, random: Random): List<Stand>? {
        val stands = arrayListOf(if (spec.style == CourseSpec.Style.SPIRAL) Stand(0, BASE, -9, 2) else Stand(0, BASE, 0, 2))
        val every = if (spec.style == CourseSpec.Style.DRILL) 4 else CHECK_EVERY
        var patience = 60
        while (stands.size <= spec.jumps) {
            val i = stands.size
            val wide = i == spec.jumps || i % every == 0
            val next = (1..600).firstNotNullOfOrNull { candidate(spec, stands.last(), wide, random).takeIf { fits(spec, stands, it) } }
            if (next != null) {
                stands += next
                continue
            }
            if (--patience == 0) return null
            repeat(minOf(random.nextInt(1, 6), stands.size - 1)) { stands.removeLast() }
        }
        return stands
    }

    private fun candidate(spec: CourseSpec, from: Stand, wide: Boolean, random: Random): Stand {
        val half = if (wide) 1 else 0
        val shape = when {
            wide || spec.style == CourseSpec.Style.DRILL -> Stand.Shape.BLOCK
            random.nextInt(100) < 12 -> Stand.Shape.SLAB
            spec.level >= 7 && random.nextInt(100) < spec.level * 2 -> Stand.Shape.BARS
            else -> Stand.Shape.BLOCK
        }
        if (spec.style == CourseSpec.Style.DRILL) return Stand(from.x, from.y + spec.drill.second, from.z + from.half + half + spec.drill.first + 1, half)
        if (spec.style == CourseSpec.Style.LINE) {
            val rise = listOf(-1, 0, 0, 1, 1).random(random)
            return Stand(from.x + random.nextInt(-4, 5), from.y + rise, from.z + from.half + half + random.nextInt(1, 7), half, shape)
        }
        return Stand(from.x + random.nextInt(-8, 9), from.y + listOf(0, 1, 1).random(random), from.z + random.nextInt(-8, 9), half, shape)
    }

    private fun fits(spec: CourseSpec, stands: List<Stand>, next: Stand): Boolean {
        val from = stands.last()
        if (!possible(from, next)) return false
        if (spec.style == CourseSpec.Style.DRILL) return true
        val share = from.gapTo(next) / limit(next.surface - from.surface)!!
        // neither trivial nor harder than the level
        if (share !in minOf(0.62, 0.28 + spec.level * 0.03)..minOf(0.97, 0.5 + spec.level * 0.04)) return false
        if (spec.style == CourseSpec.Style.LINE) {
            if (abs(next.x) > 10 || next.y !in BASE - 12..BASE + 40) return false
        } else {
            if (hypot(next.x.toDouble(), next.z.toDouble()) !in 6.5..10.5) return false
            val turn = Math.floorMod(Math.toDegrees(atan2(next.z.toDouble(), next.x.toDouble()) - atan2(from.z.toDouble(), from.x.toDouble())).toInt(), 360)
            if (turn !in 8..75) return false
        }
        // room for the head above everything passed before
        return stands.dropLast(1).none { s ->
            abs(s.x - next.x) <= s.half + next.half + 2 && abs(s.z - next.z) <= s.half + next.half + 2 && abs(s.y - next.y) < 6
        }
    }

    private fun dress(spec: CourseSpec, stands: List<Stand>, random: Random): CoursePlan {
        val blocks = HashMap<Cell, Material>()
        val slabs = HashSet<Cell>()
        val theme = spec.theme
        fun square(s: Stand, y: Int, half: Int, m: Material) {
            for (x in s.x - half..s.x + half) for (z in s.z - half..s.z + half) blocks[Cell(x, y, z)] = m
        }
        if (spec.style == CourseSpec.Style.SPIRAL) for (y in BASE - 4..stands.maxOf { it.y } + 3) for (x in -2..2) for (z in -2..2) {
            if (abs(x) + abs(z) < 4) blocks[Cell(x, y, z)] = if (y % 8 == 0) Material.SEA_LANTERN else theme.body
        }
        stands.forEachIndexed { i, s ->
            if (s.half > 0) {
                // small floating islands
                square(s, s.y, s.half, if (i == stands.lastIndex) Material.GOLD_BLOCK else theme.top)
                square(s, s.y - 1, s.half - 1, theme.body)
                if (i in 1 until stands.lastIndex) blocks[Cell(s.x, s.y, s.z)] = Material.EMERALD_BLOCK
                return@forEachIndexed
            }
            val cell = Cell(s.x, s.y, s.z)
            when (s.shape) {
                Stand.Shape.BLOCK -> blocks[cell] = theme.steps.random(random)
                Stand.Shape.BARS -> blocks[cell] = Material.IRON_BARS
                Stand.Shape.SLAB -> {
                    blocks[cell] = Material.SMOOTH_STONE_SLAB
                    slabs += cell
                }
            }
        }
        val first = stands.first()
        // the row of the first island one leaves it over
        val spiral = spec.style == CourseSpec.Style.SPIRAL
        val line = if (spiral) CoursePlan.Box(first.x + 2, first.y + 1, first.z - 2, first.x + 2, first.y + 3, first.z + 2)
        else CoursePlan.Box(first.x - 2, first.y + 1, first.z + 2, first.x + 2, first.y + 3, first.z + 2)
        for (x in line.x1..line.x2) for (z in line.z1..line.z2) blocks[Cell(x, first.y, z)] = Material.REDSTONE_BLOCK
        val checks = stands.subList(1, stands.lastIndex).filter { it.half > 0 }.map { CoursePlan.above(it) }
        return CoursePlan(stands, blocks, slabs, line, checks, if (spiral) -90f else 0f)
    }

    // ---------------------------------------------------------------- the courses of a fresh server

    /** Always there, the same on every server. */
    fun standard(): List<CourseSpec> = buildList {
        for (n in 1..13) add(
            CourseSpec(
                "${rankColor(n)}Update$n", CourseCategory.UPDATE, if (n % 3 == 0) CourseSpec.Style.SPIRAL else CourseSpec.Style.LINE, n, 14 + n * 3,
                Theme.entries[(n - 1) % Theme.entries.size], "§7Updateランク${n}への昇格コース",
            ),
        )
        for (n in 1..10) add(
            CourseSpec(
                "${rankColor(n)}Extend$n", CourseCategory.EXTEND, if (n % 3 == 0) CourseSpec.Style.LINE else CourseSpec.Style.SPIRAL, minOf(13, n + 3), 30 + n * 5,
                Theme.entries[(n + 4) % Theme.entries.size], "§7Extendランク${n}への昇格コース。長くて難しい",
            ),
        )
        listOf(
            Triple("§aGrassland", Theme.GRASS, "草原"), Triple("§eDesert", Theme.DESERT, "砂漠"), Triple("§fSnowfield", Theme.SNOW, "雪原"), Triple("§9Ocean", Theme.OCEAN, "海"),
            Triple("§dMushroom", Theme.MUSHROOM, "きのこ島"), Triple("§cCrimson", Theme.CRIMSON, "ネザー"), Triple("§5EndIsles", Theme.END, "エンド"), Triple("§bCandy", Theme.CANDY, "お菓子の国"),
        ).forEachIndexed { i, (name, theme, text) -> add(CourseSpec(name, CourseCategory.BIOME, if (i % 2 == 0) CourseSpec.Style.LINE else CourseSpec.Style.SPIRAL, 2 + i, 36, theme, "§7$text")) }
        listOf(
            Triple("§aBeginner", 1, 12) to "はじめての人はここから", Triple("§eEasy", 3, 24) to "少し慣れてきたら", Triple("§6Medium", 6, 32) to "ふつう",
            Triple("§cHard", 9, 36) to "自信のある人へ", Triple("§4Expert", 12, 40) to "ほぼ限界のジャンプばかり", Triple("§bMarathon", 4, 110) to "とにかく長い",
        ).forEach { (c, text) -> add(CourseSpec(c.first, CourseCategory.NORMAL, CourseSpec.Style.LINE, c.second, c.third, Theme.STONE, "§7$text")) }
        listOf(
            "§aGap2" to (2 to 0), "§eGap3" to (3 to 0), "§aGap2Up" to (2 to 1), "§6Gap3Up" to (3 to 1), "§cGap4" to (4 to 0), "§bGap4Down" to (4 to -1),
        ).forEachIndexed { i, (name, jump) ->
            val (gap, rise) = jump
            add(CourseSpec(name, CourseCategory.SEGMENT, CourseSpec.Style.DRILL, 1 + i, 12, Theme.CITY, "§7${gap}マス${if (rise > 0) "・1段上" else if (rise < 0) "・1段下" else ""}のジャンプ練習", drill = jump))
        }
    }

    /** Three new ones every day. */
    fun daily(day: LocalDate): List<CourseSpec> {
        val random = Random(day.toEpochDay())
        val date = "%04d%02d%02d".format(day.year, day.monthValue, day.dayOfMonth)
        return listOf(Triple("Easy", 2, 24), Triple("Normal", 6, 32), Triple("Hard", 10, 38)).mapIndexed { i, (kind, level, jumps) ->
            CourseSpec(
                "§6Daily$date-${i + 1}$kind", CourseCategory.NORMAL, CourseSpec.Style.entries[random.nextInt(2)], level, jumps, Theme.entries.random(random),
                "§e${day.monthValue}月${day.dayOfMonth}日の日替わりコース。§7明日には新しくなります",
            )
        }
    }
}
