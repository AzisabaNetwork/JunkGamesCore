package net.azisaba.jg.plugin.arcade.games

import io.papermc.paper.datacomponent.item.ResolvableProfile
import kotlin.math.abs
import kotlin.random.Random
import net.azisaba.jg.plugin.arcade.Dye
import net.azisaba.jg.plugin.arcade.Gamer
import net.azisaba.jg.plugin.arcade.Match
import net.azisaba.jg.plugin.arcade.MatchContext
import net.azisaba.jg.plugin.arcade.MatchState
import net.azisaba.jg.plugin.arcade.Prop
import net.azisaba.jg.plugin.arcade.item
import net.azisaba.jg.plugin.arcade.mm
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.attribute.Attribute
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Display
import org.bukkit.entity.Entity
import org.bukkit.entity.Husk
import org.bukkit.entity.Mannequin
import org.bukkit.entity.Player
import org.bukkit.entity.TextDisplay
import org.bukkit.event.entity.EntityDamageEvent
import org.joml.Matrix4f
import org.joml.Vector3f

/** What a gate does to a crowd. */
data class GateOp(val kind: Kind, val n: Int) {
    enum class Kind { ADD, TIMES, DIVIDE }

    fun apply(count: Int): Int = when (kind) {
        Kind.ADD -> count + n
        Kind.TIMES -> count * n
        Kind.DIVIDE -> count / n
    }.coerceIn(0, MAX)

    /** Shots only move plain numbers; factors stay. */
    fun shot(power: Int): GateOp = if (kind == Kind.ADD) copy(n = minOf(MAX, n + power)) else this

    val good: Boolean get() = kind == Kind.TIMES || kind == Kind.ADD && n >= 0
    val label: String get() = when (kind) {
        Kind.ADD -> if (n >= 0) "+$n" else "−${-n}"
        Kind.TIMES -> "×$n"
        Kind.DIVIDE -> "÷$n"
    }

    companion object {
        const val MAX = 9999
    }
}

/**
 * 仲間を増やせ!: the left-or-right crowd game of the ads, in first person. Gates and enemies come
 * towards the players, who aim (firing is automatic) and step left or right.
 *
 * The twist: everybody sees the size of every crowd except their own. Whether ×2 beats +30 has to
 * be remembered, or counted by turning round to the crowd, with no one shooting meanwhile. At the
 * end a tower as high as the crowd lifts everyone up.
 */
class CrowdRun(c: MatchContext) : Match(c) {
    /** Something coming down a lane. Shared by gates and enemies. */
    private abstract inner class Incoming(val lane: Lane) {
        var z = FAR
        val entities = ArrayList<Entity>()

        /** Models of the same, which move along. */
        val props = ArrayList<Prop>()
        private var gone = false

        protected fun prop(model: String, x: Double, dz: Double = 0.0, color: Color? = null): Prop = stage.prop(model, color, at(lane.x + x, 65.0, z + dz)).also { props += it }

        /** Hit by a shot at [x], relative to the middle of the lane. */
        abstract fun shot(x: Double, power: Int): Boolean
        abstract fun arrive()

        fun advance(speed: Double) {
            z -= speed
            entities.forEach { it.teleport(it.location.apply { z -= speed }) }
            props.forEach { it.move(it.display.location.apply { z -= speed }, 2) }
        }

        open fun remove() {
            entities.forEach { it.remove() }
            if (gone) return
            gone = true
            props.forEach { stage.drop(it) }
        }

        protected fun label(x: Double, y: Double, text: String, size: Float): TextDisplay = world.spawn(at(lane.x + x, y, z - 0.4), TextDisplay::class.java) {
            it.text(mm(text))
            it.billboard = Display.Billboard.CENTER
            it.backgroundColor = Color.fromARGB(0, 0, 0, 0)
            it.isShadowed = true
            it.transformation = it.transformation.apply { scale.set(size) }
            it.teleportDuration = 2
        }.also { entities += it }
    }

