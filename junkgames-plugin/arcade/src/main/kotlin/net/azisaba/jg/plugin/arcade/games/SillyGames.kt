package net.azisaba.jg.plugin.arcade.games

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import net.azisaba.jg.plugin.arcade.Dye
import net.azisaba.jg.plugin.arcade.Gamer
import net.azisaba.jg.plugin.arcade.Match
import net.azisaba.jg.plugin.arcade.MatchContext
import net.azisaba.jg.plugin.arcade.MatchState
import net.azisaba.jg.plugin.arcade.Prop
import net.azisaba.jg.plugin.arcade.Puppet
import net.azisaba.jg.plugin.arcade.Rig
import net.azisaba.jg.plugin.arcade.Stage
import net.azisaba.jg.plugin.arcade.circle
import net.azisaba.jg.plugin.arcade.item
import net.azisaba.jg.plugin.arcade.mm
import net.azisaba.jg.plugin.arcade.weighted
import org.bukkit.DyeColor
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.attribute.Attribute
import org.bukkit.block.Block
import org.bukkit.enchantments.Enchantment
import org.bukkit.entity.Chicken
import org.bukkit.entity.Display
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.entity.Sheep
import org.bukkit.entity.TextDisplay
import org.bukkit.entity.Zombie
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.player.PlayerFishEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.potion.PotionEffectType
import org.bukkit.util.Vector
import org.joml.Matrix4f

/** Score games on a fenced meadow. */
abstract class MeadowGame(c: MatchContext, protected val radius: Int) : Match(c) {
    init {
        freeze = 3
        respawns = true
    }

    override fun build() {
        build.disc(0, 63, 0, radius, Material.DIRT)
        build.disc(0, 64, 0, radius, Material.GRASS_BLOCK)
        build.ring(0, 65, 0, radius + 1, 2, Material.OAK_LEAVES)
        build.ring(0, 67, 0, radius + 1, 8, Material.BARRIER)
        repeat(radius * 2) { randomSpot().let { build.set(it.blockX, 65, it.blockZ, listOf(Material.SHORT_GRASS, Material.DANDELION, Material.POPPY).random()) } }
    }

    protected fun randomSpot(): Location {
        val a = Random.nextDouble(PI * 2)
        val r = Random.nextDouble(radius - 2.0)
        return at((cos(a) * r).toInt() + 0.5, 65.0, (sin(a) * r).toInt() + 0.5)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, 0.5, 65.0, 0.5, radius / 2.0, total)[index]
    override fun onDeath(g: Gamer, killer: Gamer?) = respawn(g, 1) { randomSpot() }
    override fun sidebar(g: Gamer) = ranking()
}

/** 羊毛刈り: golden sheep are worth more, black ones cost. */
class SheepShearing(c: MatchContext) : MeadowGame(c, 20) {
    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.SHEARS, "<white>バリカン <gray>(羊を右クリック)"))
        p.effect(PotionEffectType.SPEED, -1, 2)
    }

    override fun onTick() {
        if (ticks % 10 != 0) return
        val sheep = world.getEntitiesByClass(Sheep::class.java)
        // nobody shears the black ones, so they would take the place of all others in the end
        sheep.filter { it.color == DyeColor.BLACK && !it.isSheared && it.ticksLived > BLACK_TICKS }.forEach {
            world.spawnParticle(Particle.LARGE_SMOKE, it.location.add(0.0, 0.7, 0.0), 12, 0.3, 0.3, 0.3, 0.01)
            it.remove()
        }
        val here = sheep.filter { it.isValid }
        val wanted = 12 + started * 2
        // a meadow shorn bare fills up faster
        repeat(if (here.size < wanted / 2) 3 else if (here.size < wanted) 1 else 0) { hatch(here.count { it.color == DyeColor.BLACK } < wanted / 4) }
    }

    private fun hatch(black: Boolean) {
        val colors = listOf(12 to DyeColor.WHITE, 2 to DyeColor.YELLOW, 1 to DyeColor.LIGHT_BLUE) + if (black) listOf(4 to DyeColor.BLACK) else emptyList()
        world.spawn(randomSpot(), Sheep::class.java) { s ->
            s.color = colors.weighted()
            s.getAttribute(Attribute.MOVEMENT_SPEED)?.baseValue = if (s.color == DyeColor.WHITE) 0.3 else 0.45
        }
    }

    override fun onUseEntity(g: Gamer, target: Entity, e: PlayerInteractEntityEvent) {
        if (target !is Sheep || target.isSheared || g.player.inventory.itemInMainHand.type != Material.SHEARS) return
        target.isSheared = true
        world.playSound(target.location, Sound.ENTITY_SHEEP_SHEAR, 1f, 1f)
        when (target.color) {
            DyeColor.YELLOW -> g.point(5, "金の羊!")
            DyeColor.LIGHT_BLUE -> g.point(10, "ダイヤの羊!!")
            DyeColor.BLACK -> g.point(-3, "黒い羊…")
            else -> g.point(1, "もふっ")
        }
        later(15) { target.remove() }
    }

    override fun onEntityDamage(target: Entity, attacker: Gamer?, e: EntityDamageEvent) {
        e.isCancelled = true
    }

    private companion object {
        /** How long a black sheep stays around. */
        const val BLACK_TICKS = 160
    }
}

