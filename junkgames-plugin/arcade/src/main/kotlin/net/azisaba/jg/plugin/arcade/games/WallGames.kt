package net.azisaba.jg.plugin.arcade.games

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.random.Random
import net.azisaba.jg.plugin.arcade.Dye
import net.azisaba.jg.plugin.arcade.Gamer
import net.azisaba.jg.plugin.arcade.Match
import net.azisaba.jg.plugin.arcade.MatchContext
import net.azisaba.jg.plugin.arcade.Prop
import net.azisaba.jg.plugin.arcade.Stage
import net.azisaba.jg.plugin.arcade.item
import net.azisaba.jg.plugin.arcade.mm
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.entity.Display
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.entity.TextDisplay
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.ItemStack
import org.joml.Matrix4f

/** A player's place in front of their own wall. */
open class Booth(val gamer: Gamer, val x: Int) {
    /** No clicks before this tick. */
    var lockedUntil = 0

    /** Texts on the wall by cell. */
    val texts = HashMap<Pair<Int, Int>, TextDisplay>()

    /** Models before the wall, when the player has the resource pack; games draw with blocks otherwise. */
    var stage: Stage? = null
}

/**
 * The phone screen: everybody stands before a wall of [width]×[height] cells and clicks on what
 * they look at. Cells count from the lower left corner.
 */
abstract class WallGame<B : Booth>(c: MatchContext, protected val width: Int, protected val height: Int) : Match(c) {
    protected val booths = LinkedHashMap<Gamer, B>()

    init {
        freeze = 3
    }

    protected abstract fun booth(g: Gamer, x: Int): B
    protected abstract fun press(b: B, u: Int, v: Int)

    /** Whether the game has models for its [Booth.stage]. */
    protected open val modelled: Boolean get() = false

    /** The place of a cell for models; fractions are fine, whole numbers are the middle. [out] is towards the player. */
    protected fun cell(u: Double, v: Double, out: Double = 0.0): Matrix4f = Matrix4f().translate((width / 2 - u).toFloat(), (v + 0.5).toFloat(), (0.5 - out).toFloat())

    override fun build() {}

    override fun spawn(g: Gamer, index: Int, total: Int): Location {
        val x = (index - total / 2) * (width + 7)
        val b = booth(g, x)
        booths[g] = b
        if (modelled && dressed(g.player)) b.stage = stage(at(x + 0.5, 65.0, 7.0), range = NEIGHBOURS)
        val left = x + width / 2
        build.fill(left - width, 64, -4, left + 1, 64, 8, Material.POLISHED_ANDESITE)
        build.walls(x - 2, 65, STAND - 2, x + 2, 67, STAND + 2, Material.BARRIER)
        build.fill(left - width, 65, 8, left + 1, 66 + height, 8, Material.BLACK_CONCRETE)
        for (side in listOf(left + 1, left - width)) build.fill(side, 65, 7, side, 66 + height, 7, Dye.entries[index % 8].block("CONCRETE"))
        // so that rivals can be watched, but not mistaken for one's own
        return stand(b)
    }

    private fun stand(b: Booth) = at(b.x + 0.5, 65.0, STAND + 0.5, 0f, -10f)

    override fun kit(p: Player, g: Gamer) {
        p.inventory.setItem(0, item(Material.STICK, "<yellow>見ている所をクリック"))
    }

    protected fun set(b: Booth, u: Int, v: Int, m: Material) = build.set(b.x + width / 2 - u, 65 + v, 7, m)

    /** A text on the cell, centred [du], [dv] cells further. Empty removes it. */
    protected fun write(b: Booth, u: Int, v: Int, text: String, size: Float = 2f, du: Double = 0.0, dv: Double = 0.0) {
        if (text.isEmpty()) {
            b.texts.remove(u to v)?.remove()
            return
        }
        val display = b.texts.getOrPut(u to v) {
            world.spawn(at(b.x + width / 2 - u + 0.5 - du, 65.0 + v + 0.5 - size * 0.14 + dv, 6.9), TextDisplay::class.java) {
                it.billboard = Display.Billboard.CENTER
                it.backgroundColor = Color.fromARGB(0, 0, 0, 0)
                it.isShadowed = true
                it.transformation = it.transformation.apply { scale.set(size) }
            }
        }
        display.text(mm(text))
    }

