package net.azisaba.jg.plugin.arcade.games

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import net.azisaba.jg.plugin.arcade.Gamer
import net.azisaba.jg.plugin.arcade.Match
import net.azisaba.jg.plugin.arcade.MatchContext
import net.azisaba.jg.plugin.arcade.Prop
import net.azisaba.jg.plugin.arcade.Stage
import net.azisaba.jg.plugin.arcade.circle
import net.azisaba.jg.plugin.arcade.item
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.attribute.Attribute
import org.bukkit.enchantments.Enchantment
import org.bukkit.entity.Boat
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Minecart
import org.bukkit.entity.Player
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Vector
import org.joml.Matrix4f

/**
 * Games with a goal: falling sends players back to their checkpoint; the first [places] to arrive
 * get points and the match ends once they are in (or everyone is).
 */
abstract class RaceGame(c: MatchContext, private val places: Int = 3) : Match(c) {
    protected val checkpoint = HashMap<Gamer, Location>()
    protected val goals = LinkedHashSet<Gamer>()

    init {
        freeze = 3
        respawns = true
    }

    protected fun goal(g: Gamer) {
        if (!goals.add(g)) return
        g.score = 1000 - goals.size
        submit(g, playedMillis)
        tell("<gold>${goals.size}位</gold> <yellow>${g.name}</yellow> <gray>がゴールしました! (${"%.2f".format((ticks - freeze * 20) / 20.0)}秒)")
        firework(g.player.location, org.bukkit.Color.LIME)
        g.player.gameMode = GameMode.SPECTATOR
        if (goals.size >= minOf(places, gamers.size)) finish(listOf(goals.first()))
    }

    override fun onLeave(g: Gamer) {
        goals -= g
        if (goals.isNotEmpty() && goals.size >= gamers.size) finish(listOf(goals.first()))
    }

    override fun onDeath(g: Gamer, killer: Gamer?) {
        if (g in goals) {
            g.player.teleport(spectate)
            return
        }
        val p = g.player
        p.leaveVehicle()
        p.fallDistance = 0f
        p.fireTicks = 0
        p.health = 20.0
        p.velocity = Vector()
        p.teleport(checkpoint[g] ?: spawn(g, 0, 1))
    }

    /** Not there in time: whoever got farthest. */
    protected abstract fun progress(g: Gamer): Double

    override fun onTimeUp() {
        if (goals.isNotEmpty()) return finish(listOf(goals.first()))
        finish(listOfNotNull(gamers.values.maxByOrNull { progress(it) }))
    }

    override fun standing(g: Gamer) = if (g in goals) 1e9 - goals.indexOf(g) else progress(g)

    protected fun order() = gamers.values.sortedWith(compareBy<Gamer> { goals.indexOf(it).let { i -> if (i < 0) 999 else i } }.thenByDescending { progress(it) })

    override fun sidebar(g: Gamer) = order().take(10).mapIndexed { i, r -> "<yellow>${i + 1}. <white>${r.name}${if (r in goals) " <green>✔" else ""}" }
}

/** A random jump course over the void, the same for everyone. */
class ParkourRace(c: MatchContext) : RaceGame(c) {
    private val steps = ArrayList<Triple<Int, Int, Int>>()