/** もぐらたたき with zombies popping out of holes. */
class WhackAMole(c: MatchContext) : Match(c) {
    private val holes = ArrayList<Location>()
    private val moles = HashMap<Entity, Int>()
    private val kinds = HashMap<Entity, Material>()

    /** With the resource pack: the models of a mole, and whether it is going down already. */
    private val looks = HashMap<Entity, Look>()

    private class Look(val stage: Stage, val parts: List<Prop>, var leaving: Boolean = false) {
        /** [out] of the hole, from 0 to 1. */
        fun show(out: Float, over: Int, turn: Float, flat: Float = 1f) = parts.forEachIndexed { i, p ->
            val wave = if (i == 0) 0f else 0.12f
            p.pose(Matrix4f().translate(0f, (out - 1) * 1.35f, 0f).rotateY(turn).scale(1.25f, 1.25f * flat, 1.25f).translate(0f, 0.5f + wave * out, 0f), over)
        }
    }

    override fun onStart() {
        pretty = allDressed()
    }

    private var pretty = false

    private fun dig(mole: Entity, hole: Location, kind: Material) {
        val s = stage(hole)
        val name = when (kind) {
            Material.PIGLIN_HEAD -> "mole_gold"
            Material.CREEPER_HEAD -> "mole_bomb"
            else -> "mole"
        }
        val look = Look(s, listOf(name, "${name}_paw_l", "${name}_paw_r").map { s.prop(it) })
        looks[mole] = look
        val near = active.minByOrNull { it.player.location.distanceSquared(hole) }?.player?.location ?: hole
        val turn = kotlin.math.atan2(hole.x - near.x, hole.z - near.z).toFloat()
        look.show(0f, 0, turn)
        later(1) { look.show(1.08f, 4, turn) }
        later(6) { if (!look.leaving) look.show(1f, 2, turn) }
        turns[mole] = turn
    }

    private val turns = HashMap<Entity, Float>()

    /** Back into the hole, or flat when it was hit. */
    private fun bury(mole: Entity, hit: Boolean) {
        kinds -= mole
        val look = looks.remove(mole) ?: return
        look.leaving = true
        look.show(if (hit) 1f else 0f, 3, turns.remove(mole) ?: 0f, if (hit) 0.25f else 1f)
        later(if (hit) 7 else 4) { look.stage.clear() }
    }

    init {
        freeze = 3
        respawns = true
    }

