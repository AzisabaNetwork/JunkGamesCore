package net.azisaba.jg.plugin.arcade.games

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import net.azisaba.jg.plugin.arcade.Dye
import net.azisaba.jg.plugin.arcade.Gamer
import net.azisaba.jg.plugin.arcade.Match
import net.azisaba.jg.plugin.arcade.MatchContext
import net.azisaba.jg.plugin.arcade.Prop
import net.azisaba.jg.plugin.arcade.Stage
import net.azisaba.jg.plugin.arcade.item
import net.azisaba.jg.plugin.arcade.leather
import net.azisaba.jg.plugin.arcade.mm
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.attribute.Attribute
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.entity.TextDisplay
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.potion.PotionEffectType
import org.bukkit.util.Vector
import org.joml.Matrix4f
import org.joml.Vector3f

/** 橋づくり競走: pick up blocks of your colour and build stairs with them. */
class BridgeRace(c: MatchContext) : RaceGame(c, 1) {
    private val dyes = HashMap<Gamer, Dye>()
    private val carried = HashMap<Gamer, Int>()
    private val lanes = listOf(-8, 0, 8)

    init {
        pvp = true
    }

    override val spectate: Location get() = at(0.5, 100.0, 30.0, 0f, 50f)

    private fun floorY(stage: Int) = 64 + stage * STEPS
    private fun startZ(stage: Int) = stage * (DEPTH + STEPS)
    private fun stageOf(l: Location) = ((l.z / (DEPTH + STEPS)).toInt()).coerceIn(0, STAGES)

    override fun build() {
        for (s in 0..STAGES) {
            val y = floorY(s)
            val z = startZ(s)
            build.fill(-HALF, y, z, HALF, y, z + DEPTH - 1, if (s == STAGES) Material.GOLD_BLOCK else Material.WHITE_CONCRETE)
            build.walls(-HALF - 1, y + 1, z - 1, HALF + 1, y + 4, z + DEPTH, Material.BARRIER)
            // open where the stairs arrive and leave
            for (x in lanes) {
                if (s > 0) build.fill(x - 1, y + 1, z - 1, x + 1, y + 4, z - 1, Material.AIR)
                if (s < STAGES) build.fill(x - 1, y + 1, z + DEPTH, x + 1, y + 4, z + DEPTH, Material.AIR)
            }
            if (s < STAGES) for (x in lanes) for (i in 0 until STEPS) {
                val sz = z + DEPTH + i
                for (side in listOf(x - 2, x + 2)) build.fill(side, y + 1, sz, side, y + i + 5, sz, Material.BARRIER)
                build.fill(x - 1, y, sz, x + 1, y, sz, Material.LIGHT_GRAY_CONCRETE)
                // not built yet: no way through
                build.fill(x - 1, y + 1, sz, x + 1, y + i + 4, sz, Material.BARRIER)
            }
        }
    }

    override fun spawn(g: Gamer, index: Int, total: Int): Location {
        dyes.putIfAbsent(g, Dye.entries[index % 8])
        return at((index % 9 - 4) * 2 + 0.5, 65.0, 1.5)
    }

    override fun kit(p: Player, g: Gamer) {
        val dye = dyes.getValue(g)
        p.inventory.setChestplate(leather(Material.LEATHER_CHESTPLATE, dye.color))
        p.getAttribute(Attribute.STEP_HEIGHT)?.baseValue = 1.1
        p.sendRichMessage("<gray>あなたの色は <${dye.tag}>${dye.label}</${dye.tag}>。同じ色のカーペットを拾って階段へ。自分より少ない人を殴ると落とさせられます")
    }

    override fun onStart() {
        for (g in active) for (s in 0 until STAGES) repeat(7) { scatter(g, s) }
    }

    private fun scatter(g: Gamer, stage: Int) {
        repeat(20) {
            val x = Random.nextInt(-HALF, HALF + 1)
            val z = startZ(stage) + Random.nextInt(1, DEPTH - 1)
            if (!build.get(x, floorY(stage) + 1, z).isAir) return@repeat
            build.set(x, floorY(stage) + 1, z, dyes.getValue(g).block("CARPET"))
            return
        }
    }