    private inner class Gates(lane: Lane, val ops: Array<GateOp>, val secret: Int) : Incoming(lane) {
        private val panels = ops.indices.map { i ->
            world.spawn(at(lane.x + side(i) * 2.25 - 2.1, 65.0, z), BlockDisplay::class.java) {
                it.transformation = it.transformation.apply { scale.set(Vector3f(4.2f, 3.4f, 0.15f)) }
                it.teleportDuration = 2
            }.also { entities += it }
        }
        private val frames = panels.mapIndexed { i, panel ->
            stage.instead(panel)
            prop("gate", side(i) * 2.25).also { it.pose(Matrix4f().translate(0f, 0.72f, 0f).scale(1.44f)) }
        }
        private val labels = ops.indices.map { label(side(it) * 2.25, 65.9, "", 4f) }

        init {
            ops.indices.forEach { show(it) }
        }

        private fun side(i: Int) = if (i == 0) 1 else -1 // looking along +z, left is +x

        private fun show(i: Int) {
            val op = ops[i]
            panels[i].block = (if (i == secret) Material.PURPLE_STAINED_GLASS else if (op.good) Material.LIGHT_BLUE_STAINED_GLASS else Material.RED_STAINED_GLASS).createBlockData()
            frames[i].paint(Color.fromRGB(if (i == secret) 0xB060FF else if (op.good) 0x3C9CFF else 0xFF4A4A))
            labels[i].text(mm(if (i == secret) "<light_purple><bold>?" else "<white><bold>${op.label}"))
        }

        override fun shot(x: Double, power: Int): Boolean {
            val i = if (x >= 0) 0 else 1
            ops[i] = ops[i].shot(power)
            show(i)
            return true
        }

        override fun arrive() {
            val p = lane.gamer.player
            val op = ops[if (p.x >= lane.x) 0 else 1]
            change(lane, op.apply(lane.gamer.score))
            p.showTitle(titleOf(if (op.good) "<aqua><bold>${op.label}" else "<red><bold>${op.label}", "", 0, 15))
            p.playSound(p.location, if (op.good) Sound.ENTITY_PLAYER_LEVELUP else Sound.ENTITY_VILLAGER_NO, 1f, 1.4f)
        }
    }

    private inner class Horde(lane: Lane, var hp: Int) : Incoming(lane) {
        private val middle = Random.nextDouble(-2.5, 2.5)
        private val text = label(middle, 67.4, "<red><bold>$hp", 3f)

        init {
            repeat(6) { i ->
                entities += world.spawn(at(lane.x + middle + (i % 3 - 1) * 0.8, 65.0, z + i / 3 * 0.9, 180f), Husk::class.java) {
                    it.setAdult()
                    it.setAI(false)
                    it.setGravity(false)
                    it.isSilent = true
                    it.isCollidable = false
                }.also { stage.instead(it) }
                prop("goblin", middle + (i % 3 - 1) * 0.85, i / 3 * 0.95)
            }
            hop()
        }

        private var steps = 0

        /** They jump along, each in its own time. */
        private fun hop() {
            if (props.none { it.display.isValid }) return
            steps++
            props.forEachIndexed { i, p ->
                val up = (steps + i) % 2 == 0
                p.pose(Matrix4f().translate(0f, 0.68f + if (up) 0.3f else 0f, 0f).rotateZ(if (up) 0.14f else -0.14f).scale(1.35f, if (up) 1.4f else 1.25f, 1.35f), 5)
            }
            later(5) { hop() }
        }

        override fun shot(x: Double, power: Int): Boolean {
            if (abs(x - middle) > 1.6) return false
            hp -= power
            text.text(mm("<red><bold>${maxOf(0, hp)}"))
            world.spawnParticle(Particle.CRIT, lane.x + x, 66.0, z, 4, 0.2, 0.3, 0.1)
            return true
        }

        /** Whatever was not shot down takes as many with it. */
        override fun arrive() {
            val p = lane.gamer.player
            p.showTitle(titleOf("<red><bold>−$hp", "<gray>敵とぶつかった!", 0, 20))
            p.playSound(p.location, Sound.ENTITY_ZOMBIE_ATTACK_IRON_DOOR, 0.6f, 0.8f)
            change(lane, lane.gamer.score - hp)
        }
    }

    private class Lane(val gamer: Gamer, val x: Double, val dye: Dye) {
        val crowd = ArrayList<Mannequin>()
        val coming = ArrayList<Incoming>()

        /** Added to the next horde by rivals. */
        var trouble = 0
    }

    private val lanes = LinkedHashMap<Gamer, Lane>()
    private val stage by lazy { stage(at(0.5, 65.0, 0.5)) }
    private var wave = 0
    private var nextWave = 0

    /** The wave whose first gate hides what it does. */
    private var secretWave = 0
    private var tower = -1

    init {
        freeze = 3
    }

    override val spectate: Location get() = at(0.5, 74.0, -14.0, 0f, 25f)

    override fun build() {}

    override fun spawn(g: Gamer, index: Int, total: Int): Location {
        val x = (index - (total - 1) / 2.0) * 12
        val middle = Math.floor(x).toInt()
        val dye = Dye.entries[index % 8]
        lanes[g] = Lane(g, middle + 0.5, dye)
        build.fill(middle - 4, 64, -18, middle + 4, 64, FAR.toInt()) { px, _, z -> if (px == middle) dye.block("CONCRETE") else if (z in -1..2) Material.SMOOTH_QUARTZ else Material.LIGHT_GRAY_CONCRETE }
        // the booth: only left and right matter
        build.walls(middle - 5, 65, -2, middle + 5, 67, 3, Material.BARRIER)
        return at(middle + 0.5, 65.0, 0.5)
    }