    override fun build() {
        build.fill(-5, 64, -4, 5, 64, 3, Material.QUARTZ_BLOCK)
        var x = 0
        var y = 64
        var z = 3
        val palette = listOf(Material.LIME_CONCRETE, Material.YELLOW_CONCRETE, Material.ORANGE_CONCRETE, Material.RED_CONCRETE)
        for (i in 1..80) {
            val level = i / 20
            val up = if (Random.nextInt(3) == 0 && y < 100) 1 else if (Random.nextInt(6) == 0) -1 else 0
            val gap = Random.nextInt(2, minOf(5, 4 + level)) + (if (up < 0) 1 else 0) - (if (up > 0 && level > 0) 1 else 0)
            y += up
            z += maxOf(2, gap)
            x = (x + Random.nextInt(-1, 2)).coerceIn(-12, 12)
            if (i % 20 == 0) {
                build.fill(x - 2, y, z, x + 2, y, z + 3, Material.GOLD_BLOCK)
                steps += Triple(x, y, z + 1)
                z += 3
            } else {
                build.set(x, y, z, palette[minOf(3, level)])
                if (level == 0) build.set(x + 1, y, z, palette[0])
            }
        }
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = at(index % 9 - 3.5, 65.0, -2.5)

    override fun onTick() {
        val lowest = 60.0
        active.filter { it !in goals && it.player.y < lowest }.forEach { kill(it, silent = true) }
    }

    override fun onMove(g: Gamer, from: Location, to: Location) {
        if (g in goals) return
        val i = steps.indexOfFirst { (x, y, z) -> abs(to.blockX - x) <= 2 && abs(to.blockY - y - 1) <= 1 && abs(to.blockZ - z) <= 2 }
        if (i < 0) return
        val (x, y, z) = steps[i]
        if ((checkpoint[g]?.z ?: 0.0) >= z) return
        checkpoint[g] = at(x + 0.5, y + 1.0, z + 0.5)
        if (i == steps.lastIndex) goal(g)
        else {
            tell("<yellow>${g.name}</yellow> <gray>がチェックポイント${i + 1}に到達")
            g.player.playSound(to, Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.5f)
        }
    }

    override fun progress(g: Gamer) = maxOf(g.player.z, checkpoint[g]?.z ?: 0.0)
}

/** Fall through floors with holes into the water. */
class Dropper(c: MatchContext) : RaceGame(c) {
    private val top = 300

    init {
        fallDamage = true
        voidY = -60.0
    }

    override val spectate get() = at(0.5, top + 2.0, 0.5)

    /** How far a walking player gets sideways between two heights when falling from [start], after a moment to look. */
    private fun drift(start: Double, from: Double, to: Double): Double {
        var y = start
        var fall = 0.0
        var speed = 0.0
        var way = 0.0
        var look = 6
        while (y > to) {
            fall = (fall + GRAVITY) * 0.98
            y -= fall
            if (y > from || look-- > 0) continue
            speed = speed * 0.91 + 0.0196
            way += speed
        }
        return way
    }

    /** Falling slowly enough to steer. */
    override fun kit(p: Player, g: Gamer) {
        p.getAttribute(Attribute.GRAVITY)!!.baseValue = GRAVITY
    }

    // the waiting room is in the way at y=200, so the shaft stands beside it
    private val cx = 60

    override fun build() {
        build.disc(cx, 0, 0, 10, Material.GLASS)
        build.disc(cx, 1, 0, 9, Material.WATER)
        build.disc(cx, 2, 0, 9, Material.WATER)
        build.disc(cx, 3, 0, 9, Material.WATER)
        build.ring(cx, 0, 0, 10, 6, Material.PRISMARINE_BRICKS)
        val mats = listOf(Material.RED_CONCRETE, Material.ORANGE_CONCRETE, Material.YELLOW_CONCRETE, Material.LIME_CONCRETE, Material.LIGHT_BLUE_CONCRETE, Material.PURPLE_CONCRETE)
        var x = 0.0
        var z = 0.0
        var hole = 3.0
        for ((i, y) in (262 downTo 30 step 29).withIndex()) {
            // lower floors have smaller holes
            val next = if (y < 100) 3.0 else if (y < 180) 3.5 else 4.0
            // not farther than one can steer from anywhere near the last hole, and all of it inside of the shaft
            val reach = drift(top + 1.0, if (i == 0) top + 1.0 else y + 29.0, y + 1.0) + next - hole / 2 - 0.3
            val inside = 9.0 - next
            var nx: Double
            var nz: Double
            do {
                val a = Random.nextDouble(PI * 2)
                val d = reach * Random.nextDouble(0.3, 1.0)
                nx = x + cos(a) * d
                nz = z + sin(a) * d
            } while (hypot(nx, nz) > inside)
            x = nx
            z = nz
            hole = next
            build.disc(cx, y, 0, 10) { bx, bz -> mats[i % mats.size].takeIf { hypot(bx - cx - x, bz - z) > hole + 0.5 } }
        }
        for (y in 6..top + 4 step 6) build.ring(cx, y, 0, 10, 1, Material.SEA_LANTERN)
        build.disc(cx, top, 0, 9) { x, z -> Material.SMOOTH_QUARTZ.takeIf { hypot((x - cx).toDouble(), z.toDouble()) > 3 } }
        build.ring(cx, top + 1, 0, 10, 4, Material.GLASS)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, cx + 0.5, top + 1.0, 0.5, 6.5, 12)[index % 12]

