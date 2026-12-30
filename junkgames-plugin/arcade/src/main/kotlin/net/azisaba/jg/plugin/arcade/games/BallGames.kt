package net.azisaba.jg.plugin.arcade.games

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import net.azisaba.jg.plugin.arcade.Dye
import net.azisaba.jg.plugin.arcade.Gamer
import net.azisaba.jg.plugin.arcade.Match
import net.azisaba.jg.plugin.arcade.MatchContext
import net.azisaba.jg.plugin.arcade.Prop
import net.azisaba.jg.plugin.arcade.Side
import net.azisaba.jg.plugin.arcade.item
import net.azisaba.jg.plugin.arcade.leather
import net.azisaba.jg.plugin.arcade.mm
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.event.entity.ProjectileHitEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.potion.PotionEffectType
import org.bukkit.util.Vector
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f

/** サッカー with a ball of our own, since entities do not bounce well. */
class Soccer(c: MatchContext) : Match(c) {
    private val halfX = 12
    private val halfZ = 22
    private var pos = Vector(0.5, 66.0, 0.5)
    private var speed = Vector()
    private var ball: BlockDisplay? = null
    private var model: Prop? = null
    private val roll = Quaternionf()
    private var kicker: Gamer? = null
    private var pause = 0
    private val kickedAt = HashMap<Gamer, Int>()

    init {
        sides = listOf(Side(Dye.RED), Side(Dye.BLUE))
        freeze = 3
    }

    override fun build() {
        build.fill(-halfX, 64, -halfZ, halfX, 64, halfZ) { x, _, z -> if (z == 0 || abs(z) == halfZ || abs(x) == halfX) Material.WHITE_CONCRETE else if (Math.floorMod(z, 6) < 3) Material.LIME_CONCRETE else Material.GREEN_CONCRETE }
        build.walls(-halfX - 1, 65, -halfZ - 1, halfX + 1, 69, halfZ + 1, Material.GLASS)
        build.walls(-halfX - 1, 70, -halfZ - 1, halfX + 1, 74, halfZ + 1, Material.BARRIER)
        for ((s, d) in listOf(sides[0] to -1, sides[1] to 1)) {
            val z = d * (halfZ + 1)
            build.fill(-GOAL - 1, 65, z, GOAL + 1, 68, z, s.dye.wool)
            build.fill(-GOAL, 65, z, GOAL, 67, z, Material.AIR)
            // the net, behind the line
            build.fill(-GOAL, 64, z, GOAL, 64, z + d * 2, s.dye.block("CONCRETE"))
            build.fill(-GOAL - 1, 65, z + d * 3, GOAL + 1, 68, z + d * 3, Material.IRON_BARS)
            for (x in listOf(-GOAL - 1, GOAL + 1)) build.fill(x, 65, z, x, 68, z + d * 2, s.dye.wool)
            build.fill(-GOAL - 1, 68, z, GOAL + 1, 68, z + d * 2, s.dye.wool)
        }
    }

    private fun home(g: Gamer) = if (g.team === sides[0]) at(Random.nextInt(-8, 9) + 0.5, 65.0, -9.5) else at(Random.nextInt(-8, 9) + 0.5, 65.0, 10.5, 180f)
    override fun spawn(g: Gamer, index: Int, total: Int) = home(g)

    override fun kit(p: Player, g: Gamer) {
        val color = g.team!!.dye.color
        p.inventory.setChestplate(leather(Material.LEATHER_CHESTPLATE, color))
        p.inventory.setLeggings(leather(Material.LEATHER_LEGGINGS, color))
        p.inventory.setItem(0, item(Material.LEATHER_BOOTS, "<yellow>キック <gray>(ボールの近くでクリック)"))
        p.effect(PotionEffectType.SPEED, -1, 1)
    }