    /** Where on the wall somebody looks, in cells, or null when they look elsewhere. */
    protected fun aim(b: Booth): Pair<Double, Double>? {
        val eye = b.gamer.player.eyeLocation
        val dir = eye.direction
        if (dir.z < 0.1) return null
        val t = (7.0 - eye.z) / dir.z
        return b.x + width / 2 + 1 - (eye.x + dir.x * t) to eye.y + dir.y * t - 65
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = click(g)
    override fun onSwing(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = click(g)

    private fun click(g: Gamer) {
        val b = booths[g] ?: return
        if (ticks < b.lockedUntil) return
        val (u, v) = aim(b) ?: return
        if (u < 0 || v < 0 || u >= width || v >= height) return
        b.lockedUntil = ticks + 3
        press(b, floor(u).toInt(), floor(v).toInt())
    }

    protected fun Booth.sound(s: Sound, pitch: Float = 1f) = gamer.player.playSound(gamer.player.location, s, 1f, pitch)

    override fun onFall(g: Gamer) {
        booths[g]?.let { g.player.teleport(stand(it)) }
    }

    override fun onLeave(g: Gamer) {
        booths.remove(g)?.let { b ->
            b.texts.values.forEach { it.remove() }
            b.stage?.clear()
        }
    }

    override fun onDamage(g: Gamer, e: EntityDamageEvent) {
        e.isCancelled = true
    }

    override fun onEntityDamage(target: Entity, attacker: Gamer?, e: EntityDamageEvent) {
        e.isCancelled = true
    }

    override fun onTimeUp() = finishByScore()

    protected companion object {
        /** Models of walls further away are not drawn, there can be hundreds of them. */
        const val NEIGHBOURS = 0.6f

        /** Middle of the booth. */
        const val STAND = -1
    }
}

/** Wall games in rounds: the same puzzle for all, points for being fast. */
abstract class PuzzleGame<B : Booth>(c: MatchContext, width: Int, height: Int, private val rounds: Int, private val roundSeconds: Int) : WallGame<B>(c, width, height) {
    protected var round = 0
        private set
    private var until = 0
    private var pause = false
    private val solved = LinkedHashSet<Gamer>()
    private var began = 0

    /** Rounds solved, and the ticks needed for them. */
    private val solvedRounds = HashMap<Gamer, Int>()
    private val spent = HashMap<Gamer, Int>()

    protected abstract fun compose(round: Int)
    protected abstract fun reset(b: B)
    protected abstract fun play(b: B, u: Int, v: Int)

    override fun onStart() = next()

    private fun next() {
        if (round == rounds) return finishByScore()
        round++
        pause = false
        solved.clear()
        compose(round)
        until = ticks + roundSeconds * 20
        began = ticks
        booths.values.forEach { reset(it) }
        title("<yellow>第${round}問", "", 0, 20)
    }

    override fun press(b: B, u: Int, v: Int) {
        if (!pause && b.gamer !in solved) play(b, u, v)
    }

    protected fun solve(b: B) {
        if (!solved.add(b.gamer)) return
        spent.merge(b.gamer, ticks - began, Int::plus)
        // the record is the time for all puzzles, so all of them have to be solved
        if (solvedRounds.merge(b.gamer, 1, Int::plus) == rounds) submit(b.gamer, spent.getValue(b.gamer) * 50L)
        b.gamer.point(maxOf(1, 6 - solved.size), "クリア!")
        b.sound(Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.4f)
        firework(at(b.x + 0.5, 67.0, 5.0), Color.YELLOW)
        tell("<yellow>${b.gamer.name}</yellow> <gray>がクリア! (${solved.size}番目)")
        // nobody waits long for the last ones
        if (solved.size < booths.size && solved.size * 2 >= booths.size && until - ticks > 300) {
            until = ticks + 300
            tell("<red>あと15秒!")
        }
    }

    protected fun fail(b: B, why: String) {
        b.gamer.player.showTitle(titleOf("<red><bold>FAIL", "<gray>$why", 0, 35))
        b.sound(Sound.ENTITY_GENERIC_EXPLODE, 1.4f)
        b.lockedUntil = ticks + 45
        val now = round
        later(40) { if (round == now && !pause && b.gamer.id in gamers) reset(b) }
    }

    /** Sneaking starts the puzzle over. */
    override fun onSneak(g: Gamer) {
        val b = booths[g] ?: return
        if (pause || g in solved || ticks < b.lockedUntil) return
        b.lockedUntil = ticks + 10
        reset(b)
        g.player.sendActionBar(mm("<yellow>最初からやり直し"))
    }

    override fun onTick() {
        if (ticks < until && (pause || solved.size < booths.size)) {
            return
        }
        if (pause) return next()
        pause = true
        until = ticks + 40
    }

    override fun sidebar(g: Gamer) = listOf("<gray>第 <white>$round/$rounds<gray> 問") + ranking()

    override val showsTotal get() = false
    override fun phase() = if (pause) null else Phase("第${round}問", until - ticks)
}

/** 数字の塔: beat the smaller numbers first and grow. */
class NumberTower(c: MatchContext) : PuzzleGame<NumberTower.Tower>(c, 14, 11, 5, 60) {
    class Tower(g: Gamer, x: Int) : Booth(g, x) {
        val at = IntArray(3)
        var power = 0

        /** Who waits in a room, by column and row. */
        val foes = HashMap<Pair<Int, Int>, Prop>()
        var hero: Prop? = null
    }

    private var puzzle = TowerPuzzle.random()

    override val modelled get() = true
    override fun booth(g: Gamer, x: Int) = Tower(g, x)

    /** Standing on the floor of a row. */
    private fun stand(u: Double, r: Int, size: Float): Matrix4f = cell(u, r * 2 - 0.42, 0.35).scale(size).translate(0f, 0.5f, 0f)

    private fun model(room: TowerPuzzle.Room) = when (room.kind) {
        TowerPuzzle.Room.Kind.DOUBLE -> "bonus_potion"
        TowerPuzzle.Room.Kind.TRAP -> "trap_spikes"
        // a quarter of them each, the strongest being dragons
        TowerPuzzle.Room.Kind.ENEMY -> {
            val all = puzzle.columns.flatten().filter { it.kind == TowerPuzzle.Room.Kind.ENEMY }.map { it.n }
            FOES[all.count { it < room.n } * FOES.size / all.size]
        }
    }

    private fun furnish(b: Tower, s: Stage) {
        s.clear()
        b.foes.clear()
        s.prop("castle").pose(cell((width - 1) / 2.0, (height - 1) / 2.0, -0.45).scale(width / 3f, height / 3f, 1f))
        for (c in 0..2) for (r in 0 until TowerPuzzle.ROWS) {
            s.prop("shelf").pose(cell(c * 5 + 1.5, r * 2 - 0.55, -0.05).scale(4f / 3, 0.28f, 0.8f))
            b.foes[c to r] = s.prop(model(puzzle.columns[c][r])).also { it.pose(stand(c * 5 + 2.6, r, 1.1f)) }
        }
        b.hero = s.prop("hero").also { it.pose(stand(6.5, TowerPuzzle.ROWS, 1.3f).translate(1.9f, 0f, 0f)) }
    }

    /** Jumps in and through whoever was there. */
    private fun fight(b: Tower, s: Stage, c: Int, r: Int, won: Boolean) {
        val hero = b.hero ?: return
        val foe = b.foes[c to r]
        hero.pose(stand(c * 5 + 0.6, r, 1.2f), 5)
        later(5) { hero.pose(stand(c * 5 + 1.3, r, 1.2f).rotateX(if (won) -0.4f else 0.5f), 2) }
        later(8) { hero.pose(stand(c * 5 + 0.6, r, 1.2f), 4) }
        if (!won || foe == null) return
        b.foes -= c to r
        later(6) { foe.pose(stand(c * 5 + 2.6, r, 1.1f).scale(1.5f, 0.05f, 1.5f), 3) }
        later(10) { s.drop(foe) }
    }
    override fun compose(round: Int) {
        puzzle = TowerPuzzle.random()
    }

    override fun reset(b: Tower) {
        b.at.fill(0)
        b.power = puzzle.start
        b.stage?.let { furnish(b, it) }
        for (c in 0..2) for (r in 0 until TowerPuzzle.ROWS) room(b, c, r)
        power(b)
    }

    private fun power(b: Tower) {
        write(b, 6, 9, "<aqua><bold>自分: ${b.power}", 4f, 0.5)
    }

    private fun room(b: Tower, c: Int, r: Int) {
        val room = puzzle.columns[c][r].takeIf { r >= b.at[c] }
        val m = when {
            room == null -> Material.AIR
            room.kind == TowerPuzzle.Room.Kind.ENEMY -> Material.RED_TERRACOTTA
            room.kind == TowerPuzzle.Room.Kind.DOUBLE -> Material.LIME_CONCRETE
            else -> Material.PURPLE_CONCRETE
        }
        if (b.stage == null) for (u in 0..3) for (v in 0..1) set(b, c * 5 + u, r * 2 + v, if (r == b.at[c] || room == null || room.kind != TowerPuzzle.Room.Kind.ENEMY) m else Material.BROWN_TERRACOTTA)
        val color = if (b.stage == null || room == null) "white" else if (room.kind == TowerPuzzle.Room.Kind.ENEMY) (if (r == b.at[c]) "red" else "gray") else if (room.kind == TowerPuzzle.Room.Kind.DOUBLE) "aqua" else "light_purple"
        write(b, c * 5 + 1, r * 2, if (room == null) "" else "<$color><bold>${room.label}", if (b.stage == null) 4f else 3f, if (b.stage == null) 0.5 else -0.3, 0.4)
    }

    override fun play(b: Tower, u: Int, v: Int) {
        val c = u / 5
        val r = v / 2
        if (u % 5 == 4 || c > 2 || r != b.at[c] || r >= TowerPuzzle.ROWS) return
        val after = puzzle.columns[c][r].enter(b.power)
        b.stage?.let { fight(b, it, c, r, after != null) }
        if (after == null) return fail(b, "相手のほうが強かった…")
        b.power = after
        b.at[c]++
        room(b, c, r)
        if (r + 1 < TowerPuzzle.ROWS) room(b, c, r + 1)
        power(b)
        b.sound(Sound.ENTITY_PLAYER_ATTACK_CRIT, 1f)
        if (b.at.all { it == TowerPuzzle.ROWS }) solve(b)
    }

    private companion object {
        val FOES = listOf("foe_slime", "foe_bat", "foe_bones", "foe_dragon")
    }
}

/** 水の色分け. */
class WaterSort(c: MatchContext) : PuzzleGame<WaterSort.Rack>(c, 17, 7, 5, 90) {
    class Rack(g: Gamer, x: Int) : Booth(g, x) {
        var tubes: List<List<Dye>> = emptyList()
        var chosen = -1

        /** For players with the resource pack; the others get blocks. */
        var look: TubeRack? = null
    }

    private var puzzle = TubePuzzle(emptyList())

    /** Of the tube [i]; they stand in the middle, however many there are. */
    private fun column(i: Int) = i * 2 + 1 + (width - 1) / 2 - puzzle.tubes.size

    override fun booth(g: Gamer, x: Int) = Rack(g, x).also { b ->
        if (dressed(g.player)) b.look = TubeRack(plugin, at(x + 0.5, 65.0, 7.45), gamers.values.map { it.player }.filter { dressed(it) }, width, height, { (width / 2 - column(it)).toFloat() }, ::later)
    }

    override fun compose(round: Int) {
        puzzle = TubePuzzle.random(minOf(6, 2 + round))
    }

    override fun reset(b: Rack) {
        b.tubes = puzzle.tubes
        b.chosen = -1
        b.look?.let { return it.lay(b.tubes) }
        for (u in 0 until width) for (v in 0 until height) set(b, u, v, Material.AIR)
        draw(b)
    }

    override fun onLeave(g: Gamer) {
        booths[g]?.look?.remove()
        super.onLeave(g)
    }

    private fun draw(b: Rack) {
        b.tubes.forEachIndexed { i, t ->
            val u = column(i)
            for (v in 0..TubePuzzle.SIZE) set(b, u, v, if (v == 0) Material.SMOOTH_QUARTZ else t.getOrNull(v - 1)?.block("STAINED_GLASS") ?: Material.LIGHT_GRAY_STAINED_GLASS)
            set(b, u, TubePuzzle.SIZE + 1, if (i == b.chosen) Material.GLOWSTONE else Material.AIR)
        }
    }

    override fun play(b: Rack, u: Int, v: Int) {
        // the gaps belong to the nearest tube
        val i = Math.floorDiv(u - column(0), 2)
        if (i !in b.tubes.indices) return
        if (b.chosen < 0) {
            if (b.tubes[i].isEmpty()) return
            b.chosen = i
            b.look?.choose(i)
            b.sound(Sound.ITEM_BOTTLE_FILL)
        } else {
            val next = TubePuzzle.pour(b.tubes, b.chosen, i)
            val from = b.chosen
            b.chosen = if (next == null && i != b.chosen && b.tubes[i].isNotEmpty()) i else -1
            if (next == null) b.look?.choose(b.chosen) else b.look?.pour(from, i, next)
            if (next != null) {
                b.tubes = next
                b.sound(Sound.ITEM_BOTTLE_EMPTY)
            }
        }
        if (b.look == null) draw(b)
        if (TubePuzzle.solved(b.tubes)) solve(b)
    }
}

/** 駐車場脱出: send every car off, in the right order. */
class ParkingJam(c: MatchContext) : PuzzleGame<ParkingJam.Lot>(c, JamPuzzle.SIZE, JamPuzzle.SIZE, 5, 60) {
    class Lot(g: Gamer, x: Int) : Booth(g, x) {
        val cars = ArrayList<JamPuzzle.Car>()
        val models = HashMap<JamPuzzle.Car, Prop>()
    }

    private var puzzle = JamPuzzle(emptyList())
    private val paints = listOf("RED", "BLUE", "YELLOW", "LIME", "ORANGE", "PURPLE", "PINK", "WHITE", "CYAN").map { Dye.valueOf(it).block("CONCRETE") }

    private val shades = listOf(0xF04848, 0x3C82F6, 0xFFC93C, 0x5CC96A, 0xFF8C3C, 0xA060F0, 0xFF8CC0, 0xF4F4F8, 0x30B8B0).map { Color.fromRGB(it) }

    override val modelled get() = true
    override fun booth(g: Gamer, x: Int) = Lot(g, x)

    /** Seen from above, [ahead] cells further on. */
    private fun place(car: JamPuzzle.Car, ahead: Float): Matrix4f {
        val u = car.cells.map { it.first }.average()
        val v = car.cells.map { it.second }.average()
        // cells count to the left, the world to the right
        return cell(u + car.dx * ahead, v + car.dy * ahead, -0.05).rotateZ((atan2(car.dy.toDouble(), -car.dx.toDouble()) + PI / 2).toFloat()).rotateX((-PI / 2).toFloat()).scale(0.94f)
    }

    private fun park(b: Lot, s: Stage) {
        s.clear()
        b.models.clear()
        s.prop("lot").pose(cell(4.0, 4.0, -0.45).scale(3f, 3f, 1f))
        b.cars.forEachIndexed { i, car ->
            val p = s.prop(if (car.cells.size > 2) "truck" else "car", shades[car.color % shades.size])
            b.models[car] = p
            p.pose(place(car, 0f).scale(0.01f))
            later(2 + i / 2) { p.pose(place(car, 0f), 5) }
        }
    }
    override fun compose(round: Int) {
        puzzle = JamPuzzle.random(8 + round * 2)
    }

    override fun reset(b: Lot) {
        b.cars.clear()
        b.cars += puzzle.cars
        b.stage?.let { return park(b, it) }
        for (u in 0 until width) for (v in 0 until height) {
            set(b, u, v, Material.GRAY_CONCRETE_POWDER)
            write(b, u, v, "")
        }
        b.cars.forEach { draw(b, it, true) }
    }

    private fun draw(b: Lot, car: JamPuzzle.Car, there: Boolean) {
        car.cells.forEach { (u, v) -> set(b, u, v, if (there) paints[car.color % paints.size] else Material.GRAY_CONCRETE_POWDER) }
        val (u, v) = car.cells[0]
        write(b, u, v, if (!there) "" else "<black><bold>" + if (car.dx > 0) "▶" else if (car.dx < 0) "◀" else if (car.dy > 0) "▲" else "▼", 3f)
    }

    override fun play(b: Lot, u: Int, v: Int) {
        val car = b.cars.firstOrNull { u to v in it.cells } ?: return
        if (puzzle.blocked(car, b.cars)) {
            b.lockedUntil = ticks + 25
            b.models[car]?.let { p ->
                p.pose(place(car, 0.3f), 2)
                later(3) { p.pose(place(car, 0f), 4) }
            }
            b.sound(Sound.BLOCK_ANVIL_LAND, 1.6f)
            return b.gamer.player.sendActionBar(mm("<red>ガシャン! 前がふさがっている"))
        }
        b.cars -= car
        val model = b.models.remove(car)
        if (model == null) draw(b, car, false)
        else {
            model.pose(place(car, 13f), 16)
            later(9) { model.pose(place(car, 13f).scale(0.001f), 5) }
            later(18) { b.stage?.drop(model) }
        }
        b.sound(Sound.ENTITY_MINECART_RIDING, 2f)
        if (b.cars.isEmpty()) solve(b)
    }
}

/** 3つ消し: tiles go to the tray, three of a kind vanish. */
class TripleTiles(c: MatchContext) : PuzzleGame<TripleTiles.Pile>(c, 9, 7, 4, 90) {
    class Pile(g: Gamer, x: Int) : Booth(g, x) {
        var stacks: List<MutableList<Int>> = emptyList()
        val tray = ArrayList<Int>()

        /** What lies on every place, the lowest first: one model for each of the two upmost pieces. */
        var piles: List<ArrayList<Prop>> = emptyList()
        val held = ArrayList<Pair<Int, Prop>>()
    }

    private var puzzle = TriplePuzzle(emptyList())
    private val faces = listOf(
        Material.MELON, Material.PUMPKIN, Material.DIAMOND_BLOCK, Material.TNT, Material.HAY_BLOCK, Material.SLIME_BLOCK, Material.BOOKSHELF, Material.REDSTONE_BLOCK, Material.PURPUR_BLOCK, Material.SEA_LANTERN,
    )

    private val pictures = listOf("apple", "cherry", "star", "heart", "gem", "clover", "moon", "bolt", "flower", "fish")

    override val modelled get() = true
    override fun booth(g: Gamer, x: Int) = Pile(g, x)

    private fun spot(i: Int, below: Int): Matrix4f = cell(i % COLUMNS + below * 0.09, 2.0 + i / COLUMNS + below * 0.09, 0.35 - below * 0.3).scale(0.94f)

    private fun deal(b: Pile, s: Stage) {
        s.clear()
        b.held.clear()
        s.prop("felt").pose(cell(4.0, 3.0, -0.4).scale(width.toFloat(), height.toFloat(), 1f))
        s.prop("shelf").pose(cell(4.0, -0.45, 0.1).scale(TriplePuzzle.TRAY / 3f + 0.1f, 0.35f, 1f))
        b.piles = b.stacks.mapIndexed { i, stack ->
            ArrayList(stack.takeLast(2).map { s.prop("tile_${pictures[it]}") }).also { models ->
                models.forEachIndexed { k, p ->
                    p.pose(spot(i, models.lastIndex - k).scale(0.01f))
                    later(2 + i / 3) { p.pose(spot(i, models.lastIndex - k), 5) }
                }
            }
        }
    }

    /** The upmost piece goes into the tray; three of a kind disappear. */
    private fun take(b: Pile, s: Stage, i: Int, face: Int) {
        val models = b.piles[i]
        val p = models.removeLast()
        b.stacks[i].getOrNull(b.stacks[i].size - 2)?.let { below -> models.add(0, s.prop("tile_${pictures[below]}").also { it.pose(spot(i, 1)) }) }
        models.lastOrNull()?.pose(spot(i, 0), 4)
        b.held += face to p
        b.held.sortBy { it.first }
        b.held.forEachIndexed { k, (_, q) -> q.pose(cell(1.0 + k, 0.25, 0.7).scale(0.94f), 5) }
        val three = b.held.filter { it.first == face }
        if (three.size < 3) return
        b.held.removeAll(three)
        three.forEach { (_, q) ->
            later(6) { q.pose(cell(2.0 + b.held.count { it.first < face }, 0.9, 1.0).scale(1.15f), 3) }
            later(10) { q.pose(cell(2.0 + b.held.count { it.first < face }, 0.9, 1.0).rotateZ(1.5f).scale(0.001f), 4) }
            later(16) { s.drop(q) }
        }
        later(11) { b.held.forEachIndexed { k, (_, q) -> q.pose(cell(1.0 + k, 0.25, 0.7).scale(0.94f), 4) } }
    }
    override fun compose(round: Int) {
        puzzle = TriplePuzzle.random(COLUMNS * ROWS, 1 + round / 2 + 1, minOf(faces.size, 6 + round))
    }

    override fun reset(b: Pile) {
        b.stacks = puzzle.stacks.map { it.toMutableList() }
        b.tray.clear()
        b.stage?.let { return deal(b, it) }
        for (u in 0 until width) for (v in 0 until height) set(b, u, v, Material.AIR)
        b.stacks.indices.forEach { draw(b, it) }
        tray(b)
    }

    private fun draw(b: Pile, i: Int) {
        val s = b.stacks[i]
        val u = i % COLUMNS
        val v = 2 + i / COLUMNS
        set(b, u, v, s.lastOrNull()?.let { faces[it] } ?: Material.AIR)
        write(b, u, v, if (s.size > 1) "<white>${s.size}" else "", 1.2f, 0.3, -0.3)
    }

    private fun tray(b: Pile) {
        for (i in 0 until TriplePuzzle.TRAY) set(b, i + 1, 0, b.tray.getOrNull(i)?.let { faces[it] } ?: Material.LIGHT_GRAY_STAINED_GLASS)
    }

    override fun play(b: Pile, u: Int, v: Int) {
        val s = b.stacks.getOrNull((v - 2) * COLUMNS + u)?.takeIf { v >= 2 && it.isNotEmpty() } ?: return
        val size = b.tray.size
        val i = b.stacks.indexOfFirst { it === s }
        val face = s.removeLast()
        val fine = TriplePuzzle.put(b.tray, face)
        b.tray.sort()
        val stage = b.stage
        if (stage != null) take(b, stage, i, face) else {
            draw(b, i)
            tray(b)
        }
        b.sound(if (b.tray.size < size) Sound.ENTITY_PLAYER_LEVELUP else Sound.UI_BUTTON_CLICK, 1.5f)
        if (!fine) fail(b, "トレイがいっぱい!") else if (b.stacks.all { it.isEmpty() }) solve(b)
    }

    private companion object {
        const val COLUMNS = 9
        const val ROWS = 4
    }
}

/** 間違い探し: one block is not like the others. */
class OddOneOut(c: MatchContext) : PuzzleGame<Booth>(c, 13, 8, 10, 15) {
    private val pairs = listOf(
        Material.STONE to Material.ANDESITE, Material.DIRT to Material.COARSE_DIRT, Material.WHITE_CONCRETE to Material.SNOW_BLOCK, Material.COBBLESTONE to Material.MOSSY_COBBLESTONE,
        Material.DIAMOND_ORE to Material.LAPIS_ORE, Material.OAK_PLANKS to Material.JUNGLE_PLANKS, Material.BLACK_CONCRETE to Material.COAL_BLOCK, Material.IRON_ORE to Material.COPPER_ORE,
        Material.STONE_BRICKS to Material.CRACKED_STONE_BRICKS, Material.SAND to Material.SMOOTH_SANDSTONE, Material.NETHERRACK to Material.NETHER_QUARTZ_ORE, Material.DEEPSLATE_BRICKS to Material.DEEPSLATE_TILES,
        Material.RED_WOOL to Material.RED_CONCRETE, Material.PRISMARINE_BRICKS to Material.DARK_PRISMARINE, Material.QUARTZ_BLOCK to Material.WHITE_WOOL, Material.CRAFTING_TABLE to Material.FLETCHING_TABLE,
    ).shuffled()
    private var odd = 0 to 0

    override fun booth(g: Gamer, x: Int) = Booth(g, x)
    override fun compose(round: Int) {
        odd = Random.nextInt(width) to Random.nextInt(height)
    }

    override fun reset(b: Booth) {
        val (many, one) = pairs[round % pairs.size]
        for (u in 0 until width) for (v in 0 until height) set(b, u, v, if (u to v == odd) one else many)
    }

    override fun play(b: Booth, u: Int, v: Int) {
        if (u to v == odd) {
            set(b, u, v, Material.GOLD_BLOCK)
            return solve(b)
        }
        b.lockedUntil = ticks + 30
        b.sound(Sound.ENTITY_VILLAGER_NO)
        b.gamer.player.sendActionBar(mm("<red>違う! 1.5秒お休み"))
    }
}

/** 2048 on a wall: click beside the middle of the board to push that way. */
class Merge2048(c: MatchContext) : WallGame<Merge2048.Board>(c, 12, 8) {
    class Board(g: Gamer, x: Int) : Booth(g, x) {
        var board = MergeBoard()
        val models = HashMap<Int, Prop>()
    }

    private val colors = listOf(
        Material.LIGHT_GRAY_CONCRETE, Material.WHITE_CONCRETE, Material.YELLOW_TERRACOTTA, Material.ORANGE_CONCRETE, Material.ORANGE_TERRACOTTA, Material.RED_CONCRETE, Material.RED_TERRACOTTA,
        Material.YELLOW_CONCRETE, Material.LIME_CONCRETE, Material.GREEN_CONCRETE, Material.LIGHT_BLUE_CONCRETE, Material.BLUE_CONCRETE, Material.PURPLE_CONCRETE, Material.MAGENTA_CONCRETE, Material.BLACK_CONCRETE,
    )

    override val modelled get() = true
    override fun booth(g: Gamer, x: Int) = Board(g, x)

    private fun spot(i: Int, out: Double = 0.0): Matrix4f = cell(u(i), i / 4 * 2 + 0.5, out).scale(1.94f, 1.94f, 1f)

    /** The board is square, in the middle of the wall. */
    private fun u(i: Int) = i % 4 * 2 + 2.5

    private fun lay(b: Board, s: Stage) {
        s.clear()
        b.models.clear()
        s.prop("board").pose(cell(5.5, 3.5, -0.42).scale(8.4f, 8.4f, 1f))
        for (i in 0..15) s.prop("num_slot").pose(spot(i, -0.2))
        b.board.cells.forEachIndexed { i, n -> if (n > 0) appear(b, s, i, n) }
    }

    private fun appear(b: Board, s: Stage, i: Int, n: Int) {
        val p = s.prop("num_${minOf(n, 15)}")
        b.models[i] = p
        p.pose(spot(i).scale(0.05f))
        later(1) { p.pose(spot(i), 3) }
    }

    /** Everything slides, then what met becomes one. */
    private fun slide(b: Board, s: Stage, moves: List<MergeBoard.Move>) {
        val before = HashMap(b.models)
        b.models.clear()
        for (m in moves) {
            val p = before[m.from] ?: continue
            p.pose(spot(m.to), 3)
            if (!m.merges) {
                b.models[m.to] = p
                continue
            }
            later(4) { s.drop(p) }
            if (b.models.containsKey(m.to)) continue
            val both = s.prop("num_${minOf(b.board.cells[m.to], 15)}")
            b.models[m.to] = both
            later(3) { both.pose(spot(m.to, 0.2).scale(1.18f), 0) }
            later(5) { both.pose(spot(m.to), 3) }
        }
    }
    override fun onStart() = booths.values.forEach { draw(it) }

    override fun kit(p: Player, g: Gamer) {
        p.inventory.setItem(0, item(Material.STICK, "<yellow>盤の上下左右を見てクリック <gray>(その方向に寄せる)"))
    }

    private fun draw(b: Board) {
        b.stage?.let { return lay(b, it) }
        for (row in 0..3) for (col in 0..3) {
            val n = b.board.cells[row * 4 + col]
            for (u in 0..2) for (v in 0..1) set(b, col * 3 + u, row * 2 + v, colors[minOf(n, colors.lastIndex)])
            write(b, col * 3 + 1, row * 2, if (n == 0) "" else "<gray><bold>".replace("gray", if (n in 1..2) "dark_gray" else "white") + (1 shl n), 3.5f, 0.0, 0.5)
        }
    }

    override fun press(b: Board, u: Int, v: Int) {
        val (x, y) = aim(b) ?: return
        val dx = (x - width / 2.0) / width
        val dy = (y - height / 2.0) / height
        push(b, if (abs(dx) > abs(dy)) (if (dx > 0) 1 else -1) to 0 else 0 to if (dy > 0) 1 else -1)
    }

    private fun push(b: Board, way: Pair<Int, Int>) {
        val moves = b.board.moves(way.first, way.second)
        val points = b.board.push(way.first, way.second)
        if (points < 0) return b.sound(Sound.BLOCK_NOTE_BLOCK_BASS)
        b.gamer.score += points
        val stage = b.stage
        if (stage != null) slide(b, stage, moves)
        val old = b.board.cells.copyOf()
        b.board.add()
        if (stage != null) b.board.cells.indices.firstOrNull { old[it] != b.board.cells[it] }?.let { appear(b, stage, it, b.board.cells[it]) }
        b.sound(if (points > 0) Sound.ENTITY_EXPERIENCE_ORB_PICKUP else Sound.UI_BUTTON_CLICK, minOf(2f, 0.7f + points / 200f))
        if (points > 0) b.gamer.player.sendActionBar(mm("<green>+$points"))
        if (points >= 512) tell("<gold>${b.gamer.name} が ${b.board.cells.max().let { 1 shl it }} を作った!")
        if (b.board.stuck) {
            b.gamer.player.showTitle(titleOf("<red>動けない!", "<gray>新しい盤で続けよう（点数はそのまま）", 0, 40))
            b.board = MergeBoard()
            b.lockedUntil = ticks + 40
            return draw(b)
        }
        if (stage == null) draw(b)
    }

    override fun sidebar(g: Gamer) = ranking()
}

/** クッキー工場: click, buy, wait, buy more. */
class CookieFactory(c: MatchContext) : WallGame<CookieFactory.Plant>(c, 15, 9) {
    class Plant(g: Gamer, x: Int) : Booth(g, x) {
        var money = 0.0
        var total = 0.0
        val owned = IntArray(MACHINES.size)
        var golden: Pair<Int, Int>? = null
        var cookie: Prop? = null
        var gold: Prop? = null
        var turn = 0f
        val income get() = MACHINES.indices.sumOf { owned[it] * MACHINES[it].makes }
    }

    class Machine(val name: String, val icon: Material, val price: Double, val makes: Double)

    override val modelled get() = true
    override fun booth(g: Gamer, x: Int) = Plant(g, x)

    private fun round(b: Plant, size: Float): Matrix4f = cell(3.0, 3.0, 0.3).rotateZ(b.turn).scale(6.6f * size, 6.6f * size, 3f)

    private fun furnish(b: Plant, s: Stage) {
        s.prop("backdrop").pose(cell((width - 1) / 2.0, (height - 1) / 2.0, -0.45).scale(width / 3f, height.toFloat(), 1f))
        b.cookie = s.prop("cookie").also { it.pose(round(b, 1f)) }
        MODELS.forEachIndexed { i, m -> s.prop(m).pose(cell(8.0, i.toDouble(), 0.2).rotateY(-0.35f).scale(0.8f)) }
    }

    override fun kit(p: Player, g: Gamer) {
        p.inventory.setItem(0, item(Material.COOKIE, "<gold>左の大きなクッキーを連打、右で設備を買う"))
    }

    override fun onStart() = booths.values.forEach { b ->
        b.stage?.let { furnish(b, it) }
        if (b.stage == null) for (u in 0..6) for (v in 0..6) if (hypot(u - 3.0, v - 3.0) < 3.4) set(b, u, v, if (Random.nextInt(6) == 0) Material.BROWN_CONCRETE else Material.ORANGE_TERRACOTTA)
        MACHINES.indices.forEach { shop(b, it) }
        show(b)
    }

    private fun price(b: Plant, i: Int) = MACHINES[i].price * Math.pow(1.18, b.owned[i].toDouble())

    private fun shop(b: Plant, i: Int) {
        val m = MACHINES[i]
        if (b.stage == null) set(b, 8, i, m.icon)
        val color = if (b.money >= price(b, i)) "green" else "gray"
        write(b, 9, i, "<$color>${m.name} ×${b.owned[i]} <white>${short(price(b, i))}枚", 1.5f, 2.0)
    }

    private fun show(b: Plant) {
        b.gamer.score = b.total.coerceAtMost(2e9).toInt()
        write(b, 3, 7, "<gold><bold>${short(b.money)}枚 <gray>毎秒${short(b.income)}", 2f, 0.0, 0.5)
    }

    private fun earn(b: Plant, n: Double) {
        b.money += n
        b.total += n
    }

    override fun press(b: Plant, u: Int, v: Int) {
        // fast clicking is the point here
        b.lockedUntil = ticks + 1
        if (u to v == b.golden) {
            b.golden = null
            hide(b, u, v)
            val bonus = 50 + b.income * 12 + b.money * 0.1
            earn(b, bonus)
            b.sound(Sound.ENTITY_PLAYER_LEVELUP)
            b.gamer.player.sendActionBar(mm("<gold><bold>ゴールデンクッキー! +${short(bonus)}枚"))
            return show(b)
        }
        if (u < 7) {
            earn(b, 1 + b.income * 0.08)
            b.cookie?.let { p ->
                p.pose(round(b, 0.93f), 1)
                later(2) { p.pose(round(b, 1f), 3) }
            }
            b.sound(Sound.ENTITY_GENERIC_EAT, 1.6f)
            world.spawnParticle(Particle.ITEM, b.x + width / 2 - 2.5, 68.5, 6.5, 4, 0.8, 0.8, 0.1, 0.02, ItemStack(Material.COOKIE))
            return show(b)
        }
        val i = v.takeIf { u >= 8 && it < MACHINES.size } ?: return
        val cost = price(b, i)
        if (b.money < cost) return b.sound(Sound.ENTITY_VILLAGER_NO)
        b.money -= cost
        b.owned[i]++
        b.sound(Sound.BLOCK_ANVIL_USE, 1.6f)
        MACHINES.indices.forEach { shop(b, it) }
        show(b)
    }

    private fun hide(b: Plant, u: Int, v: Int) {
        b.gold?.let { b.stage?.drop(it) } ?: set(b, u, v, Material.AIR)
        b.gold = null
    }

    override fun onTick() {
        if (ticks % 40 == 0) for (b in booths.values) {
            b.turn += 0.25f
            b.cookie?.pose(round(b, 1f), 40)
        }
        if (ticks % 5 != 0) return
        for (b in booths.values) {
            earn(b, b.income / 4)
            show(b)
            if (ticks % 10 == 0) MACHINES.indices.forEach { shop(b, it) }
        }
    }

    override fun onSecond() {
        if (left % 15 != 0) return
        // the same place for all, gone after a few seconds
        val at = 9 + Random.nextInt(6) to 7 + Random.nextInt(2)
        for (b in booths.values) {
            b.golden = at
            val stage = b.stage
            if (stage == null) set(b, at.first, at.second, Material.GOLD_BLOCK) else {
                val p = stage.prop("cookie_gold")
                b.gold = p
                val place = cell(at.first.toDouble(), at.second.toDouble(), 0.4)
                p.pose(Matrix4f(place).scale(0.01f))
                later(1) { p.pose(Matrix4f(place).scale(1.25f), 5) }
                for (i in 0..4) later(8 + i * 12) { p.pose(Matrix4f(place).rotateZ(if (i % 2 == 0) 0.35f else -0.35f).scale(1.25f), 10) }
            }
            b.sound(Sound.BLOCK_BELL_USE, 2f)
            later(70) {
                if (b.golden == at) b.golden = null
                hide(b, at.first, at.second)
            }
        }
    }

    override fun sidebar(g: Gamer) = gamers.values.sortedByDescending { it.score }.take(8).map { "<white>${it.name} <yellow>${short(it.score.toDouble())}枚" }

    companion object {
        private val MODELS = listOf("shop_cursor", "shop_granny", "shop_field", "shop_mine", "shop_factory", "shop_portal")

        val MACHINES = listOf(
            Machine("カーソル", Material.LEVER, 15.0, 1.5), Machine("おばあちゃん", Material.PLAYER_HEAD, 80.0, 9.0), Machine("畑", Material.HAY_BLOCK, 400.0, 45.0),
            Machine("鉱山", Material.COAL_ORE, 2000.0, 230.0), Machine("工場", Material.BLAST_FURNACE, 11000.0, 1300.0), Machine("異世界ゲート", Material.CRYING_OBSIDIAN, 60000.0, 8000.0),
        )

        fun short(n: Double): String = when {
            n >= 1e8 -> "%.2f億".format(n / 1e8)
            n >= 1e4 -> "%.1f万".format(n / 1e4)
            n < 10 && n != floor(n) -> "%.1f".format(n)
            else -> "%.0f".format(n)
        }
    }
}

/** 高圧洗浄: spray the dirt off a picture. Just looking at it is enough. */
class PowerWash(c: MatchContext) : WallGame<PowerWash.Mural>(c, 17, 12) {
    class Mural(g: Gamer, x: Int, cells: Int) : Booth(g, x) {
        val dirt = IntArray(cells)
        var picture = -1
    }

    private val order = PICTURES.indices.shuffled()

    override fun booth(g: Gamer, x: Int) = Mural(g, x, width * height)
    override fun press(b: Mural, u: Int, v: Int) {}
    override fun onStart() = booths.values.forEach { fresh(it) }

    override fun kit(p: Player, g: Gamer) {
        p.inventory.setItem(0, item(Material.PRISMARINE_SHARD, "<aqua>高圧洗浄機 <gray>(見るだけで噴射)"))
    }

    private fun fresh(b: Mural) {
        b.picture++
        for (i in b.dirt.indices) {
            // the odd patch sticks
            b.dirt[i] = if (Random.nextInt(9) == 0) 4 else 1
            set(b, i % width, i / width, if (b.dirt[i] > 1) Material.PACKED_MUD else Material.MUD)
        }
    }

    override fun onTick() {
        if (ticks % 2 != 0) return
        for (b in booths.values) {
            if (b.dirt.isEmpty() || ticks < b.lockedUntil) continue
            val (x, y) = aim(b) ?: continue
            if (x !in -1.0..width + 1.0 || y !in -1.0..height + 1.0) continue
            if (ticks % 4 == 0) world.spawnParticle(Particle.SPLASH, b.x + width / 2 + 1 - x, 65 + y, 6.8, 6, 0.4, 0.4, 0.1)
            var cleaned = 0
            for (u in floor(x - 1.2).toInt()..floor(x + 1.2).toInt()) for (v in floor(y - 1.2).toInt()..floor(y + 1.2).toInt()) {
                if (u !in 0 until width || v !in 0 until height || hypot(u + 0.5 - x, v + 0.5 - y) > 1.1) continue
                val i = v * width + u
                if (b.dirt[i] == 0 || --b.dirt[i] > 0) continue
                set(b, u, v, PICTURES[order[b.picture % order.size]](u, v))
                cleaned++
            }
            if (cleaned == 0) continue
            b.gamer.score += cleaned
            b.sound(Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.2f + Random.nextFloat() * 0.6f)
            val rest = b.dirt.count { it > 0 }
            b.gamer.player.sendActionBar(mm("<aqua>${100 - rest * 100 / b.dirt.size}%"))
            if (rest > 0) continue
            b.gamer.point(50, "ピカピカボーナス!")
            tell("<aqua>${b.gamer.name} が${b.picture + 1}枚目をピカピカにした!")
            firework(at(b.x + 0.5, 70.0, 5.0), Color.AQUA)
            b.lockedUntil = ticks + 40
            later(40) { if (b.gamer.id in gamers) fresh(b) }
        }
    }

    override fun sidebar(g: Gamer) = ranking("マス")

    private companion object {
        val RAINBOW = listOf("RED", "ORANGE", "YELLOW", "LIME", "LIGHT_BLUE", "BLUE", "PURPLE").map { Material.valueOf("${it}_CONCRETE") }
        val CREEPER = listOf("........", ".##..##.", ".##..##.", "...##...", "..####..", "..####..", "..#..#..", "........")

        /** Colour by cell, 17 wide and 12 high. */
        val PICTURES: List<(Int, Int) -> Material> = listOf(
            { u, v -> hypot(u - 8.0, v.toDouble()).let { d -> if (d in 4.0..11.0) RAINBOW[(10.99 - d).toInt().coerceIn(0, 6)] else if (v < 2) Material.LIME_CONCRETE else Material.LIGHT_BLUE_CONCRETE } },
            { u, v -> if (CREEPER.getOrNull(9 - v)?.getOrNull(u - 4) == '#') Material.BLACK_CONCRETE else if (u in 4..11 && v in 2..9) Material.LIME_CONCRETE else Material.GREEN_CONCRETE },
            { u, v -> ((u - 8) / 5.0 to (v - 5) / 4.5).let { (x, y) -> (x * x + y * y - 1).let { it * it * it - x * x * y * y * y <= 0 } }.let { if (it) Material.RED_CONCRETE else Material.PINK_CONCRETE } },
            { u, v -> if (hypot(u - 8.0, v - 5.5) > 5.8) Material.LIGHT_BLUE_CONCRETE else if (v == 7 && u in listOf(6, 10) || v == 3 && u in 6..10 || v == 4 && u in listOf(5, 11)) Material.BLACK_CONCRETE else Material.YELLOW_CONCRETE },
        )
    }
}