    private fun carry(g: Gamer, n: Int) {
        carried[g] = n
        g.player.level = n
        g.player.inventory.setItem(0, if (n > 0) item(dyes.getValue(g).block("CONCRETE"), null, minOf(64, n)) else null)
    }

    override fun onTick() {
        for (g in active) {
            if (g in goals) continue
            val p = g.player
            val l = p.location
            val stage = stageOf(l)
            if (stage == STAGES) {
                goal(g)
                continue
            }
            val mine = dyes.getValue(g).block("CONCRETE")
            // pick up
            val b = l.block
            if (b.type == dyes.getValue(g).block("CARPET")) {
                b.setType(Material.AIR, false)
                carry(g, (carried[g] ?: 0) + 1)
                p.playSound(l, Sound.ENTITY_ITEM_PICKUP, 0.7f, 0.8f + (carried[g] ?: 0) * 0.08f)
                scatter(g, stage)
            }
            // build: the step right ahead
            val lane = lanes.firstOrNull { abs(l.blockX - it) <= 1 } ?: continue
            val first = startZ(stage) + DEPTH
            val here = l.blockZ - first
            val i = if (l.z - l.blockZ > 0.45) here + 1 else here
            if (i !in 0 until STEPS) continue
            val y = floorY(stage) + 1 + i
            if (build.get(lane, y, first + i) == mine) {
                checkpoint[g] = at(lane + 0.5, y + 1.0, first + i + 0.5)
                continue
            }
            val n = carried[g] ?: 0
            if (n > 0) {
                build.fill(lane - 1, floorY(stage) + 1, first + i, lane + 1, y, first + i, mine)
                build.fill(lane - 1, y + 1, first + i, lane + 1, y + 3, first + i, Material.AIR)
                carry(g, n - 1)
                world.playSound(l, Sound.BLOCK_WOOL_PLACE, 1f, 1f + i * 0.1f)
            } else if (here == i) {
                // somebody else's step: not without a block of one's own
                p.teleport(l.clone().apply { z = first + i - 0.6; this.y = y.toDouble() })
                p.sendActionBar(mm("<red>ブロックが足りない! 拾いに戻ろう"))
            }
        }
    }

    override fun onHit(attacker: Gamer, victim: Gamer, e: EntityDamageByEntityEvent) {
        e.damage = 0.01
        val n = carried[victim] ?: 0
        if (n == 0 || (carried[attacker] ?: 0) <= n) return
        carry(victim, 0)
        victim.player.playSound(victim.player.location, Sound.ENTITY_ITEM_BREAK, 1f, 1f)
        attacker.player.sendActionBar(mm("<yellow>${victim.name} のブロックを落とした!"))
    }

    override fun progress(g: Gamer) = g.player.z
    override fun sidebar(g: Gamer) = order().take(10).map { "<${dyes.getValue(it).tag}>${it.name} <white>${stageOf(it.player.location) + 1}階" }

    private companion object {
        const val STAGES = 3
        const val STEPS = 8
        const val DEPTH = 15
        const val HALF = 12
    }
}

/** ヘリックスジャンプ: down through the gaps, never onto the red. */
class HelixDrop(c: MatchContext) : RaceGame(c) {
    private val cx = 45
    private val floors = 20
    // never right below each other, or a whole stack could be fallen through
    private val gap = generateSequence(Random.nextInt(360)) { (it + Random.nextInt(70, 291)) % 360 }.take(floors).toList()

    init {
        voidY = 50.0
    }

    override val spectate: Location get() = at(cx + 14.0, 190.0, 0.5, 90f, 30f)

    private fun y(floor: Int) = 182 - floor * 6

    private fun apart(a: Int, b: Int) = abs(Math.floorMod(a - b + 180, 360) - 180)

