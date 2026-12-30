package net.azisaba.jg.plugin.arcade.games

import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random
import net.azisaba.jg.plugin.arcade.Dye
import net.azisaba.jg.plugin.arcade.Gamer
import net.azisaba.jg.plugin.arcade.Match
import net.azisaba.jg.plugin.arcade.MatchContext
import net.azisaba.jg.plugin.arcade.Prop
import net.azisaba.jg.plugin.arcade.Puppet
import net.azisaba.jg.plugin.arcade.Rig
import net.azisaba.jg.plugin.arcade.Stage
import net.azisaba.jg.plugin.arcade.item
import net.azisaba.jg.plugin.arcade.mm
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.entity.Villager
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.potion.PotionEffectType
import org.joml.Matrix4f
import org.joml.Vector3f

/**
 * Three columns of things held up by pins. Pulling a pin drops the lowest one onto the king.
 * Lava and TNT are deadly unless there is water to use up; the gold has to reach him.
 */
class PinPuzzle(val columns: List<List<Thing>>) {
    enum class Thing(val block: Material) { WATER(Material.BLUE_ICE), LAVA(Material.MAGMA_BLOCK), TNT(Material.TNT), GOLD(Material.GOLD_BLOCK) }

    /** The fewest pulls that save the king, or null. */
    fun solution(): List<Int>? {
        val start = List(columns.size) { 0 } to 0
        val seen = hashSetOf(start)
        val queue = ArrayDeque(listOf(start to emptyList<Int>()))
        while (queue.isNotEmpty()) {
            val (state, path) = queue.removeFirst()
            val (pulled, water) = state
            for (c in columns.indices) {
                val thing = columns[c].getOrNull(pulled[c]) ?: continue
                if (thing == Thing.GOLD) return path + c
                val left = if (thing == Thing.WATER) water + 1 else water - 1
                if (left < 0) continue
                val next = pulled.mapIndexed { i, n -> if (i == c) n + 1 else n } to left
                if (seen.add(next)) queue += next to path + c
            }
        }
        return null
    }

    companion object {
        /** A solvable puzzle that takes at least [pulls] pulls. */
        fun random(pulls: Int): PinPuzzle {
            repeat(5000) {
                val things = List(3) { Thing.WATER } + List(5) { if (Random.nextBoolean()) Thing.LAVA else Thing.TNT }
                val columns = things.shuffled().toMutableList().apply { add(2, Thing.GOLD) }.chunked(3).shuffled()
                val puzzle = PinPuzzle(columns)
                if ((puzzle.solution()?.size ?: 0) >= pulls) return puzzle
            }
            // water, lava, water, gold: always there
            return PinPuzzle(listOf(listOf(Thing.WATER, Thing.LAVA, Thing.LAVA), listOf(Thing.TNT, Thing.WATER, Thing.GOLD), listOf(Thing.WATER, Thing.TNT, Thing.TNT)))
        }
    }
}

/** ピン抜き: the king of the ads. Everyone gets the same puzzle; the fastest rescue scores most. */
class PinPull(c: MatchContext) : Match(c) {
    private class Board(val gamer: Gamer, val x: Int) {
        val pulled = IntArray(3)
        var water = 0
        var saved = false
        var rescues = 0
        var spent = 0
        var lockedUntil = 0
        var king: Villager? = null

        /** With the resource pack: a pin and what it holds, for every row of every column. */
        var stage: Stage? = null
        var puppet: Puppet? = null
        val held = List(3) { ArrayList<Pair<Prop, Prop>>() }
    }

    private val boards = LinkedHashMap<Gamer, Board>()
    private var puzzle = PinPuzzle.random(3)
    private var round = 0
    private var until = 0
    private var breakTime = false
    private var began = 0

    init {
        freeze = 3
    }

    override fun build() {}