    override fun build() {
        build.fill(-13, 62, -13, 13, 64, 13) { _, y, _ -> if (y == 64) Material.GRASS_BLOCK else Material.DIRT }
        build.walls(-14, 64, -14, 14, 67, 14, Material.OAK_FENCE)
        for (x in -10..10 step 5) for (z in -10..10 step 5) {
            build.set(x, 64, z, Material.COARSE_DIRT)
            holes += at(x + 0.5, 65.0, z + 0.5)
        }
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = at((index % 5 - 2) * 5 + 3.0, 65.0, (index / 5 % 5 - 2) * 5 + 3.0)

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.MACE, "<yellow>ピコピコハンマー"))
        p.effect(PotionEffectType.SPEED, -1, 2)
    }

    override fun onTick() {
        moles.entries.removeIf { (m, until) -> (ticks >= until || !m.isValid).also {
            if (it) {
                bury(m, false)
                m.remove()
            }
        } }
        if (ticks % maxOf(4, 14 - ticks / 200) != 0) return
        val hole = holes.filter { h -> moles.keys.none { it.location.distanceSquared(h) < 1 } }.randomOrNull() ?: return
        val kind = listOf(10 to Material.ZOMBIE_HEAD, 2 to Material.PIGLIN_HEAD, 3 to Material.CREEPER_HEAD).weighted()
        val mole = world.spawn(hole.clone().subtract(0.0, 0.7, 0.0), Zombie::class.java) { z ->
            if (pretty) {
                // as wide as the model
                z.setAdult()
                z.isInvisible = true
            } else z.setBaby()
            z.setAI(false)
            z.setGravity(false)
            z.isSilent = true
            if (!pretty) z.equipment.setHelmet(ItemStack(kind))
        }
        kinds[mole] = kind
        if (pretty) dig(mole, hole, kind)
        moles[mole] = ticks + maxOf(22, 60 - ticks / 60)
        world.playSound(hole, Sound.BLOCK_ROOTED_DIRT_BREAK, 1f, 1f)
    }

    override fun onEntityDamage(target: Entity, attacker: Gamer?, e: EntityDamageEvent) {
        e.isCancelled = true
        if (attacker == null || moles.remove(target) == null) return
        val kind = kinds[target]
        bury(target, true)
        when (kind) {
            Material.PIGLIN_HEAD -> attacker.point(5, "金モグラ!")
            Material.CREEPER_HEAD -> {
                attacker.point(-3, "ハズレ!")
                world.spawnParticle(Particle.EXPLOSION, target.location, 1)
                attacker.player.velocity = Vector(0.0, 1.0, 0.0)
            }
            else -> attacker.point(1, "ポコッ")
        }
        world.playSound(target.location, Sound.ENTITY_ITEM_BREAK, 1f, 1.6f)
        target.remove()
    }

    override fun onDeath(g: Gamer, killer: Gamer?) = respawn(g, 0) { at(3.0, 65.0, 3.0) }
    override fun sidebar(g: Gamer) = ranking()
}

/** ニワトリキャッチ: they fall from the sky; click them before they land. */
class ChickenCatch(c: MatchContext) : MeadowGame(c, 16) {
    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.HOPPER, "<yellow>キャッチ! <gray>(ニワトリをクリック)"))
        p.effect(PotionEffectType.SPEED, -1, 2)
        p.effect(PotionEffectType.JUMP_BOOST, -1, 3)
    }

    override fun onTick() {
        if (ticks % maxOf(3, 12 - started) == 0) world.spawn(randomSpot().add(0.0, 18.0, 0.0), Chicken::class.java) {
            if (Random.nextInt(8) == 0) it.isGlowing = true
        }
        for (ch in world.getEntitiesByClass(Chicken::class.java)) if (ch.isOnGround) {
            world.spawnParticle(Particle.CLOUD, ch.location, 6, 0.2, 0.2, 0.2, 0.02)
            ch.remove()
        }
    }

    private fun grab(g: Gamer, ch: Entity) {
        if (ch !is Chicken || !ch.isValid) return
        g.point(if (ch.isGlowing) 5 else 1, "コケッ!")
        world.playSound(ch.location, Sound.ENTITY_CHICKEN_HURT, 1f, 1.3f)
        ch.remove()
    }

    override fun onUseEntity(g: Gamer, target: Entity, e: PlayerInteractEntityEvent) = grab(g, target)
    override fun onEntityDamage(target: Entity, attacker: Gamer?, e: EntityDamageEvent) {
        e.isCancelled = true
        attacker?.let { grab(it, target) }
    }
}

/** 釣り大会: heavy fish, light fish, and a lot of rubbish. */
class FishingContest(c: MatchContext) : Match(c) {
    private val best = HashMap<Gamer, Int>()

    init {
        respawns = true
        freeze = 3
    }