    override fun kit(p: Player, g: Gamer) {
        p.inventory.setItem(0, item(Material.CROSSBOW, "<yellow>狙うだけで自動で撃つ"))
        p.sendMessage(mm("<yellow>自分の仲間の人数は自分には見えません!</yellow> <gray>最初は${START}人。足し算を覚えておくか、振り返って数えよう（大きい人は10人分、もっと大きい人は100人分）"))
    }

    override fun onStart() {
        lanes.values.forEach { change(it, START) }
        nextWave = freeze * 20 + 10
    }

    // ---------------------------------------------------------------- the crowd

    private fun change(lane: Lane, count: Int) {
        lane.gamer.score = count.coerceIn(0, GateOp.MAX)
        muster(lane)
    }

    /** One body per digit unit, growing with its place, so that the crowd can really be counted. */
    private fun muster(lane: Lane) {
        lane.crowd.forEach { it.remove() }
        lane.crowd.clear()
        var rest = lane.gamer.score
        for ((size, z) in listOf(0.7 to -3.5, 1.2 to -6.0, 2.0 to -9.5, 2.8 to -14.0)) {
            repeat(rest % 10) { i ->
                lane.crowd += world.spawn(at(lane.x + (i % 5 - 2) * 1.7, 65.0, z - i / 5 * size), Mannequin::class.java) {
                    it.profile = ResolvableProfile.resolvableProfile(lane.gamer.player.playerProfile)
                    it.isImmovable = true
                    it.description = null
                    it.isSilent = true
                    it.getAttribute(Attribute.SCALE)?.baseValue = size
                }
            }
            rest /= 10
        }
    }

    // ---------------------------------------------------------------- waves

    private fun playing() = lanes.values.filter { it.gamer.alive }

    private fun send() {
        wave++
        // everything is measured by the middle of the field, and the same for all
        val base = maxOf(6, playing().map { it.gamer.score }.sorted().let { it[it.size / 2] })
        if (wave % 3 == 0) {
            val hp = maxOf(3, (base * Random.nextDouble(0.7, 1.3 + wave * 0.03)).toInt())
            playing().forEach { lane ->
                // those far behind meet fewer, so that one bad gate is not the end
                val bearable = maxOf(1, (lane.gamer.score * Random.nextDouble(0.6, 0.95)).toInt())
                lane.coming += Horde(lane, minOf(hp, bearable) + lane.trouble)
                lane.trouble = 0
            }
            return
        }
        fun about(low: Double, high: Double) = maxOf(1, (base * Random.nextDouble(low, high)).toInt())
        val pair = when (Random.nextInt(if (wave < 3) 4 else 5)) {
            0, 1 -> listOf(GateOp(GateOp.Kind.TIMES, 2), GateOp(GateOp.Kind.ADD, about(0.3, 1.0)))
            // nothing but losses, unless the number is shot up in time
            4 -> listOf(GateOp(GateOp.Kind.DIVIDE, 2), GateOp(GateOp.Kind.ADD, -about(0.3, 0.9)))
            3 -> listOf(GateOp(GateOp.Kind.ADD, about(0.1, 0.5)), GateOp(GateOp.Kind.ADD, -about(0.1, 0.4)))
            else -> listOf(listOf(GateOp(GateOp.Kind.TIMES, 3), GateOp(GateOp.Kind.ADD, about(0.5, 1.0)), GateOp(GateOp.Kind.DIVIDE, 2)).random(), GateOp(GateOp.Kind.ADD, about(0.2, 0.5)))
                .also { secretWave = wave }
        }
        val flip = Random.nextBoolean()
        val ops = if (flip) pair.reversed() else pair
        val secret = if (secretWave != wave) -1 else if (flip) 1 else 0
        playing().forEach { it.coming += Gates(it, ops.toTypedArray(), secret) }
    }

    override fun onTick() {
        if (tower >= 0) return raise()
        if (ticks >= nextWave && wave < WAVES) {
            send()
            nextWave = ticks + maxOf(62, 95 - wave * 2)
        }
        val speed = 0.42 + wave * 0.012
        for (lane in playing()) {
            lane.coming.forEach { it.advance(speed) }
            if (ticks % 5 == 0) shoot(lane)
            val here = lane.coming.filter { it.z <= 1.0 }
            here.forEach {
                it.remove()
                it.arrive()
            }
            lane.coming.removeAll(here.toSet())
        }
        // all at once, so that losing the last ones together is fair
        val gone = playing().filter { it.gamer.score <= 0 }
        gone.forEach { clear(it) }
        gone.forEach { kill(it.gamer) }
        if (state != MatchState.PLAYING) return
        if (wave == WAVES && playing().all { it.coming.isEmpty() }) finale()
    }