    override fun spawn(g: Gamer, index: Int, total: Int): Location {
        val x = (index - total / 2) * 14
        boards[g] = Board(g, x)
        build.fill(x - 5, 64, -3, x + 5, 64, 9, Material.POLISHED_ANDESITE)
        build.walls(x - 4, 65, -2, x + 4, 67, 3, Material.BARRIER)
        build.fill(x - 5, 65, 8, x + 5, 75, 8, Material.DEEPSLATE_TILES)
        build.fill(x - 4, 65, 7, x + 4, 68, 7, Material.AIR)
        for (px in listOf(x - 5, x + 5)) build.fill(px, 65, 7, px, 75, 7, Material.GOLD_BLOCK)
        if (dressed(g.player)) boards[g]!!.stage = stage(at(x + 0.5, 65.0, 7.5))
        return at(x + 0.5, 65.0, 0.5, 0f, -20f)
    }

    override fun kit(p: Player, g: Gamer) {
        p.inventory.setItem(0, item(Material.TRIPWIRE_HOOK, "<yellow>見ている列のピンを抜く <gray>(クリック)"))
        p.sendMessage(mm("<gray>氷=水、マグマ=溶岩、TNT=爆発。<white>溶岩とTNTは水1つで消せます。</white>水なしで落とすと王様が死ぬ! 金を王様に届けよう"))
    }

    override fun onStart() = next()

    private fun next() {
        if (round == ROUNDS) return finishByScore()
        round++
        breakTime = false
        puzzle = PinPuzzle.random(minOf(7, 3 + round / 2))
        until = ticks + 45 * 20
        began = ticks
        boards.values.forEach { reset(it) }
        title("<yellow>第${round}問", "<white>王様を助けろ!", 0, 25)
    }

    private fun reset(b: Board) {
        b.pulled.fill(0)
        b.water = 0
        b.saved = false
        b.lockedUntil = 0
        b.king?.remove()
        b.king = world.spawn(at(b.x + 0.5, 65.0, 7.5, 180f), Villager::class.java) {
            it.setAI(false)
            it.isSilent = true
            it.equipment.setHelmet(ItemStack(Material.GOLDEN_HELMET))
            it.customName(mm("<gold>王様"))
        }
        b.stage?.let { return furnish(b, it) }
        draw(b)
    }

    private fun furnish(b: Board, s: Stage) {
        s.clear()
        b.held.forEach { it.clear() }
        s.instead(b.king!!)
        s.prop("castle").pose(Matrix4f().translate(0f, 5.5f, 0.35f).scale(3f, 11f / 3, 1f))
        s.prop("throne").pose(Matrix4f().translate(0f, 0.62f, 0.1f).scale(1.25f))
        b.puppet = Puppet(s, Rig.KING, 1.15f)
        for (c in 0..2) for (row in 0..2) hang(b, s, c, row)
    }

    private fun side(c: Int) = (1 - c) * 3f
    private fun pin(c: Int, row: Int, out: Float): Matrix4f = Matrix4f().translate(side(c) + (if (c == 0) out else if (c == 2) -out else 0f), 4.35f + row * 2, -0.25f - if (c == 1) out * 0.5f else 0f).rotateY(if (c == 2) 0f else PI.toFloat()).scale(0.95f)
    private fun load(c: Int, height: Float): Matrix4f = Matrix4f().translate(side(c), height + 0.55f, -0.25f)

    private fun hang(b: Board, s: Stage, c: Int, row: Int) {
        val thing = puzzle.columns[c].getOrNull(b.pulled[c] + row) ?: return
        val pin = s.prop("pin")
        val drop = s.prop("drop_${thing.name.lowercase()}")
        b.held[c] += pin to drop
        pin.pose(pin(c, row, 3f).scale(0.01f))
        drop.pose(load(c, 4.6f + row * 2).scale(0.01f))
        later(1) {
            pin.pose(pin(c, row, 0f), 5)
            drop.pose(load(c, 4.6f + row * 2), 5)
        }
    }