    override fun onDamage(g: Gamer, e: EntityDamageEvent) {
        if (e.cause != EntityDamageEvent.DamageCause.FALL) return
        e.isCancelled = true
        if (g.player.location.blockY < top) kill(g, silent = true)
    }

    override fun onTick() {
        for (g in active) if (g !in goals && g.player.y < 5 && g.player.isInWater) goal(g)
    }

    override fun progress(g: Gamer) = -g.player.y

    private companion object {
        const val GRAVITY = 0.025
    }
}

/** Fly through rings; rockets are refilled by them. */
class ElytraRings(c: MatchContext) : RaceGame(c) {
    private val rings = ArrayList<Location>()
    private val next = HashMap<Gamer, Int>()

    init {
        voidY = 20.0
    }

    override fun build() {
        build.fill(-6, 160, -4, 6, 160, 4, Material.QUARTZ_BLOCK)
        var x = 0.0
        var y = 150.0
        var z = 40.0
        repeat(12) { i ->
            rings += at(x + 0.5, y, z + 0.5)
            val r = 6
            for (dx in -r..r) for (dy in -r..r) {
                if (dx * dx + dy * dy in (r - 1) * (r - 1) + 1..r * r + 2) build.set(x.toInt() + dx, y.toInt() + dy, z.toInt(), if (i == 11) Material.GOLD_BLOCK else Material.SEA_LANTERN)
            }
            x += Random.nextInt(-24, 25)
            y = (y + Random.nextInt(-14, 9)).coerceIn(70.0, 170.0)
            z += Random.nextInt(38, 55)
        }
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = at(index % 11 - 4.5, 161.0, 0.5)

    override fun kit(p: Player, g: Gamer) {
        p.inventory.setChestplate(item(Material.ELYTRA))
        p.inventory.addItem(item(Material.FIREWORK_ROCKET, "<yellow>ブースト", 8))
    }

    override fun onTick() {
        for (g in active) {
            if (g in goals) continue
            val i = next[g] ?: 0
            val ring = rings[i]
            val l = g.player.location
            if (ticks % 10 == 0) g.player.spawnParticle(Particle.END_ROD, ring, 12, 2.0, 2.0, 0.1, 0.02)
            if (abs(l.z - ring.z) > 2.5 || hypot(l.x - ring.x, l.y - ring.y) > 6.5) continue
            next[g] = i + 1
            checkpoint[g] = ring.clone().add(0.0, -5.0, 0.0)
            g.player.playSound(l, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 0.8f + i * 0.08f)
            g.player.inventory.addItem(item(Material.FIREWORK_ROCKET, "<yellow>ブースト", 2))
            if (i == rings.lastIndex) goal(g)
        }
    }

    override fun onDeath(g: Gamer, killer: Gamer?) {
        super.onDeath(g, killer)
        g.player.inventory.clear()
        kit(g.player, g)
    }

    override fun progress(g: Gamer) = (next[g] ?: 0) * 1000.0 + g.player.z
    override fun sidebar(g: Gamer) = order().take(10).map { "<white>${it.name} <yellow>${next[it] ?: 0}/${rings.size}" }
}

/** Three laps on ice in a boat. */
class BoatRace(c: MatchContext) : RaceGame(c) {
    private val lap = HashMap<Gamer, Int>()
    private val sector = HashMap<Gamer, Int>()
    private val laps = 3

    /** The track: a wobbly loop. */
    private val phase = Random.nextDouble(PI * 2)
    private fun point(a: Double): Pair<Double, Double> {
        val r = 48 + 9 * sin(a * 3 + phase) + 4 * sin(a * 5)
        return cos(a) * r to sin(a) * r * 0.8
    }

    override fun build() {
        val ice = HashSet<Pair<Int, Int>>()
        for (i in 0 until 1200) {
            val (x, z) = point(PI * 2 * i / 1200)
            for (dx in -5..5) for (dz in -5..5) if (dx * dx + dz * dz <= 25) ice += (x + dx).toInt() to (z + dz).toInt()
        }
        for ((x, z) in ice) {
            build.set(x, 63, z, Material.STONE)
            build.set(x, 64, z, Material.PACKED_ICE)
            for ((dx, dz) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
                if (x + dx to z + dz in ice) continue
                build.set(x + dx, 64, z + dz, Material.SNOW_BLOCK)
                build.set(x + dx, 65, z + dz, if ((x + z) % 2 == 0) Material.RED_CONCRETE else Material.WHITE_CONCRETE)
            }
        }
        val (sx, sz) = point(0.0)
        for (dx in -5..5) if (sx.toInt() + dx to sz.toInt() in ice) build.set(sx.toInt() + dx, 64, sz.toInt(), if (dx % 2 == 0) Material.BLUE_ICE else Material.BLACK_CONCRETE)
    }