    /** What the floor is made of at an angle. */
    private fun at(floor: Int, angle: Int): Material? {
        val half = maxOf(20, 36 - floor)
        if (apart(angle, gap[floor]) < half) return null
        if (floor == 0) return Material.LIGHT_BLUE_CONCRETE
        // danger beside the gap, and elsewhere further down
        if (apart(angle, gap[floor] + half + 18) < 14) return Material.RED_CONCRETE
        if (floor > 6 && apart(angle, gap[floor] + 180) < 10 + floor) return Material.RED_CONCRETE
        return listOf(Material.LIGHT_BLUE_CONCRETE, Material.YELLOW_CONCRETE, Material.LIME_CONCRETE, Material.ORANGE_CONCRETE)[floor / 5 % 4]
    }

    private fun angle(x: Int, z: Int) = Math.floorMod(Math.toDegrees(atan2(z.toDouble(), (x - cx).toDouble())).toInt(), 360)

    override fun build() {
        for (f in 0 until floors) build.disc(cx, y(f), 0, 9) { x, z -> if (hypot((x - cx).toDouble(), z.toDouble()) < 2.5) Material.QUARTZ_BLOCK else at(f, angle(x, z)) }
        for (h in y(floors)..y(0) + 4) {
            build.ring(cx, h, 0, 10, 1, if (h % 6 == 0) Material.WHITE_STAINED_GLASS else Material.BARRIER)
            build.disc(cx, h, 0, 1, Material.QUARTZ_BLOCK)
        }
        build.disc(cx, y(floors), 0, 10, Material.GOLD_BLOCK)
    }

    /** A harmless place on a floor. */
    private fun safe(floor: Int): Location {
        val a = (0 until 360 step 5).filter { d -> (-15..15 step 5).all { at(floor, Math.floorMod(d + it, 360)).let { m -> m != null && m != Material.RED_CONCRETE } } }.random() * PI / 180
        return at(cx + 0.5 + cos(a) * 6, y(floor) + 1.0, 0.5 + sin(a) * 6)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = safe(0)

    override fun onTick() {
        for (g in active) {
            if (g in goals) continue
            val p = g.player
            if (p.y < y(floors) + 1.6) {
                goal(g)
                continue
            }
            val floor = ((y(0) + 1.0 - p.y) / 6).roundToInt() // touched a little above it
            if (p.location.subtract(0.0, 0.3, 0.0).block.type != Material.RED_CONCRETE) continue
            checkpoint[g] = safe(maxOf(0, floor - 2))
            p.sendActionBar(mm("<red>赤はダメ! 2階上から"))
            kill(g, silent = true)
        }
    }

    override fun progress(g: Gamer) = -g.player.y
    override fun sidebar(g: Gamer) = order().take(10).map { "<white>${it.name} <yellow>${((y(0) + 1 - it.player.y) / 6).toInt().coerceIn(0, floors)}/$floors" }
}

/** 積み上げタワー: stand on it, and drop the next slab in time. What sticks out is cut off. */
class StackTower(c: MatchContext) : Match(c) {
    private class Slab(var x: Double, var z: Double, val wx: Double, val wz: Double, val body: BlockDisplay)
    private class Tower(val gamer: Gamer, val x: Int) {
        val slabs = ArrayDeque<Slab>()
        var height = 0
        var moving: Slab? = null
        var began = 0
        var waitUntil = 0
        var streak = 0
    }

    private val towers = LinkedHashMap<Gamer, Tower>()
    private val colors = listOf("RED", "ORANGE", "YELLOW", "LIME", "LIGHT_BLUE", "BLUE", "PURPLE", "PINK").map { Material.valueOf("${it}_CONCRETE") }

    init {
        freeze = 3
    }

    override val spectate: Location get() = at(0.5, 85.0, -25.0, 0f, 20f)

    override fun build() {}