    /** The lowest pin of [c] comes out, its load falls to the king, and the others move up behind. */
    private fun fall(b: Board, s: Stage, c: Int, then: () -> Unit) {
        val (pin, drop) = b.held[c].removeAt(0)
        pin.pose(pin(c, 0, 4f), 5)
        later(2) { drop.pose(load(c, 1.2f).setTranslation(side(c) * 0.35f, 2.2f, -0.5f), 6) }
        later(8) {
            s.drop(pin)
            s.drop(drop)
            then()
        }
        b.held[c].forEachIndexed { row, (p, d) ->
            later(5) {
                p.pose(pin(c, row, 0f), 6)
                d.pose(load(c, 4.6f + row * 2), 6)
            }
        }
        val round = round
        later(8) { if (round == this.round && b.held[c].size == 2) hang(b, s, c, 2) }
    }

    private fun draw(b: Board) {
        for (c in 0..2) for (row in 0..2) {
            val x = b.x + (1 - c) * 3 // looking along +z, the first column is on the left
            val thing = puzzle.columns[c].getOrNull(b.pulled[c] + row)
            build.set(x, 70 + row * 2, 7, thing?.block ?: Material.AIR)
            build.set(x, 69 + row * 2, 7, if (thing == null) Material.AIR else Material.IRON_CHAIN)
        }
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = pull(g)
    override fun onSwing(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = pull(g)

    private fun pull(g: Gamer) {
        val b = boards[g] ?: return
        if (breakTime || b.saved || ticks < b.lockedUntil) return
        val eye = g.player.eyeLocation
        val dir = eye.direction
        if (dir.z < 0.2) return
        val x = eye.x + dir.x * (7.5 - eye.z) / dir.z - b.x - 0.5
        pull(b, if (x > 1.5) 0 else if (x < -1.5) 2 else 1)
    }

    private fun pull(b: Board, column: Int) {
        val p = b.gamer.player
        val thing = puzzle.columns[column].getOrNull(b.pulled[column]) ?: return
        b.pulled[column]++
        p.playSound(p.location, Sound.BLOCK_CHAIN_BREAK, 1f, 1.2f)
        val s = b.stage
        if (s == null) {
            b.lockedUntil = ticks + 6
            draw(b)
            return arrive(b, thing)
        }
        // it is decided when it lands
        b.lockedUntil = ticks + 12
        val round = round
        fall(b, s, column) { if (round == this.round && !breakTime && b.gamer.id in gamers) arrive(b, thing) }
    }

    private fun arrive(b: Board, thing: PinPuzzle.Thing) {
        val p = b.gamer.player
        val at = at(b.x + 0.5, 66.5, 7.0)
        when (thing) {
            PinPuzzle.Thing.GOLD -> {
                b.saved = true
                b.puppet?.act(Puppet.Action.CHEER)
                b.spent += ticks - began
                if (++b.rescues == ROUNDS) submit(b.gamer, b.spent * 50L)
                val rank = boards.values.count { it.saved }
                b.gamer.point(maxOf(1, 6 - rank), "救出成功!")
                tell("<yellow>${b.gamer.name}</yellow> <gray>が王様を救出! (${rank}番目)")
                firework(at, org.bukkit.Color.YELLOW)
            }
            PinPuzzle.Thing.WATER -> {
                b.water++
                world.spawnParticle(Particle.SPLASH, at, 40, 1.0, 0.5, 0.2)
                p.sendActionBar(mm("<aqua>水 ×${b.water}"))
            }
            else -> if (b.water > 0) {
                b.water--
                p.playSound(p.location, Sound.BLOCK_LAVA_EXTINGUISH, 1f, 1f)
                p.sendActionBar(mm("<green>水で防いだ! <aqua>水 ×${b.water}"))
            } else {
                world.spawnParticle(if (thing == PinPuzzle.Thing.TNT) Particle.EXPLOSION else Particle.LAVA, at, 12, 0.6, 0.4, 0.1)
                p.playSound(p.location, if (thing == PinPuzzle.Thing.TNT) Sound.ENTITY_GENERIC_EXPLODE else Sound.ENTITY_VILLAGER_DEATH, 1f, 1f)
                p.showTitle(titleOf("<red><bold>FAIL", "<gray>3秒後にやり直し", 0, 40))
                if (b.stage == null) b.king?.remove()
                b.puppet?.act(Puppet.Action.HURT)
                b.lockedUntil = ticks + 60
                val now = round
                later(59) { if (round == now && !breakTime && b.gamer.id in gamers) reset(b) }
            }
        }
    }

    override fun onTick() {
        if (ticks % 2 == 0) for (b in boards.values) b.puppet?.update(at(b.x + 0.5, 65.45, 7.35, 180f), 2)
        if (breakTime) {
            if (ticks >= until) next()
        } else if (ticks >= until || boards.values.all { it.saved }) {
            breakTime = true
            until = ticks + 50
            tell("<gray>正解の一例: <white>" + puzzle.solution().orEmpty().joinToString("→") { listOf("左", "中", "右")[it] })
        }
    }

    override fun onLeave(g: Gamer) {
        val b = boards.remove(g) ?: return
        b.king?.remove()
        b.stage?.clear()
    }

    override fun onEntityDamage(target: Entity, attacker: Gamer?, e: EntityDamageEvent) {
        e.isCancelled = true
    }

    override fun onTimeUp() = finishByScore()
    override fun sidebar(g: Gamer) = listOf("<gray>第 <white>$round/$ROUNDS<gray> 問") + ranking()

    private companion object {
        const val ROUNDS = 6
    }

    override val showsTotal get() = false
    override fun phase() = if (breakTime) null else Phase("第${round}問", until - ticks)
}

/** 街を飲み込む穴: walk over a city as a hole; it grows with what it swallowed, rivals included. */
class HoleCity(c: MatchContext) : Match(c) {
    private val half = 34
    private val heights = Array(half * 2 + 1) { IntArray(half * 2 + 1) }
    private val holes = HashMap<Gamer, BlockDisplay>()

    init {
        freeze = 3
        respawns = true
    }

    override val spectate: Location get() = at(0.5, 95.0, 0.5, 0f, 80f)

    override fun build() {
        build.fill(-half, 64, -half, half, 64, half) { x, _, z -> if (Math.floorMod(x, 9) < 3 || Math.floorMod(z, 9) < 3) Material.GRAY_CONCRETE else Material.LIGHT_GRAY_CONCRETE }
        build.walls(-half - 1, 65, -half - 1, half + 1, 90, half + 1, Material.BARRIER)
        val walls = listOf(Material.BRICKS, Material.WHITE_CONCRETE, Material.SANDSTONE, Material.LIGHT_BLUE_CONCRETE, Material.QUARTZ_BLOCK, Material.ORANGE_TERRACOTTA)
        for (bx in -half + 1..half - 6) for (bz in -half + 1..half - 6) {
            if (Math.floorMod(bx, 9) != 3 || Math.floorMod(bz, 9) != 3) continue
            if (hypot(bx + 3.0, bz + 3.0) < 6) continue
            val m = walls.random()
            // taller towards the middle
            val height = maxOf(2, Random.nextInt(2, 6) + ((half - hypot(bx + 3.0, bz + 3.0)) / 5).toInt())
            when (Random.nextInt(4)) {
                0 -> for (x in bx..bx + 4 step 2) for (z in bz..bz + 4 step 2) column(x, z, Random.nextInt(1, 4)) { h -> if (h == 1) Material.OAK_LOG else Material.OAK_LEAVES }
                else -> for (x in bx..bx + 4) for (z in bz..bz + 4) column(x, z, height) { h -> if (h % 2 == 0 && (x + z) % 2 == 0) Material.LIGHT_BLUE_STAINED_GLASS else m }
            }
        }
        // cars, barrels and lamps on the streets, to begin with
        repeat(500) {
            val x = Random.nextInt(-half, half + 1)
            val z = Random.nextInt(-half, half + 1)
            if (heights[x + half][z + half] == 0) column(x, z, 1) { listOf(Material.BARREL, Material.RED_CONCRETE, Material.YELLOW_CONCRETE, Material.HAY_BLOCK, Material.MELON).random() }
        }
    }

    private fun column(x: Int, z: Int, height: Int, m: (Int) -> Material) {
        heights[x + half][z + half] = height
        for (h in 1..height) build.set(x, 64 + h, z, m(h))
    }

    private fun corner(): Location = at(listOf(-1, 1).random() * Random.nextInt(18, half - 2) + 0.5, 66.0, listOf(-1, 1).random() * Random.nextInt(18, half - 2) + 0.5)

    override fun spawn(g: Gamer, index: Int, total: Int): Location = clear(corner())

    /** Makes room to stand. */
    private fun clear(l: Location): Location {
        for (x in l.blockX - 1..l.blockX + 1) for (z in l.blockZ - 1..l.blockZ + 1) swallow(x, z)
        return l.apply { y = 65.0 }
    }

    override fun kit(p: Player, g: Gamer) {
        p.sendMessage(mm("<gray>小さいうちは低い物から。自分より小さい穴はプレイヤーごと飲み込めます"))
    }

    private fun radius(g: Gamer) = minOf(7.5, 1.3 + sqrt(g.score.toDouble()) * 0.09)

    override fun onStart() = active.forEach { g ->
        holes[g] = world.spawn(g.player.location.apply { yaw = 0f; pitch = 0f }, BlockDisplay::class.java) {
            it.block = Material.BLACK_CONCRETE.createBlockData()
            it.teleportDuration = 1
        }
        stage.instead(holes.getValue(g))
        pits[g] = stage.prop("pit", at = g.player.location)
        resize(g)
    }

    private val pits = HashMap<Gamer, Prop>()
    private val stage by lazy { stage(at(0.5, 65.0, 0.5)) }
    private fun pit(g: Gamer, over: Int) = pits[g]?.pose(Matrix4f().translate(0f, 0.06f, 0f).rotateY(-ticks * 0.05f).scale(radius(g).toFloat() * 2, 1f, radius(g).toFloat() * 2), over)

    private fun resize(g: Gamer) {
        val r = radius(g).toFloat()
        pit(g, 5)
        holes[g]?.let { it.transformation = it.transformation.apply { scale.set(Vector3f(r * 1.8f, 0.03f, r * 1.8f)); translation.set(-r * 0.9f, 0.02f, -r * 0.9f) } }
    }

    /** Removes a column; returns how many blocks it had. */
    private fun swallow(x: Int, z: Int): Int {
        if (x !in -half..half || z !in -half..half) return 0
        val h = heights[x + half][z + half]
        if (h == 0) return 0
        heights[x + half][z + half] = 0
        for (y in 1..h) build.set(x, 64 + y, z, Material.AIR)
        return h
    }

    override fun onTick() {
        for (g in active) {
            val l = g.player.location
            holes[g]?.teleport(at(l.x, 65.0, l.z))
            pits[g]?.move(at(l.x, 65.0, l.z), 1)
            if (ticks % 10 == 0) pit(g, 10)
            if (ticks % 2 != 0) continue
            val r = radius(g)
            val reach = r.toInt() + 1
            var eaten = 0
            for (x in l.blockX - reach..l.blockX + reach) for (z in l.blockZ - reach..l.blockZ + reach) {
                if (hypot(x + 0.5 - l.x, z + 0.5 - l.z) > r) continue
                if (x !in -half..half || z !in -half..half || heights[x + half][z + half] > r * 2.2) continue
                eaten += swallow(x, z)
            }
            if (eaten > 0) {
                g.score += eaten
                resize(g)
                world.spawnParticle(Particle.SMOKE, l, 8, r / 2, 0.2, r / 2, 0.01)
                g.player.playSound(l, Sound.ENTITY_GENERIC_EAT, 0.6f, maxOf(0.5f, 1.6f - r.toFloat() / 6))
                g.player.sendActionBar(mm("<yellow>${g.score} <gray>大きさ <white>${"%.1f".format(r)}"))
            }
            val prey = active.firstOrNull { it !== g && radius(it) * 1.2 < r && it.player.noDamageTicks <= 0 && hypot(it.player.x - l.x, it.player.z - l.z) < r } ?: continue
            g.score += prey.score / 2
            prey.score /= 2
            resize(prey)
            resize(g)
            kill(prey, g)
        }
    }

    override fun onDeath(g: Gamer, killer: Gamer?) = respawn(g, 2) { clear(corner()) }

    override fun onLeave(g: Gamer) {
        holes.remove(g)?.remove()
        pits.remove(g)?.let { stage.drop(it) }
    }

    override fun sidebar(g: Gamer) = ranking("")
}

/** チキンレース: slide towards a cliff and stop as close to the edge as possible. */
class ChickenRace(c: MatchContext) : Match(c) {
    private var edge = 40
    private var round = 0
    private var until = 0
    private var running = false
    private val fallen = HashSet<Gamer>()

    init {
        voidY = 58.0
    }

    override val spectate: Location get() = at(14.0, 72.0, 30.0, 90f, 25f)

    override fun build() {
        build.fill(-9, 64, -6, 9, 64, 0, Material.QUARTZ_BLOCK)
        build.walls(-10, 65, -7, 10, 68, 80, Material.BARRIER)
    }

    private fun start(i: Int) = at(i % 9 * 2 - 7.5, 65.0, -2.5 - i / 9)
    override fun spawn(g: Gamer, index: Int, total: Int) = start(index)
    override fun onStart() = next()

    private fun next() {
        if (round == ROUNDS) return finishByScore()
        round++
        running = true
        fallen.clear()
        build.fill(-9, 64, 1, 9, 64, 62, Material.AIR)
        edge = Random.nextInt(24, 48)
        build.fill(-9, 64, 1, 9, 64, edge, Material.BLUE_ICE)
        build.fill(-9, 65, 1, 9, 67, 1, Material.RED_STAINED_GLASS)
        active.forEachIndexed { i, g ->
            g.player.teleport(start(i))
            g.player.effect(PotionEffectType.SPEED, -1, 2)
        }
        title("<yellow>ラウンド $round", "<white>崖のギリギリで止まれ!", 0, 40)
        until = ticks + 260
        later(60) {
            build.fill(-9, 65, 1, 9, 67, 1, Material.AIR)
            sound(Sound.BLOCK_NOTE_BLOCK_PLING, 2f)
            title("<green><bold>走れ!", "", 0, 15)
        }
    }

    override fun onTick() {
        if (ticks < until) return
        if (!running) return next()
        running = false
        until = ticks + 70
        val order = active.filter { it !in fallen && it.player.z > 1 }.sortedByDescending { it.player.z }
        if (order.isEmpty()) tell("<yellow>全員落ちた、または動かなかった!")
        order.forEachIndexed { i, g ->
            val gap = edge + 1 - g.player.z
            tell("<yellow>${i + 1}位</yellow> ${g.name} <gray>崖まで ${"%.2f".format(maxOf(0.0, gap))}m")
            g.point(maxOf(1, 5 - i) + if (gap < 0.5) 3 else 0, if (gap < 0.5) "ギリギリボーナス!" else "")
        }
    }

    override fun onFall(g: Gamer) {
        if (fallen.add(g)) tell("<red>${g.name}</red> <gray>は崖から落ちた…")
        g.player.teleport(start(0))
        g.player.velocity = org.bukkit.util.Vector()
    }

    /** Those who fell wait at the start. */
    override fun onMove(g: Gamer, from: Location, to: Location) {
        if (g in fallen && to.z > 1) g.player.teleport(start(0))
    }

    override fun sidebar(g: Gamer) = listOf("<gray>ラウンド <white>$round/$ROUNDS") + ranking()

    private companion object {
        const val ROUNDS = 5
    }

    override val showsTotal get() = false
    override fun phase() = if (running) Phase("判定まで", until - ticks) else null
}

/** ブタ競馬: bet on pigs; the slow ones pay better. */
class PigDerby(c: MatchContext) : Match(c) {
    private class Runner(val dye: Dye, val z: Double) {
        var speed = 0.0
        var odds = 2
        var x = START_X
        var body: org.bukkit.entity.Pig? = null
        var sign: org.bukkit.entity.TextDisplay? = null

        /** The body with its jockey, and the legs. */
        var racer: List<Prop> = emptyList()
        var stride = 0f
    }

    private val pigs = listOf(Dye.RED, Dye.BLUE, Dye.LIME, Dye.YELLOW, Dye.PINK).mapIndexed { i, d -> Runner(d, i * 2.0 + 0.5) }
    private val bets = HashMap<Gamer, IntArray>()

    /** What everybody had before betting. */
    private val purse = HashMap<Gamer, Int>()
    private var round = 0
    private var racing = false
    private var until = 0

    override val spectate: Location get() = at(0.5, 74.0, -10.0, 0f, 35f)

    override fun build() {
        build.fill(-18, 64, -1, 18, 64, 10) { x, _, _ -> if (x == 15) Material.WHITE_CONCRETE else Material.GRASS_BLOCK }
        for (z in listOf(-1, 11)) build.fill(-18, 65, z, 18, 65, z, Material.OAK_FENCE)
        build.fill(-14, 66, -9, 14, 66, -3, Material.SPRUCE_PLANKS)
        build.walls(-15, 66, -10, 15, 69, -2, Material.BARRIER)
        pigs.forEach { r ->
            r.sign = world.spawn(at(-17.0, 67.0, r.z), org.bukkit.entity.TextDisplay::class.java) { it.billboard = org.bukkit.entity.Display.Billboard.CENTER }
        }
    }

    override fun spawn(g: Gamer, index: Int, total: Int): Location {
        g.score = 100
        return at(index % 13 * 2 - 11.5, 67.0, -5.5 - index / 13)
    }

    override fun onStart() {
        pigs.forEach { r -> r.racer = listOf("racer_body", "racer_front", "racer_back").map { stage.prop(it, r.dye.color, at(r.x, 65.0, r.z)) } }
        open()
    }

    private val stage by lazy { stage(at(0.5, 65.0, 0.5)) }

    /** Galloping to the right; [ran] since the last time. */
    private fun gallop(r: Runner, ran: Double) {
        r.stride += (ran * 3.4).toFloat()
        val up = kotlin.math.abs(kotlin.math.sin(r.stride)) * minOf(1.0, ran * 6).toFloat()
        val swing = kotlin.math.sin(r.stride) * minOf(1.0, ran * 5).toFloat() * 0.8f
        val body = Matrix4f().rotateY((-PI / 2).toFloat()).scale(1.15f).translate(0f, up * 0.16f, 0f)
        r.racer.forEachIndexed { i, p ->
            p.move(at(r.x, 65.0, r.z), 2)
            // legs turn around the hips, 6.5 pixels up
            val hip = if (i == 1) -0.46f else 0.33f
            p.pose(if (i == 0) Matrix4f(body).rotateX(-swing * 0.12f).translate(0f, 0.5f, 0f) else Matrix4f(body).translate(0f, 0.41f, hip).rotateX(if (i == 1) swing else -swing).translate(0f, 0.09f, -hip), 2)
        }
    }

    private var ran = DoubleArray(0)

    private fun open() {
        if (round == ROUNDS) return finishByScore()
        round++
        racing = false
        until = ticks + 260
        bets.clear()
        pigs.forEach { it.speed = Random.nextDouble(0.94, 1.06) }
        // fair odds, from racing them in the head a few hundred times
        val wins = IntArray(pigs.size)
        repeat(TRIALS) {
            val x = DoubleArray(pigs.size) { START_X }
            while (x.none { it >= FINISH_X }) for (i in pigs.indices) x[i] += step(pigs[i])
            wins[x.indices.maxBy { x[it] }]++
        }
        pigs.forEachIndexed { i, r -> r.odds = (TRIALS.toDouble() / maxOf(1, wins[i])).roundToInt().coerceIn(2, 50) }
        pigs.forEach { r ->
            r.x = START_X
            r.body?.remove()
            r.body = world.spawn(at(r.x, 65.0, r.z, -90f), org.bukkit.entity.Pig::class.java) {
                it.setAI(false)
                it.isSilent = true
                it.customName(mm("<${r.dye.tag}>${r.dye.label}ブタ"))
                it.isCustomNameVisible = true
            }
            stage.instead(r.body!!)
            gallop(r, 0.0)
            r.sign?.text(mm("<${r.dye.tag}><bold>${r.dye.label}ブタ</bold> <white>${r.odds}倍"))
        }
        tell("<gold>第${round}レース <gray>賭けてください! " + pigs.joinToString(" ") { "<${it.dye.tag}>${it.dye.label}</${it.dye.tag}><white>${it.odds}倍</white>" })
        active.forEach { g ->
            // broke players get pocket money
            if (g.score < 10) g.score = 10
            purse[g] = g.score
            pigs.forEachIndexed { i, r -> g.player.inventory.setItem(i, item(r.dye.wool, "<${r.dye.tag}>${r.dye.label}ブタ ${r.odds}倍 <gray>(クリックで所持金の1/8を賭ける、4回まで)")) }
        }
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = bet(g, item)
    override fun onSwing(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = bet(g, item)

    /** Pigs lose interest, or suddenly remember something. */
    private fun step(r: Runner) = r.speed * 0.17 * STEPS[Random.nextInt(STEPS.size)]

    private val lastBet = HashMap<Gamer, Int>()

    private fun bet(g: Gamer, item: ItemStack?) {
        val i = pigs.indexOfFirst { it.dye.wool == item?.type }
        if (racing || i < 0 || g.score <= 0 || ticks - (lastBet[g] ?: -99) < 5) return
        lastBet[g] = ticks
        val had = purse[g] ?: return
        val stake = maxOf(1, had / 8)
        // at most half of it in one race, so nobody is ruined at once
        if ((bets[g]?.sum() ?: 0) + stake > had / 2) return g.player.sendActionBar(mm("<red>1レースに賭けられるのは所持金の半分までです"))
        g.score -= stake
        bets.getOrPut(g) { IntArray(pigs.size) }[i] += stake
        g.player.sendActionBar(mm("<${pigs[i].dye.tag}>${pigs[i].dye.label}ブタ <white>に合計 ${bets.getValue(g)[i]}枚"))
        g.player.playSound(g.player.location, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 0.8f)
    }

    override fun onTick() {
        if (!racing) {
            if (ticks < until) return
            racing = true
            title("<green><bold>スタート!", "", 0, 20)
            return
        }
        if (until > ticks) return
        for (r in pigs) {
            r.x += step(r)
            r.body?.teleport(at(r.x, 65.0, r.z, -90f))
        }
        if (ticks % 2 == 0) {
            pigs.forEachIndexed { i, r -> gallop(r, (r.x - ran.getOrElse(i) { r.x }).coerceAtLeast(0.0)) }
            ran = DoubleArray(pigs.size) { pigs[it].x }
        }
        if (ticks % 6 == 0) sound(Sound.ENTITY_PIG_STEP, 1f)
        val first = pigs.filter { it.x >= FINISH_X }.maxByOrNull { it.x } ?: return
        tell("<gold>1着は <${first.dye.tag}><bold>${first.dye.label}ブタ</bold></${first.dye.tag}> <white>(${first.odds}倍)!")
        firework(at(15.0, 67.0, first.z), first.dye.color)
        for ((g, stakes) in bets) {
            if (g.id !in gamers) continue
            val won = stakes[pigs.indexOf(first)] * first.odds
            if (won > 0) g.point(won, "枚 的中!") else g.player.sendActionBar(mm("<red>ハズレ…"))
        }
        bets.clear()
        racing = false
        until = ticks + 60
        later(59) { open() }
    }

    override fun onEntityDamage(target: Entity, attacker: Gamer?, e: EntityDamageEvent) {
        e.isCancelled = true
    }

    override fun onFall(g: Gamer) {
        g.player.teleport(at(0.5, 67.0, -5.5))
    }

    override fun sidebar(g: Gamer) = listOf("<gray>第 <white>$round/$ROUNDS<gray> レース") + ranking("枚")

    private companion object {
        const val START_X = -16.0
        const val FINISH_X = 15.0
        const val TRIALS = 400
        val STEPS = doubleArrayOf(0.0, 0.0, 0.6, 1.0, 1.6, 3.2)
        const val ROUNDS = 5
    }

    override val showsTotal get() = false
    override fun phase() = if (racing) null else Phase("出走まで", until - ticks)
}