    override fun build() {
        build.disc(0, 60, 0, 15, Material.STONE)
        for (y in 61..64) {
            build.ring(0, y, 0, 15, 1, Material.STONE)
            build.disc(0, y, 0, 14, Material.WATER)
        }
        for (r in 15..18) build.ring(0, 64, 0, r, 1, Material.SPRUCE_PLANKS)
        build.ring(0, 65, 0, 19, 1, Material.SPRUCE_FENCE)
        for (l in circle(world, 0.5, 65.0, 0.5, 17.0, 8)) build.set(l.blockX, 65, l.blockZ, Material.LANTERN)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, 0.5, 65.0, 0.5, 16.0, total)[index]

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.FISHING_ROD, "<aqua>大会用の竿", 1, Enchantment.LURE to 3))
    }

    override fun onFish(g: Gamer, e: PlayerFishEvent) {
        if (e.state == PlayerFishEvent.State.FISHING) {
            e.hook.minWaitTime = 20
            e.hook.maxWaitTime = 90
            return
        }
        if (e.state != PlayerFishEvent.State.CAUGHT_FISH) return
        e.caught?.remove()
        e.expToDrop = 0
        val (name, range) = FISH.weighted()
        val weight = Random.nextInt(range.first, range.last + 1)
        g.point(weight, "$name ${weight}00g")
        if (weight > (best[g] ?: 0)) best[g] = weight
        if (weight >= 60) tell("<gold>${g.name} が大物を釣り上げた! <yellow>$name ${weight / 10.0}kg")
    }

    override fun onDeath(g: Gamer, killer: Gamer?) = respawn(g, 0) { circle(world, 0.5, 65.0, 0.5, 16.0, 1)[0] }
    override fun sidebar(g: Gamer) = gamers.values.sortedByDescending { it.score }.take(8).map { "<white>${it.name} <yellow>${it.score / 10.0}kg" }

    private companion object {
        val FISH = listOf(
            20 to ("タラ" to 5..20), 15 to ("サケ" to 10..30), 8 to ("クマノミ" to 1..4), 6 to ("フグ" to 3..12), 10 to ("長靴" to 1..1), 8 to ("空き缶" to 1..1),
            5 to ("マグロ" to 40..90), 3 to ("ダイオウイカ" to 60..120), 1 to ("クジラ" to 200..300), 4 to ("村長の入れ歯" to 0..0), 3 to ("金の延べ棒" to 50..50),
        )
    }
}

/** 連打王. That is all there is to it. */
class ButtonMasher(c: MatchContext) : Match(c) {
    private val last = HashMap<Gamer, Int>()
    private val labels = HashMap<Gamer, TextDisplay>()

    init {
        freeze = 5
    }

    override fun build() {
        build.disc(0, 64, 0, 9, Material.REDSTONE_BLOCK)
        build.ring(0, 65, 0, 10, 3, Material.GLASS)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, 0.5, 65.0, 0.5, 6.0, total)[index]

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.STONE_BUTTON, "<red><bold>連打しろ!! <gray>(左クリック)"))
        labels[g] = world.spawn(p.location.add(0.0, 2.6, 0.0), TextDisplay::class.java) { it.billboard = Display.Billboard.CENTER }
    }

    override fun onSwing(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        // at most one per tick, so autoclickers gain little
        if (last.put(g, ticks) == ticks) return
        g.score++
        g.player.level = g.score
        g.player.playSound(g.player.location, Sound.UI_BUTTON_CLICK, 0.4f, minOf(2f, 0.5f + g.score / 150f))
    }

    override fun onMove(g: Gamer, from: Location, to: Location) {
        labels[g]?.teleport(to.clone().add(0.0, 2.6, 0.0))
    }

    override fun onTick() {
        if (ticks % 5 == 0) labels.forEach { (g, l) -> l.text(mm("<gold><bold>${g.score}")) }
    }

    override fun onLeave(g: Gamer) {
        labels.remove(g)?.remove()
    }

    override fun sidebar(g: Gamer) = ranking("回")
}

/** ロシアンルーレット: press one of the buttons left, one of them blows you up. */
class RussianButtons(c: MatchContext) : Match(c) {
    private val buttons = HashSet<Block>()
    private var bomb: Block? = null
    private var turn: Gamer? = null
    private var until = 0
    private var pressed = 0

    override fun build() {
        build.disc(0, 64, 0, 9, Material.BLACKSTONE)
        build.disc(0, 64, 0, 3, Material.CRIMSON_PLANKS)
        build.ring(0, 65, 0, 10, 2, Material.IRON_BARS)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, 0.5, 65.0, 0.5, 7.0, total)[index]

    override fun onStart() = lay()

    private fun lay() {
        buttons.clear()
        build.fill(-3, 65, -3, 3, 65, 3, Material.AIR)
        val data = Material.STONE_BUTTON.createBlockData("[face=floor]")
        val spots = (-2..2).flatMap { x -> (-2..2).map { z -> x to z } }.filter { (x, z) -> (x + z) % 2 == 0 }.shuffled().take(minOf(13, active.size * 2 + 2))
        for ((x, z) in spots) {
            build.set(x, 65, z, data)
            buttons += world.getBlockAt(x, 65, z)
        }
        bomb = buttons.random()
        tell("<gray>${buttons.size}個のボタンが並びました。<red>1つだけ爆弾です")
        next()
    }