    override fun spawn(g: Gamer, index: Int, total: Int): Location {
        val x = (index - total / 2) * 18
        towers[g] = Tower(g, x)
        return at(x + 0.5, 65.0, 0.5, 0f, 50f).also { build.fill(x - 1, 64, -1, x + 1, 64, 1, Material.BARRIER) }
    }

    override fun kit(p: Player, g: Gamer) {
        p.inventory.setItem(0, item(Material.BRICK, "<yellow>足元に重なった瞬間にクリック!"))
    }

    override fun onStart() = towers.values.forEach { restart(it) }

    private fun slab(t: Tower, x: Double, z: Double, wx: Double, wz: Double, level: Int): Slab {
        val body = world.spawn(at(x, 64.0 + level, z), BlockDisplay::class.java) {
            it.block = colors[(level + t.x + 800) % colors.size].createBlockData()
            it.transformation = it.transformation.apply { scale.set(Vector3f(wx.toFloat(), 0.999f, wz.toFloat())); translation.set((-wx / 2).toFloat(), 0f, (-wz / 2).toFloat()) }
            it.teleportDuration = 1
        }
        return Slab(x, z, wx, wz, body)
    }

    private fun restart(t: Tower) {
        t.slabs.forEach { it.body.remove() }
        t.slabs.clear()
        t.moving?.body?.remove()
        t.moving = null
        footing(t, false)
        t.height = 0
        t.streak = 0
        t.slabs += slab(t, t.x + 0.5, 0.5, 5.0, 5.0, 0)
        lift(t)
        launch(t)
    }

    /** Displays cannot be stood on, so there is an invisible floor inside the top slab. */
    private fun footing(t: Tower, there: Boolean) {
        val top = t.slabs.lastOrNull()
        val x = kotlin.math.floor(top?.x ?: (t.x + 0.5)).toInt()
        val z = kotlin.math.floor(top?.z ?: 0.5).toInt()
        build.fill(x - 1, 64 + t.height, z - 1, x + 1, 64 + t.height, z + 1, if (there) Material.BARRIER else Material.AIR)
    }

    private fun lift(t: Tower) {
        footing(t, true)
        val top = t.slabs.last()
        val p = t.gamer.player
        p.teleport(at(top.x, 65.0 + t.height, top.z, p.yaw, p.pitch))
    }

    private fun launch(t: Tower) {
        val top = t.slabs.last()
        t.moving = slab(t, top.x, top.z, top.wx, top.wz, t.height + 1)
        t.began = ticks
        place(t)
    }

    /** The slab swings along x and z in turns. */
    private fun place(t: Tower) {
        val m = t.moving ?: return
        val top = t.slabs.last()
        val swing = -cos((ticks - t.began) * minOf(0.16, 0.055 + t.height * 0.0022)) * 7
        m.x = if (t.height % 2 == 0) top.x + swing else top.x
        m.z = if (t.height % 2 == 0) top.z else top.z + swing
        m.body.teleport(at(m.x, 65.0 + t.height, m.z))
    }