    private fun shoot(lane: Lane) {
        val eye = lane.gamer.player.eyeLocation
        val dir = eye.direction
        if (dir.z < 0.2) return
        val count = lane.gamer.score
        for (target in lane.coming.sortedBy { it.z }) {
            val t = (target.z - eye.z) / dir.z
            val x = eye.x + dir.x * t - lane.x
            if (t < 0 || abs(x) > 4.5 || eye.y + dir.y * t !in 64.8..68.6) continue
            if (!target.shot(x, if (target is Horde) maxOf(1, count / 9) else maxOf(1, count / 50))) continue
            val end = eye.clone().add(dir.clone().multiply(t))
            lane.gamer.player.spawnParticle(Particle.CRIT, end, 5, 0.2, 0.2, 0.1, 0.05)
            world.spawnParticle(Particle.END_ROD, eye.clone().add(dir.clone().multiply(minOf(t, 3.0))).subtract(0.0, 0.25, 0.0), 1, 0.0, 0.0, 0.0, 0.0)
            lane.gamer.player.playSound(eye, Sound.BLOCK_NOTE_BLOCK_HAT, 0.3f, 1.8f)
            if (target is Horde && target.hp <= 0) beaten(lane, target)
            return
        }
    }

    /** Shooting a horde down sends some of it to a rival. */
    private fun beaten(lane: Lane, horde: Horde) {
        horde.remove()
        lane.coming -= horde
        lane.gamer.player.playSound(lane.gamer.player.location, Sound.ENTITY_ZOMBIE_DEATH, 1f, 1f)
        val rival = playing().filter { it !== lane }.randomOrNull() ?: return lane.gamer.player.sendActionBar(mm("<green>撃破!"))
        rival.trouble += maxOf(1, minOf(lane.gamer.score, rival.gamer.score) / 8)
        lane.gamer.player.sendActionBar(mm("<green>撃破! <white>${rival.gamer.name} の次の敵が増えます"))
        rival.gamer.player.sendActionBar(mm("<red>${lane.gamer.name} のせいで次の敵が増えます!"))
    }

    // ---------------------------------------------------------------- the end

    private fun finale() {
        tower = 0
        playing().forEach { lane ->
            lane.coming.forEach { it.remove() }
            lane.coming.clear()
        }
        title("<gold><bold>結果発表!", "<white>仲間の数だけ塔が伸びる", 0, 40)
    }

    /** Everyone rides a tower; it stops at the height of their crowd. */
    private fun raise() {
        if (++tower < 40 || tower % 2 != 0) return
        val step = (tower - 40) / 2 + 1
        val best = maxOf(1, playing().maxOf { it.gamer.score })
        for (lane in playing()) {
            val height = maxOf(1, lane.gamer.score * TOWER / best)
            val p = lane.gamer.player
            if (step > height) continue
            build.set(Math.floor(lane.x).toInt(), 64 + step, 0, lane.dye.block("CONCRETE"))
            p.teleport(at(lane.x, 65.0 + step, 0.5, p.yaw, p.pitch))
            p.playSound(p.location, Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 0.5f + 1.5f * step / TOWER)
            if (step == height) {
                p.showTitle(titleOf("<yellow><bold>${lane.gamer.score}人", "<white>これがあなたの仲間です", 0, 50))
                tell("<yellow>${lane.gamer.name}</yellow> <white>${lane.gamer.score}人")
            }
        }
        if (step >= TOWER + 15) finishByScore()
    }

    override fun onTimeUp() {
        if (tower < 0) finale()
        left = 60
    }

    private fun clear(lane: Lane) {
        lane.coming.forEach { it.remove() }
        lane.coming.clear()
        lane.crowd.forEach { it.remove() }
        lane.crowd.clear()
    }

    override fun onLeave(g: Gamer) {
        lanes.remove(g)?.let { clear(it) }
    }

    override fun onEntityDamage(target: Entity, attacker: Gamer?, e: EntityDamageEvent) {
        e.isCancelled = true
    }

    override fun sidebar(g: Gamer): List<String> {
        val hidden = g.alive && tower < 0
        val lines = lanes.keys.sortedByDescending { if (hidden && it === g) Int.MAX_VALUE else it.score }.map {
            "<white>${it.name} " + if (hidden && it === g) "<red>???人" else if (it.alive) "<yellow>${it.score}人" else "<dark_gray>全滅"
        }
        return listOf("<gray>ウェーブ <white>$wave/$WAVES") + lines
    }

    private companion object {
        const val START = 30
        const val WAVES = 15
        const val FAR = 48.0
        const val TOWER = 40
    }
}