    private fun next() {
        val list = active
        if (list.isEmpty()) return
        turn = list[(list.indexOf(turn) + 1) % list.size]
        until = ticks + 200
        val g = turn!!
        list.forEach { it.player.isGlowing = it === g }
        g.player.showTitle(titleOf("<red>あなたの番です", "<white>ボタンを1つ押せ (10秒)", 0, 40))
        tell("<yellow>${g.name}</yellow> <gray>の番です")
    }

    override fun onTick() {
        val g = turn ?: return
        if (g.id !in gamers || !g.alive) return next()
        if (ticks >= until) press(g, buttons.random())
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        val b = e.clickedBlock ?: return
        if (b !in buttons) return
        if (g !== turn) return g.player.sendActionBar(mm("<red>あなたの番ではありません"))
        press(g, b)
    }

    private fun press(g: Gamer, b: Block) {
        pressed++
        buttons -= b
        b.setType(Material.AIR, false)
        if (b != bomb) {
            world.playSound(b.location, Sound.BLOCK_DISPENSER_FAIL, 1f, 1f)
            tell("<gray>カチッ… <green>セーフ!")
            g.score++
            return next()
        }
        world.spawnParticle(Particle.EXPLOSION_EMITTER, g.player.location, 1)
        world.playSound(g.player.location, Sound.ENTITY_GENERIC_EXPLODE, 1f, 1f)
        kill(g)
        if (state == MatchState.PLAYING) {
            turn = null
            lay()
        }
    }

    override fun onTimeUp() = finish(alive)
    override fun sidebar(g: Gamer) = listOf("<gray>残りボタン <white>${buttons.size}", "<gray>爆発率 <red>${100 / maxOf(1, buttons.size)}%")

    override val showsTotal get() = false
    override fun phase() = turn?.let { Phase("${it.name} の番", until - ticks) }
}

/** 鉱石ラッシュ: dig a cube of ores, deeper ones are better. */
class OreRush(c: MatchContext) : Match(c) {
    private val half = 14

    init {
        mode = GameMode.SURVIVAL
        freeze = 3
        respawns = true
    }

    override fun build() {
        build.fill(-half, 40, -half, half, 64, half) { x, y, z ->
            val depth = 64 - y
            when {
                y == 40 || x == -half || x == half || z == -half || z == half -> Material.BEDROCK
                else -> {
                    val roll = Random.nextInt(1000)
                    when {
                        roll < depth / 3 -> Material.DIAMOND_ORE
                        roll < depth / 2 + 2 -> Material.EMERALD_ORE
                        roll < 12 + depth * 2 -> Material.GOLD_ORE
                        roll < 50 + depth * 2 -> Material.IRON_ORE
                        roll < 110 + depth -> Material.COAL_ORE
                        roll in 990..993 -> Material.TNT
                        else -> if (depth > 14) Material.DEEPSLATE else Material.STONE
                    }
                }
            }
        }
        build.walls(-half, 65, -half, half, 69, half, Material.GLASS)
        voidY = 20.0
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, 0.5, 65.0, 0.5, 9.0, total)[index]

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.DIAMOND_PICKAXE, "<aqua>採掘ツルハシ", 1, Enchantment.EFFICIENCY to 5))
        p.effect(PotionEffectType.NIGHT_VISION, -1)
        p.effect(PotionEffectType.HASTE, -1, 2)
    }

    override fun onBreak(g: Gamer, b: Block, e: BlockBreakEvent): Boolean {
        if (b.type == Material.BEDROCK || b.type == Material.GLASS) return false
        e.isDropItems = false
        e.expToDrop = 0
        when (b.type) {
            Material.COAL_ORE -> g.point(1, "石炭")
            Material.IRON_ORE -> g.point(2, "鉄")
            Material.GOLD_ORE -> g.point(5, "金")
            Material.EMERALD_ORE -> g.point(12, "エメラルド")
            Material.DIAMOND_ORE -> g.point(20, "ダイヤ!")
            Material.TNT -> {
                g.point(-5, "TNTだった!")
                world.spawnParticle(Particle.EXPLOSION, b.location, 3)
                world.playSound(b.location, Sound.ENTITY_GENERIC_EXPLODE, 1f, 1f)
                g.player.velocity = Vector(0.0, 0.6, 0.0)
            }
            else -> {}
        }
        return true
    }

    override fun onDeath(g: Gamer, killer: Gamer?) = respawn(g, 0) { at(0.5, 66.0, 0.5) }
    override fun sidebar(g: Gamer) = ranking()
}