    override fun spawn(g: Gamer, index: Int, total: Int): Location {
        val (x, z) = point(-0.06 - 0.05 * (index / 3))
        return at(x + (index % 3 - 1) * 3, 65.2, z, 0f)
    }

    private fun board(g: Gamer) {
        val p = g.player
        val boat = world.spawnEntity(p.location, EntityType.OAK_BOAT) as Boat
        boat.addPassenger(p)
    }

    override fun onStart() = active.forEach { board(it) }

    override fun onEntityDamage(target: Entity, attacker: Gamer?, e: EntityDamageEvent) {
        e.isCancelled = true
    }

    override fun onTick() {
        for (g in active) {
            if (g in goals) continue
            val p = g.player
            val v = p.vehicle
            if (v == null) {
                if (ticks % 20 == 0) board(g)
                continue
            }
            // eight sectors, to be passed in order
            val a = Math.floorMod((kotlin.math.atan2(p.z / 0.8, p.x) / (PI / 4)).let { kotlin.math.floor(it).toInt() }, 8)
            val last = sector[g] ?: 7
            if (a != (last + 1) % 8) continue
            sector[g] = a
            checkpoint[g] = p.location
            if (a != 0) continue
            val n = lap.merge(g, 1, Int::plus)!! - 1
            if (n == laps) goal(g).also { v.remove() }
            else if (n > 0) p.sendMessage(net.azisaba.jg.plugin.arcade.mm("<yellow>${n}周目クリア!"))
        }
    }

    override fun progress(g: Gamer) = (lap[g] ?: 0) * 8.0 + (sector[g] ?: 0)
    override fun sidebar(g: Gamer) = order().take(10).map { "<white>${it.name} <yellow>${((lap[it] ?: 1)).coerceIn(1, laps)}/${laps}周" }
}

/** だるまさんがころんだ: move while the light is red and it is back to the start. */
class RedLight(c: MatchContext) : RaceGame(c) {
    private var red = false
    private var until = 0
    private var grace = 0

    override fun build() {
        build.fill(-10, 64, -4, 10, 64, 70) { x, _, z -> if (z > 66) Material.GOLD_BLOCK else if ((x / 3 + z / 3) % 2 == 0) Material.LIME_TERRACOTTA else Material.GREEN_TERRACOTTA }
        build.walls(-11, 64, -5, 11, 68, 76, Material.GLASS)
        build.fill(-3, 65, 73, 3, 75, 73, Material.OAK_PLANKS)
        lamp(false)
    }

    /** With the pack: turns its face to the players when they have to stop. */
    private var daruma: Prop? = null

    private fun daruma(face: Boolean, over: Int) {
        // standing before the lamp, on the golden finish
        val turn = if (face) 0f else Math.PI.toFloat()
        daruma?.pose(Matrix4f().translate(0f, 2.6f, 0f).rotateY(turn).scale(5.2f), over)
    }

    private fun lamp(on: Boolean) = build.fill(-2, 70, 72, 2, 74, 72, if (on) Material.RED_CONCRETE else Material.LIME_CONCRETE)

    override fun spawn(g: Gamer, index: Int, total: Int) = at(index % 19 - 8.5, 65.0, -2.5)

    override fun onStart() {
        until = freeze * 20 + 60
        daruma = stage(at(0.5, 65.0, 71.0)).prop("daruma")
        daruma(face = false, over = 0)
    }