    override fun onTick() {
        for (t in towers.values) {
            if (t.waitUntil > 0) {
                if (ticks < t.waitUntil) continue
                t.waitUntil = 0
                restart(t)
            }
            place(t)
        }
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = drop(g)
    override fun onSwing(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = drop(g)

    private fun drop(g: Gamer) {
        val t = towers[g] ?: return
        val m = t.moving ?: return
        if (t.waitUntil > 0 || ticks - t.began < 6) return
        val top = t.slabs.last()
        val p = g.player
        t.moving = null
        m.body.remove()
        val off = if (t.height % 2 == 0) m.x - top.x else m.z - top.z
        val wx = if (t.height % 2 == 0) top.wx - abs(off) else top.wx
        val wz = if (t.height % 2 == 0) top.wz else top.wz - abs(off)
        if (wx <= 0.15 || wz <= 0.15) {
            p.showTitle(titleOf("<red><bold>${t.height}段!", "<gray>最高 ${g.score}段。もう1回!", 0, 30))
            p.playSound(p.location, Sound.ENTITY_GENERIC_EXPLODE, 1f, 0.8f)
            t.waitUntil = ticks + 30
            return
        }
        val perfect = abs(off) < 0.3
        footing(t, false)
        t.height++
        if (perfect) {
            t.streak++
            // a run of perfect ones wins some width back
            val grow = if (t.streak >= 3) 0.4 else 0.0
            t.slabs += slab(t, top.x, top.z, minOf(5.0, top.wx + grow), minOf(5.0, top.wz + grow), t.height)
            p.sendActionBar(mm("<gold><bold>PERFECT ×${t.streak}"))
            p.playSound(p.location, Sound.BLOCK_NOTE_BLOCK_BELL, 1f, minOf(2f, 0.7f + t.streak * 0.12f))
        } else {
            t.streak = 0
            t.slabs += if (off == 0.0) slab(t, top.x, top.z, wx, wz, t.height)
            else if ((t.height - 1) % 2 == 0) slab(t, top.x + off / 2, top.z, wx, wz, t.height) else slab(t, top.x, top.z + off / 2, wx, wz, t.height)
            p.playSound(p.location, Sound.BLOCK_STONE_PLACE, 1f, 1f)
        }
        if (t.slabs.size > 24) t.slabs.removeFirst().body.remove()
        if (t.height > g.score) g.score = t.height
        lift(t)
        launch(t)
    }

    override fun onFall(g: Gamer) {
        towers[g]?.let { lift(it) }
    }

    /** Kept on top. */
    override fun onMove(g: Gamer, from: Location, to: Location) {
        val t = towers[g] ?: return
        val top = t.slabs.lastOrNull() ?: return
        if (to.y < 64.5 + t.height || hypot(to.x - top.x, to.z - top.z) > 1.8) lift(t)
    }

    override fun onLeave(g: Gamer) {
        val t = towers.remove(g) ?: return
        t.slabs.forEach { it.body.remove() }
        t.moving?.body?.remove()
    }

    override fun onTimeUp() = finishByScore()
    override fun sidebar(g: Gamer) = ranking("段")
}

/** 数字の魚: eat what has a smaller number, flee from what has a bigger one. */
class FishTank(c: MatchContext) : Match(c) {
    private class Fish(val body: LivingEntity, val n: Int, var way: Vector) {
        var stage: Stage? = null
        var front: Prop? = null
        var tail: Prop? = null
        var label: TextDisplay? = null
        val phase = Random.nextInt(20)

        fun remove() {
            body.remove()
            label?.remove()
            stage?.clear()
        }
    }

    private val paints = listOf(0xFF8A3C, 0x50B4FF, 0xFFE05A, 0xFF6E9C, 0x7CE08A, 0xB48CFF, 0xF25A5A).map { Color.fromRGB(it) }

    /** Models for those with the pack; the others keep their cod. */
    private fun dress(f: Fish) {
        val viewers = dressed()
        if (viewers.isEmpty()) return
        val s = stage(f.body.location, viewers)
        s.instead(f.body)
        f.stage = s
        // the big ones are sharks
        val kind = if (size(f.n) > 1.6 && Random.nextInt(3) > 0) "shark" else listOf("fish_round", "fish_long", "fish_angel").random()
        val color = if (kind == "shark") Color.fromRGB(0x8AA0C0) else paints.random()
        f.front = s.prop(kind, color)
        f.tail = s.prop("${kind}_tail", color)
        f.label = world.spawn(f.body.location, TextDisplay::class.java) {
            it.isPersistent = false
            it.isVisibleByDefault = false
            it.billboard = org.bukkit.entity.Display.Billboard.CENTER
            it.backgroundColor = Color.fromARGB(0, 0, 0, 0)
            it.isShadowed = true
            it.isSeeThrough = true
            it.text(mm("<white><bold>${f.n}"))
            it.teleportDuration = 2
            it.transformation = it.transformation.apply { scale.set((1.2 + size(f.n) * 0.7).toFloat()) }
        }
        viewers.forEach { it.showEntity(plugin, f.label!!) }
    }

    private fun swim(f: Fish) {
        val front = f.front ?: return
        val l = f.body.location
        val scale = (f.body.boundingBox.widthX * 1.25).toFloat().coerceAtLeast(0.6f)
        val middle = l.clone().add(0.0, f.body.boundingBox.height / 2, 0.0)
        val yaw = ((180f - l.yaw) / 180f * kotlin.math.PI).toFloat()
        val wag = kotlin.math.sin((ticks + f.phase) * 0.35f)
        val body = Matrix4f().rotateY(yaw + wag * 0.08f).scale(scale)
        front.move(middle, 2)
        f.tail?.move(middle, 2)
        f.label?.teleport(middle.clone().add(0.0, scale * 0.6 + 0.2, 0.0))
        if ((ticks + f.phase) % 4 > 1) return
        front.pose(body, 4)
        // the joint is where the body ends
        f.tail?.pose(Matrix4f(body).translate(0f, 0f, 0.38f).rotateY(wag * 0.5f).translate(0f, 0f, -0.38f), 4)
    }

    private val fish = ArrayList<Fish>()
    private val kinds = listOf(org.bukkit.entity.EntityType.COD, org.bukkit.entity.EntityType.SALMON, org.bukkit.entity.EntityType.TROPICAL_FISH, org.bukkit.entity.EntityType.SQUID)

    init {
        freeze = 3
        respawns = true
        naturalRegen = false
    }

    override val spectate: Location get() = at(0.5, 74.0, 0.5)

    override fun build() {
        build.fill(-HALF - 1, FLOOR - 1, -HALF - 1, HALF + 1, FLOOR - 1, HALF + 1, Material.SAND)
        build.walls(-HALF - 1, FLOOR, -HALF - 1, HALF + 1, TOP + 1, HALF + 1, Material.GLASS)
        build.fill(-HALF, FLOOR, -HALF, HALF, TOP, HALF, Material.WATER)
        build.fill(-HALF - 1, TOP + 1, -HALF - 1, HALF + 1, TOP + 1, HALF + 1, Material.LIGHT_BLUE_STAINED_GLASS)
        repeat(30) {
            val x = Random.nextInt(-HALF, HALF + 1)
            val z = Random.nextInt(-HALF, HALF + 1)
            build.fill(x, FLOOR, z, x, FLOOR + Random.nextInt(1, 5), z, listOf(Material.TUBE_CORAL_BLOCK, Material.FIRE_CORAL_BLOCK, Material.BRAIN_CORAL_BLOCK, Material.SEA_LANTERN).random())
        }
    }

    private fun spot() = at(Random.nextDouble(-HALF + 2.0, HALF - 1.0), Random.nextDouble(FLOOR + 5.0, TOP - 1.0), Random.nextDouble(-HALF + 2.0, HALF - 1.0), Random.nextInt(360).toFloat())

    override fun spawn(g: Gamer, index: Int, total: Int): Location {
        if (g.score == 0) g.score = START
        return spot()
    }

    override fun kit(p: Player, g: Gamer) {
        p.effect(PotionEffectType.WATER_BREATHING, -1)
        p.effect(PotionEffectType.NIGHT_VISION, -1)
        p.effect(PotionEffectType.DOLPHINS_GRACE, -1)
        resize(g)
    }

    private fun size(n: Int) = (0.5 + sqrt(n.toDouble()) * 0.07).coerceAtMost(3.5)

    private fun resize(g: Gamer) {
        g.player.getAttribute(Attribute.SCALE)?.baseValue = size(g.score)
    }

    private fun hatch() {
        val middle = active.map { it.score }.sorted().let { it.getOrElse(it.size / 2) { START } }
        val n = maxOf(1, (middle * Random.nextDouble(0.1, 1.0).let { if (Random.nextInt(3) == 0) it * 4 else it }).toInt())
        val body = world.spawnEntity(spot(), kinds.random()) as LivingEntity
        body.setAI(false)
        body.setGravity(false)
        body.isSilent = true
        body.isCollidable = false
        body.customName(mm("<white><bold>$n"))
        body.isCustomNameVisible = true
        body.getAttribute(Attribute.SCALE)?.baseValue = size(n) * 1.6
        fish += Fish(body, n, Vector.getRandom().subtract(Vector(0.5, 0.5, 0.5)).normalize()).also { dress(it) }
    }

    override fun onTick() {
        if (fish.size < 45 && ticks % 2 == 0) hatch()
        for (f in fish) {
            if (Random.nextInt(60) == 0) f.way = Vector.getRandom().subtract(Vector(0.5, 0.5, 0.5)).normalize()
            val l = f.body.location.add(f.way.clone().multiply(Vector(0.12, 0.05, 0.12)))
            if (abs(l.x) > HALF - 1) f.way.x *= -1.0
            if (abs(l.z) > HALF - 1) f.way.z *= -1.0
            if (l.y !in FLOOR + 1.0..TOP - 1.0) f.way.y *= -1.0
            l.x = l.x.coerceIn(-HALF + 1.0, HALF - 1.0)
            l.z = l.z.coerceIn(-HALF + 1.0, HALF - 1.0)
            l.y = l.y.coerceIn(FLOOR + 1.0, TOP - 1.0)
            l.direction = f.way
            f.body.teleport(l)
            if (ticks % 2 == 0) swim(f)
        }
        for (g in active) {
            val p = g.player
            if (p.noDamageTicks > 0) continue
            val reach = 0.5 + size(g.score) * 0.25
            for (f in fish.filter { touches(p, it.body, if (it.n > g.score) 0.0 else reach) }) {
                if (f.n > g.score) {
                    shrink(g, "${f.n} の魚に食べられた!")
                    break
                }
                fish -= f
                f.remove()
                eat(g, 1 + f.n / 4)
            }
            if (g.respawning) continue
            val prey = active.firstOrNull { it !== g && it.score < g.score && it.player.noDamageTicks <= 0 && touches(p, it.player, reach) } ?: continue
            eat(g, maxOf(1, prey.score / 4))
            shrink(prey, "${g.name} に食べられた!", g)
        }
        if (ticks % 10 == 0) active.forEach { it.player.sendActionBar(mm("<aqua><bold>あなた: ${it.score}")) }
    }

    /** Body against body, whatever their size. Fish look a little longer than their box; [reach] is a mouthful of kindness. */
    private fun touches(p: Player, other: LivingEntity, reach: Double): Boolean {
        val box = other.boundingBox
        return p.boundingBox.expand(reach).overlaps(if (other is Player) box else box.expand(box.widthX * 0.15, 0.0, box.widthZ * 0.15))
    }

    private fun eat(g: Gamer, n: Int) {
        g.score = minOf(1_000_000, g.score + n)
        resize(g)
        g.player.playSound(g.player.location, Sound.ENTITY_GENERIC_EAT, 1f, 1.3f)
        world.spawnParticle(Particle.BUBBLE, g.player.location, 12, 0.5, 0.5, 0.5, 0.1)
    }

    private fun shrink(g: Gamer, why: String, by: Gamer? = null) {
        g.score = maxOf(START, g.score * 3 / 4)
        g.player.sendMessage(mm("<red>$why"))
        kill(g, by, silent = by == null)
    }

    override fun onDeath(g: Gamer, killer: Gamer?) = respawn(g, 2) { spot() }

    override fun onDamage(g: Gamer, e: EntityDamageEvent) {
        e.isCancelled = true
    }

    override fun onEntityDamage(target: Entity, attacker: Gamer?, e: EntityDamageEvent) {
        e.isCancelled = true
    }

    override fun sidebar(g: Gamer) = ranking("")

    private companion object {
        const val START = 10
        const val HALF = 18
        const val FLOOR = 64
        const val TOP = 80
    }
}