/** ゾンビサバイバル: together against waves; points per kill, upgrades between waves. */
class ZombieWaves(c: MatchContext) : Match(c) {
    private var wave = 0
    private var nextWave = 60
    private val mobs = HashSet<Entity>()
    /** Of this wave, not spawned yet. */
    private var pending = 0

    init {
        coop = true
        moveItems = true
        freeze = 3
    }

    override fun build() {
        build.fill(-22, 64, -22, 22, 64, 22) { x, _, z -> if (Random.nextInt(6) == 0) Material.COARSE_DIRT else if ((x * x + z * z) < 40) Material.STONE_BRICKS else Material.PODZOL }
        build.walls(-23, 64, -23, 23, 70, 23, Material.DARK_OAK_PLANKS)
        repeat(24) {
            val x = Random.nextInt(-19, 19)
            val z = Random.nextInt(-19, 19)
            if (x * x + z * z < 50) return@repeat
            build.set(x, 65, z, Material.STONE_BRICK_WALL)
            if (Random.nextBoolean()) build.set(x, 66, z, Material.STONE_BRICK_SLAB)
        }
        for ((x, z) in listOf(5 to 5, -5 to 5, 5 to -5, -5 to -5)) build.set(x, 65, z, Material.SOUL_LANTERN)
        world.time = 18000
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, 0.5, 65.0, 0.5, 3.5, total)[index]

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.STONE_SWORD), item(Material.BOW, null, 1, Enchantment.INFINITY to 1), item(Material.COOKED_BEEF, null, 16))
        p.inventory.setItem(17, item(Material.ARROW))
        p.inventory.setChestplate(item(Material.LEATHER_CHESTPLATE))
        p.effect(PotionEffectType.NIGHT_VISION, -1)
    }

    override fun recordOf(g: Gamer) = wave.toLong().takeIf { it > 0 }

    private fun startWave() {
        wave++
        title("<dark_green>ウェーブ $wave", if (wave % 5 == 0) "<red>ボス出現!" else "", 5, 40)
        sound(Sound.ENTITY_ZOMBIE_AMBIENT, 0.6f)
        // the fallen come back every few waves
        if (wave % 3 == 1 && wave > 1) gamers.values.filter { !it.alive }.forEach {
            it.alive = true
            respawn(it, 0) { at(0.5, 65.0, 0.5) }
            tell("<green>${it.name} が復活した!")
        }
        val count = minOf(60, 4 + wave * 2 + alive.size * 2)
        repeat(count) { i -> later(i * 8 + 1) { if (state == MatchState.PLAYING) mob() } }
        if (wave % 5 == 0) later(40) { boss() }
        pending = count
    }

    private fun edge(): Location {
        val a = Random.nextInt(-20, 21) + 0.5
        val far = if (Random.nextBoolean()) 20.5 else -19.5
        return if (Random.nextBoolean()) at(a, 65.0, far) else at(far, 65.0, a)
    }

    private fun mob() {
        pending--
        val type = buildList {
            add(10 to Zombie::class.java)
            if (wave >= 2) add(3 to org.bukkit.entity.Spider::class.java)
            if (wave >= 3) add(4 to org.bukkit.entity.Skeleton::class.java)
            if (wave >= 4) add(3 to org.bukkit.entity.Husk::class.java)
            if (wave >= 6) add(2 to org.bukkit.entity.Creeper::class.java)
            if (wave >= 8) add(2 to org.bukkit.entity.Vindicator::class.java)
        }.weighted()
        spawnMob(type, 1.0 + wave * 0.08)
    }

    private fun spawnMob(type: Class<out Mob>, strength: Double): Mob = world.spawn(edge(), type) { m ->
        m.removeWhenFarAway = false
        (m as? org.bukkit.entity.Ageable)?.setAdult()
        m.getAttribute(Attribute.MAX_HEALTH)?.let { it.baseValue *= strength }
        m.getAttribute(Attribute.FOLLOW_RANGE)?.baseValue = 60.0
        m.health = m.getAttribute(Attribute.MAX_HEALTH)!!.value
        if (m is Zombie || m is org.bukkit.entity.Skeleton) m.equipment.setHelmet(ItemStack(Material.LEATHER_HELMET))
        m.target = active.randomOrNull()?.player
        mobs += m
    }

    private fun boss() {
        val boss = spawnMob(Zombie::class.java, 6.0 + wave).apply {
            customName(mm("<dark_red><bold>ゾンビの親玉"))
            isCustomNameVisible = true
            getAttribute(Attribute.SCALE)?.baseValue = 2.2
            getAttribute(Attribute.ATTACK_DAMAGE)?.baseValue = 9.0
            equipment.setHelmet(ItemStack(Material.GOLDEN_HELMET))
        }
        if (!allDressed()) return
        boss.equipment!!.clear()
        boss.isInvisible = true
        val s = stage(boss.location)
        kings[boss] = s to Puppet(s, Rig.LICH, 2.15f)
    }

    /** Bosses with models. */
    private val kings = HashMap<Mob, Pair<Stage, Puppet>>()

    private fun reign() = kings.entries.removeIf { (m, look) ->
        val (s, puppet) = look
        if (!m.isValid) {
            s.clear()
            return@removeIf true
        }
        val prey = m.target
        if (ticks % 24 == 0 && prey != null && prey.world == m.world && prey.location.distanceSquared(m.location) < 14) puppet.act(Puppet.Action.STRIKE)
        puppet.update(m.location, 2)
        false
    }

    override fun onTick() {
        if (ticks % 2 == 0) reign()
        if (nextWave > 0) {
            if (ticks < nextWave) return
            nextWave = 0
            return startWave()
        }
        if (ticks % 20 != 0) return
        mobs.removeIf { !it.isValid }
        mobs.forEach { m -> if ((m as Mob).target == null) m.target = active.randomOrNull()?.player }
        if (pending > 0 || mobs.isNotEmpty()) return
        nextWave = ticks + 160
        tell("<green>ウェーブ $wave クリア! <gray>次は8秒後")
        active.forEach { reward(it) }
    }

    private fun reward(g: Gamer) {
        val inv = g.player.inventory
        g.player.health = g.player.getAttribute(Attribute.MAX_HEALTH)!!.value
        when (wave) {
            1 -> inv.addItem(item(Material.LEATHER_LEGGINGS), item(Material.SHIELD))
            2 -> inv.setItem(0, item(Material.IRON_SWORD))
            3 -> inv.setChestplate(item(Material.IRON_CHESTPLATE))
            4 -> inv.addItem(item(Material.GOLDEN_APPLE, null, 2))
            5 -> inv.setItem(0, item(Material.DIAMOND_SWORD, null, 1, Enchantment.SWEEPING_EDGE to 2))
            6 -> inv.setHelmet(item(Material.IRON_HELMET))
            7 -> inv.setLeggings(item(Material.DIAMOND_LEGGINGS))
            8 -> inv.setItem(1, item(Material.BOW, null, 1, Enchantment.INFINITY to 1, Enchantment.POWER to 4, Enchantment.FLAME to 1))
            9 -> inv.setChestplate(item(Material.DIAMOND_CHESTPLATE, null, 1, Enchantment.PROTECTION to 2))
            10 -> inv.setItem(0, item(Material.NETHERITE_SWORD, null, 1, Enchantment.SHARPNESS to 4, Enchantment.FIRE_ASPECT to 1))
            else -> inv.addItem(item(Material.GOLDEN_APPLE, null, 2))
        }
    }

    override fun onEntityDeath(target: Entity, killer: Gamer?, e: EntityDeathEvent) {
        mobs -= target
        killer?.point(1, "キル")
    }

    override fun onDeath(g: Gamer, killer: Gamer?) {
        eliminate(g)
    }

    override fun checkEnd() {
        if (state == MatchState.PLAYING && alive.isEmpty()) finish(emptyList(), "ウェーブ $wave で全滅…")
    }

    override fun onTimeUp() = finish(gamers.values, "ウェーブ ${wave} まで生き残った!")
    override fun sidebar(g: Gamer) = listOf("<gray>ウェーブ <white>$wave", "<gray>敵 <white>${mobs.size + maxOf(0, pending)}") + ranking("キル", 6)

    override fun phase() = if (nextWave > ticks) Phase("次のウェーブまで", nextWave - ticks) else null
}