    override fun onStart() {
        ball = world.spawn(at(0.5, 66.0, 0.5), BlockDisplay::class.java) {
            it.block = Material.SLIME_BLOCK.createBlockData()
            it.transformation = it.transformation.apply { scale.set(Vector3f(0.9f, 0.9f, 0.9f)); translation.set(-0.45f, -0.45f, -0.45f) }
            it.teleportDuration = 1
            it.isGlowing = true
        }
        val s = stage(at(0.5, 66.0, 0.5))
        s.instead(ball!!)
        model = s.prop("ball").also {
            it.pose(Matrix4f().scale(0.95f))
            it.display.isGlowing = true
        }
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = kick(g)
    override fun onSwing(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = kick(g)

    private fun kick(g: Gamer) {
        val p = g.player
        if (ticks < pause || ticks - (kickedAt[g] ?: -99) < 8 || p.location.add(0.0, 0.6, 0.0).toVector().distance(pos) > 3.2) return
        kickedAt[g] = ticks
        kicker = g
        speed = p.location.direction.multiply(1.15).also { it.y = maxOf(0.25, it.y + 0.25) }
        world.playSound(p.location, Sound.ENTITY_SLIME_ATTACK, 1f, 0.8f)
    }

    override fun onTick() {
        if (ticks < pause) return
        for (g in active) {
            // dribbling: running into the ball pushes it
            val l = g.player.location.toVector().setY(pos.y)
            if (l.distance(pos) > 1.1 || pos.y - g.player.y > 2) continue
            val push = pos.clone().subtract(l).setY(0)
            if (push.lengthSquared() < 0.001) continue
            speed.add(push.normalize().multiply(0.13)).also { if (it.length() > 1.2) it.normalize().multiply(1.2) }
            kicker = g
        }
        speed.y -= 0.045
        pos.add(speed)
        if (pos.y < 65.45) {
            pos.y = 65.45
            speed.y = if (speed.y < -0.12) -speed.y * 0.6 else 0.0
            speed.x *= 0.96
            speed.z *= 0.96
        }
        if (pos.y > 73) {
            pos.y = 73.0
            speed.y = -abs(speed.y) * 0.5
        }
        if (pos.x !in -halfX + 0.45..halfX + 0.55) {
            pos.x = pos.x.coerceIn(-halfX + 0.45, halfX + 0.55)
            speed.x *= -0.7
        }
        if (pos.z !in -halfZ + 0.45..halfZ + 0.55) {
            if (abs(pos.x - 0.5) < GOAL + 0.5 && pos.y < 68) return goal(if (pos.z > 0) sides[0] else sides[1])
            pos.z = pos.z.coerceIn(-halfZ + 0.45, halfZ + 0.55)
            speed.z *= -0.7
        }
        ball?.teleport(at(pos.x, pos.y, pos.z))
        model?.let {
            it.move(at(pos.x, pos.y, pos.z), 1)
            // rolls the way it goes
            val way = hypot(speed.x, speed.z)
            if (way > 0.01) it.pose(Matrix4f().rotate(roll.premul(Quaternionf().rotateAxis((way / 0.45).toFloat(), (speed.z / way).toFloat(), 0f, (-speed.x / way).toFloat()))).scale(0.95f), 1)
        }
        if (speed.lengthSquared() > 0.3) world.spawnParticle(Particle.CLOUD, pos.x, pos.y, pos.z, 1, 0.0, 0.0, 0.0, 0.0)
    }

    private fun goal(scorer: Side) {
        scorer.score++
        val k = kicker
        val own = k != null && k.team !== scorer
        if (k != null && !own) k.point(1, "ゴール!")
        title("<gold><bold>ゴール!!", "${sides[0].label} <white>${sides[0].score} - ${sides[1].score}</white> ${sides[1].label}", 0, 40)
        tell("${scorer.label} <yellow>の得点! " + if (own) "<red>${k.name} のオウンゴール…" else "<white>${k?.name ?: ""}")
        firework(at(pos.x, pos.y, pos.z), scorer.dye.color)
        sound(Sound.ENTITY_PLAYER_LEVELUP, 1f)
        if (scorer.score >= 5) return finish(scorer)
        pause = ticks + 50
        pos = Vector(0.5, 68.0, 0.5)
        speed = Vector()
        kicker = null
        ball?.teleport(at(0.5, 68.0, 0.5))
        model?.move(at(0.5, 68.0, 0.5), 0)
        later(20) { active.forEach { it.player.teleport(home(it)) } }
    }

    override fun onFall(g: Gamer) {
        g.player.teleport(home(g))
    }

    override fun sidebar(g: Gamer) = sideScores()

    private companion object {
        /** Half of the goal's width. */
        const val GOAL = 3
    }
}

/** ドッジボール: one hit and out, unless it is caught. */
class Dodgeball(c: MatchContext) : Match(c) {
    private val catching = HashMap<Gamer, Int>()
    private val ready = HashMap<Gamer, Int>()

    init {
        sides = listOf(Side(Dye.RED), Side(Dye.BLUE))
        freeze = 3
    }

    override fun build() {
        build.fill(-9, 64, -14, 9, 64, 14) { x, _, z -> if (z == 0) Material.WHITE_CONCRETE else if (abs(z) == 14 || abs(x) == 9) Material.YELLOW_CONCRETE else if (z < 0) Material.RED_TERRACOTTA else Material.BLUE_TERRACOTTA }
        build.walls(-10, 64, -15, 10, 70, 15, Material.GLASS)
    }

    private fun sign(g: Gamer) = if (g.team === sides[0]) -1 else 1
    override fun spawn(g: Gamer, index: Int, total: Int) = at(Random.nextInt(-7, 8) + 0.5, 65.0, sign(g) * 10 + 0.5, if (sign(g) < 0) 0f else 180f)

    override fun kit(p: Player, g: Gamer) {
        p.inventory.setChestplate(leather(Material.LEATHER_CHESTPLATE, g.team!!.dye.color))
        p.inventory.addItem(item(Material.SNOWBALL, "<yellow>ボール", 1))
        p.sendMessage(mm("<gray>スニークした瞬間から0.8秒はキャッチの構え。成功すると<red>投げた人がアウト</red>です"))
    }

    override fun onMove(g: Gamer, from: Location, to: Location) {
        if ((to.z - 0.5) * sign(g) < 0.6) g.player.velocity = Vector(0.0, 0.2, sign(g) * 0.6)
    }

    override fun onTick() {
        // past the line in spite of the push: put back
        for (g in active) if ((g.player.z - 0.5) * sign(g) < -0.8) g.player.teleport(g.player.location.apply { z = 0.5 + sign(g) * 2 })
        if (ticks % 40 != 0) return
        val there = world.getEntitiesByClass(Item::class.java).size
        for (d in listOf(-1, 1)) if (there < 8) ballAt(at(Random.nextInt(-7, 8) + 0.5, 65.5, d * Random.nextInt(3, 12) + 0.5))
    }

    private fun ballAt(l: Location) {
        world.dropItem(l, item(Material.SNOWBALL, "<yellow>ボール")).velocity = Vector()
    }

    override fun onPickup(g: Gamer, item: Item) = !g.player.inventory.contains(Material.SNOWBALL, 3)

    override fun onSneak(g: Gamer) {
        if (ticks < (ready[g] ?: 0)) return
        ready[g] = ticks + 50
        catching[g] = ticks + 16
        g.player.sendActionBar(mm("<aqua>構えた!"))
        world.spawnParticle(Particle.ENCHANT, g.player.location.add(0.0, 1.0, 0.0), 20, 0.4, 0.6, 0.4)
    }

    override fun onProjectile(shooter: Gamer, projectile: Projectile, e: ProjectileHitEvent) {
        val hit = (e.hitEntity as? Player)?.let { gamer(it) }
        if (hit == null) return ballAt(projectile.location)
        if (hit.team === shooter.team || !hit.alive) return
        if (ticks <= (catching[hit] ?: -1)) {
            hit.player.inventory.addItem(item(Material.SNOWBALL, "<yellow>ボール"))
            hit.score++
            tell("<aqua>${hit.name} がキャッチ!")
            return kill(shooter, hit)
        }
        shooter.score++
        kill(hit, shooter)
    }

    override fun onTimeUp() {
        val (a, b) = sides.map { s -> alive.count { it.team === s } }
        if (a == b) finish(emptyList(), "引き分け!") else finish(if (a > b) sides[0] else sides[1])
    }

    override fun sidebar(g: Gamer) = sides.map { s -> "${s.label} <white>残り${alive.count { it.team === s }}人" }
}