    override fun onTick() {
        if (ticks >= until) {
            red = !red
            until = ticks + if (red) Random.nextInt(40, 80) else Random.nextInt(25, 90)
            grace = ticks + 12
            lamp(red)
            // half a turn has no shorter way: over the side
            daruma?.pose(Matrix4f().translate(0f, 2.9f, 0f).rotateY((Math.PI / 2).toFloat()).rotateZ(if (red) 0.12f else -0.12f).scale(5.2f), 4)
            later(4) { daruma(red, 4) }
            title(if (red) "<red><bold>とまれ!" else "<green><bold>すすめ!", "", 0, 25)
            sound(if (red) Sound.BLOCK_NOTE_BLOCK_BASS else Sound.BLOCK_NOTE_BLOCK_PLING, 1f)
        }
        for (g in active) if (g !in goals && g.player.z > 67) goal(g)
        if (red && ticks > grace) {
            for (g in active) {
                if (g in goals || g.player.z < 1) continue
                val before = still[g]
                val l = g.player.location
                if (before != null && hypot(l.x - before.x, l.z - before.z) > 0.12) {
                    tell("<red>${g.name}</red> <gray>が動いた!")
                    kill(g, silent = true)
                }
                still[g] = g.player.location
            }
        } else still.clear()
    }

    private val still = HashMap<Gamer, Location>()
    override fun progress(g: Gamer) = g.player.z
}

/** One of two panes holds, the other breaks. Broken ones stay broken for those behind. */
class GlassBridge(c: MatchContext) : RaceGame(c) {
    private val rows = 16
    private val safeLeft = List(rows) { Random.nextBoolean() }

    private fun zOf(row: Int) = 4 + row * 4

    override fun build() {
        build.fill(-6, 64, -6, 6, 64, 2, Material.PINK_CONCRETE)
        for (r in 0 until rows) for (side in listOf(-3, 1)) build.fill(side, 64, zOf(r), side + 2, 64, zOf(r) + 1, Material.LIGHT_BLUE_STAINED_GLASS)
        build.fill(-6, 64, zOf(rows), 6, 64, zOf(rows) + 6, Material.GOLD_BLOCK)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = at(index % 11 - 4.5, 65.0, -3.5 + index / 11)

    override fun onTick() {
        for (g in active) {
            if (g in goals) continue
            val l = g.player.location
            if (l.z >= zOf(rows)) {
                goal(g)
                continue
            }
            val b = l.clone().subtract(0.0, 0.2, 0.0).block
            if (b.type != Material.LIGHT_BLUE_STAINED_GLASS) continue
            val row = (b.z - 4) / 4
            val left = b.x < 0
            if (left == safeLeft[row]) build.fill(if (left) -3 else 1, 64, zOf(row), if (left) -1 else 3, 64, zOf(row) + 1, Material.LIME_STAINED_GLASS)
            else {
                build.fill(if (left) -3 else 1, 64, zOf(row), if (left) -1 else 3, 64, zOf(row) + 1, Material.AIR)
                world.playSound(l, Sound.BLOCK_GLASS_BREAK, 1f, 1f)
            }
        }
    }

    override fun progress(g: Gamer) = g.player.z
}

/** A field with hidden mines and numbers like in the classic game. */
class Minefield(c: MatchContext) : RaceGame(c) {
    private val mines = HashSet<Pair<Int, Int>>()
    private val colors = listOf(
        Material.WHITE_CONCRETE, Material.LIGHT_BLUE_CONCRETE, Material.LIME_CONCRETE, Material.YELLOW_CONCRETE,
        Material.ORANGE_CONCRETE, Material.RED_CONCRETE, Material.PURPLE_CONCRETE, Material.MAGENTA_CONCRETE, Material.BLACK_CONCRETE,
    )

    override fun build() {
        build.fill(-8, 64, -5, 8, 64, -1, Material.QUARTZ_BLOCK)
        build.fill(-8, 64, 0, 8, 64, 49, Material.GRAY_CONCRETE)
        build.fill(-8, 64, 50, 8, 64, 54, Material.GOLD_BLOCK)
        build.walls(-9, 64, -6, 9, 67, 55, Material.GLASS)
        // a random walk stays free, so there always is a way
        val free = HashSet<Pair<Int, Int>>()
        var x = 0
        for (z in 0..49) {
            repeat(Random.nextInt(1, 4)) {
                free += x to z
                x = (x + Random.nextInt(-1, 2)).coerceIn(-8, 8)
            }
            free += x to z
        }
        for (px in -8..8) for (z in 0..49) if (px to z !in free && Random.nextInt(100) < 30) mines += px to z
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = at(index % 15 - 6.5, 65.0, -2.5)

    override fun onMove(g: Gamer, from: Location, to: Location) {
        if (g in goals) return
        if (to.blockZ >= 50) return goal(g)
        if (to.blockZ < 0) return
        val here = to.blockX to to.blockZ
        if (here in mines) {
            build.set(here.first, 64, here.second, Material.TNT)
            world.spawnParticle(Particle.EXPLOSION, to, 3)
            world.playSound(to, Sound.ENTITY_GENERIC_EXPLODE, 0.7f, 1f)
            return kill(g, silent = true)
        }
        val n = (-1..1).sumOf { dx -> (-1..1).count { dz -> here.first + dx to here.second + dz in mines } }
        build.set(here.first, 64, here.second, colors[n])
        g.player.sendActionBar(net.azisaba.jg.plugin.arcade.mm("<yellow>まわりの地雷: <white>$n"))
    }

    override fun progress(g: Gamer) = g.player.z
}

/** 椅子取りゲーム with minecarts: one cart fewer than players each round. */
class MusicalChairs(c: MatchContext) : Match(c) {
    private var sitting = false
    private var until = 0
    private val chairs = HashMap<Prop, Minecart>()
    private var round = 0