/** 色かけ鬼: a colour is called; the last to touch a block of it is out. */
class ColorRush(c: MatchContext) : Match(c) {
    private val colors = Dye.entries.take(10)
    private var target = colors.first()
    private val safe = LinkedHashSet<Gamer>()
    private var until = 60
    private var running = false
    private var round = 0

    override fun build() {
        build.disc(0, 64, 0, 20, Material.LIGHT_GRAY_CONCRETE)
        build.ring(0, 65, 0, 21, 4, Material.GLASS)
        scatter()
    }

    private fun scatter() {
        for (x in -19..19) for (z in -19..19) if (build.get(x, 65, z) != Material.AIR) build.set(x, 65, z, Material.AIR)
        for (d in colors) repeat(3) {
            val a = Random.nextDouble(PI * 2)
            val r = Random.nextDouble(6.0, 18.0)
            build.set((cos(a) * r).toInt(), 65, (sin(a) * r).toInt(), d.wool)
        }
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, 0.5, 65.0, 0.5, 4.0, total)[index]

    override fun onTick() {
        if (ticks >= until) {
            if (running) {
                val out = active.filter { it !in safe }
                if (safe.isEmpty()) tell("<yellow>誰も触れなかった!") else out.forEach { kill(it, silent = true) }
                running = false
                until = ticks + 40
                return
            }
            round++
            scatter()
            safe.clear()
            running = true
            target = colors.filter { d -> (-19..19).any { x -> (-19..19).any { z -> build.get(x, 65, z) == d.wool } } }.random()
            until = ticks + maxOf(60, 200 - round * 10)
            // the word and its colour do not match, of course
            val paint = colors.random()
            title("<${paint.tag}><bold>${target.label}", "<gray>この文字の色の羊毛に触れろ! (右クリックか左クリック)", 0, 60)
            sound(Sound.BLOCK_NOTE_BLOCK_PLING, 1.4f)
        }
        if (running && active.isNotEmpty() && safe.size >= maxOf(1, active.size - 1)) until = minOf(until, ticks + 1)
    }

    private fun touch(g: Gamer, b: Block?) {
        if (!running || b == null || !b.type.name.endsWith("_WOOL")) return
        if (b.type != target.wool) return g.player.sendActionBar(mm("<red>違う色!"))
        if (safe.add(g)) {
            g.point(1, "${safe.size}番目にタッチ!")
        }
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = touch(g, e.clickedBlock)
    override fun onSwing(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = touch(g, e.clickedBlock)
    override fun onTimeUp() = finish(alive)
    override fun sidebar(g: Gamer) = listOf("<gray>ラウンド <white>$round")

    override fun phase() = if (running) Phase("羊毛に触れるまで", until - ticks) else null
}

/** 巨大化レース: eat cake to grow; the biggest wins, small ones can bite. */
class CakeGiants(c: MatchContext) : MeadowGame(c, 22) {
    init {
        pvp = true
    }

    override fun kit(p: Player, g: Gamer) = resize(g)

    private fun resize(g: Gamer) {
        val size = 0.5 + g.score * 0.06
        g.player.getAttribute(Attribute.SCALE)?.baseValue = minOf(6.0, size)
        g.player.walkSpeed = (0.26f - g.score * 0.002f).coerceAtLeast(0.14f)
        g.player.getAttribute(Attribute.STEP_HEIGHT)?.baseValue = maxOf(0.6, size * 0.6)
    }

    override fun onTick() {
        if (ticks % maxOf(3, 14 - started) == 0) randomSpot().let { build.set(it.blockX, 65, it.blockZ, if (Random.nextInt(12) == 0) Material.PUMPKIN else Material.CAKE) }
        for (g in active) {
            val b = g.player.location.block
            for (dx in -1..1) for (dz in -1..1) {
                val t = b.getRelative(dx, 0, dz)
                if (t.type != Material.CAKE && t.type != Material.PUMPKIN) continue
                g.point(if (t.type == Material.CAKE) 1 else 5, "もぐもぐ")
                t.setType(Material.AIR, false)
                world.playSound(t.location, Sound.ENTITY_GENERIC_EAT, 1f, 1f)
                resize(g)
            }
        }
    }

    /** A bite takes some of the size over. */
    override fun onHit(attacker: Gamer, victim: Gamer, e: org.bukkit.event.entity.EntityDamageByEntityEvent) {
        e.damage = 0.01
        if (victim.score <= 0 || victim.player.noDamageTicks > 0) return
        val n = maxOf(1, victim.score / 15)
        victim.score -= n
        attacker.point(n, "かじった!")
        resize(victim)
        resize(attacker)
    }
}