    override fun build() {
        build.disc(0, 64, 0, 16, Material.RED_WOOL)
        build.disc(0, 64, 0, 5, Material.WHITE_WOOL)
        build.ring(0, 65, 0, 17, 2, Material.OAK_FENCE)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, 0.5, 65.0, 0.5, 11.0, total)[index]

    private var seats: Stage? = null

    override fun onStart() = music()

    private fun music() {
        round++
        chairs.clear()
        sitting = false
        until = ticks + Random.nextInt(80, 220)
        world.getEntitiesByClass(Minecart::class.java).forEach { it.remove() }
        seats?.clear()
        title("<light_purple>♪ 音楽スタート ♪", "<gray>音楽が止まったらトロッコに座れ!", 5, 40)
    }

    override fun onTick() {
        if (!sitting) {
            if (ticks % 4 == 0) sound(Sound.BLOCK_NOTE_BLOCK_HARP, listOf(0.7f, 0.9f, 1.05f, 1.2f, 1.4f).random())
            if (ticks < until) return
            sitting = true
            until = ticks + 200
            title("<red><bold>座れ!!", "", 0, 30)
            val stage = stage(at(0.5, 65.0, 0.5)).also { seats = it }
            repeat(maxOf(1, active.size - 1)) {
                val r = Random.nextDouble(9.0)
                val a = Random.nextDouble(PI * 2)
                val cart = world.spawn(at(cos(a) * r + 0.5, 65.1, sin(a) * r + 0.5), Minecart::class.java)
                // around the cart, which has to stay there to be clicked
                val chair = stage.prop("chair", at = cart.location)
                val turn = Random.nextDouble(PI * 2).toFloat()
                chair.pose(Matrix4f().translate(0f, 3f, 0f).rotateY(turn).scale(1.2f))
                later(1) { chair.pose(Matrix4f().translate(0f, 0.6f, 0f).rotateY(turn).scale(1.2f), 4) }
                chairs[chair] = cart
            }
            return
        }
        chairs.forEach { (chair, cart) -> if (cart.isValid && cart.location.distanceSquared(chair.display.location) > 0.01) chair.move(cart.location, 2) }
        val standing = active.filter { it.player.vehicle == null }
        val free = world.getEntitiesByClass(Minecart::class.java).any { it.passengers.isEmpty() }
        if (ticks < until && free && standing.isNotEmpty()) return
        // nobody sat down in time: nobody is out, unless some did
        if (standing.size < active.size) standing.forEach { kill(it) }
        if (alive.size > 1 || started == 1) {
            active.forEach { it.player.leaveVehicle() }
            music()
        }
    }

    override fun onUseEntity(g: Gamer, target: Entity, e: PlayerInteractEntityEvent) {
        if (sitting && target is Minecart && target.passengers.isEmpty() && g.player.vehicle == null) target.addPassenger(g.player)
    }

    override fun onEntityDamage(target: Entity, attacker: Gamer?, e: EntityDamageEvent) {
        e.isCancelled = true
    }

    override fun sidebar(g: Gamer) = listOf("<gray>ラウンド <white>$round")

    override fun phase() = if (sitting) Phase("座れ!!", until - ticks) else null
}

/** Collect presents falling from the sky and carry them home; carried ones can be stolen. */
class PresentHeist(c: MatchContext) : Match(c) {
    private val carried = HashMap<Gamer, Int>()
    private val homes = HashMap<Gamer, Location>()
    private val presents = listOf(Material.RED_SHULKER_BOX, Material.GREEN_SHULKER_BOX, Material.WHITE_SHULKER_BOX, Material.YELLOW_SHULKER_BOX)
    private val radius = 24

    init {
        pvp = true
        respawns = true
        freeze = 3
    }

    override fun build() {
        build.disc(0, 63, 0, radius, Material.PACKED_ICE)
        build.disc(0, 64, 0, radius, Material.SNOW_BLOCK)
        build.ring(0, 65, 0, radius + 1, 3, Material.SPRUCE_LEAVES)
        // the big tree in the middle
        for (y in 0..11) build.disc(0, 66 + y, 0, maxOf(0, (11 - y) / 3 + (11 - y) % 2)) { _, _ -> if (Random.nextInt(9) == 0) Material.SHROOMLIGHT else Material.SPRUCE_LEAVES }
        build.fill(0, 65, 0, 0, 74, 0, Material.SPRUCE_LOG)
        build.set(0, 78, 0, Material.GOLD_BLOCK)
        repeat(20) { present() }
    }

    private fun present() {
        val a = Random.nextDouble(PI * 2)
        val r = Random.nextDouble(6.0, radius - 5.0)
        val x = (cos(a) * r).toInt()
        val z = (sin(a) * r).toInt()
        if (build.get(x, 65, z).isAir) build.set(x, 65, z, presents.random())
    }

    override fun spawn(g: Gamer, index: Int, total: Int): Location {
        val l = circle(world, 0.5, 65.0, 0.5, radius - 3.0, total)[index]
        homes[g] = l
        val dye = net.azisaba.jg.plugin.arcade.Dye.entries[index % 14]
        build.fill(l.blockX - 1, 64, l.blockZ - 1, l.blockX + 1, 64, l.blockZ + 1, dye.block("GLAZED_TERRACOTTA"))
        return l
    }

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.STICK, "<red>キャンディケイン", 1, Enchantment.KNOCKBACK to 1))
        p.sendRichMessage("<gray>拠点の足場にプレゼントを持ち帰ると得点です。たくさん持つほど足が遅くなります")
    }

    private fun carry(g: Gamer, n: Int) {
        carried[g] = n
        g.player.walkSpeed = maxOf(0.1f, 0.2f - n * 0.015f)
        g.player.level = n
        g.player.inventory.setHelmet(if (n > 0) ItemStack(presents[n % presents.size]) else null)
    }

    override fun onMove(g: Gamer, from: Location, to: Location) {
        val n = carried[g] ?: 0
        if (n > 0 && homes[g]?.let { hypot(it.x - to.x, it.z - to.z) < 2 } == true) {
            g.point(n * (n + 1) / 2, "プレゼント${n}個")
            carry(g, 0)
        }
    }

    private fun grab(g: Gamer, b: org.bukkit.block.Block?) {
        if (b == null || b.type !in presents || (carried[g] ?: 0) >= 6) return
        b.setType(Material.AIR, false)
        carry(g, (carried[g] ?: 0) + 1)
        world.playSound(b.location, Sound.ENTITY_ITEM_PICKUP, 1f, 1f)
        world.spawnParticle(Particle.SNOWFLAKE, b.location.add(0.5, 0.5, 0.5), 15, 0.3, 0.3, 0.3, 0.05)
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = grab(g, e.clickedBlock)
    override fun onSwing(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = grab(g, e.clickedBlock)

    override fun onHit(attacker: Gamer, victim: Gamer, e: org.bukkit.event.entity.EntityDamageByEntityEvent) {
        e.damage = 0.01
        val n = carried[victim] ?: 0
        if (n == 0 || (carried[attacker] ?: 0) >= 6) return
        carry(victim, n - 1)
        carry(attacker, (carried[attacker] ?: 0) + 1)
        attacker.player.sendActionBar(net.azisaba.jg.plugin.arcade.mm("<red>${victim.name}から奪った!"))
    }

    override fun onSecond() {
        repeat(1 + started / 4) { present() }
        world.spawnParticle(Particle.SNOWFLAKE, 0.5, 75.0, 0.5, 120, 15.0, 5.0, 15.0, 0.02)
    }

    override fun onDeath(g: Gamer, killer: Gamer?) {
        carry(g, 0)
        respawn(g, 1) { homes.getValue(g) }
    }

    override fun sidebar(g: Gamer) = ranking()
}
