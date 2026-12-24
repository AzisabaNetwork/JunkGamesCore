package net.azisaba.jg.plugin.arcade.games

import net.azisaba.jg.plugin.arcade.Dye
import net.azisaba.jg.plugin.arcade.Gamer
import net.azisaba.jg.plugin.arcade.Match
import net.azisaba.jg.plugin.arcade.MatchContext
import net.azisaba.jg.plugin.arcade.MatchState
import net.azisaba.jg.plugin.arcade.Side
import net.azisaba.jg.plugin.arcade.circle
import net.azisaba.jg.plugin.arcade.item
import net.azisaba.jg.plugin.arcade.leather
import net.azisaba.jg.plugin.arcade.mm
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.attribute.Attribute
import org.bukkit.block.Block
import org.bukkit.enchantments.Enchantment
import org.bukkit.entity.AbstractArrow
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.ProjectileHitEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.potion.PotionEffectType
import org.bukkit.util.Vector
import kotlin.math.hypot
import kotlin.random.Random

/** Free-for-all fights with respawns in a walled arena full of cover. */
abstract class ArenaGame(c: MatchContext, protected val size: Int = 22) : Match(c) {
    protected val points = ArrayList<Location>()

    init {
        pvp = true
        respawns = true
        freeze = 3
    }

    override fun build() {
        build.fill(-size, 64, -size, size, 64, size) { x, _, z -> if ((x + 100) / 4 % 2 == (z + 100) / 4 % 2) Material.POLISHED_ANDESITE else Material.STONE_BRICKS }
        build.walls(-size - 1, 64, -size - 1, size + 1, 71, size + 1, Material.DEEPSLATE_BRICKS)
        build.walls(-size - 1, 72, -size - 1, size + 1, 84, size + 1, Material.BARRIER)
        val m = listOf(Material.MOSSY_STONE_BRICKS, Material.BRICKS, Material.OAK_PLANKS)
        repeat(size * size / 14) {
            val x = Random.nextInt(-size + 2, size - 2)
            val z = Random.nextInt(-size + 2, size - 2)
            val w = Random.nextInt(0, 4)
            val alongX = Random.nextBoolean()
            build.fill(x, 65, z, x + if (alongX) w else 0, 65 + Random.nextInt(0, 3), z + if (alongX) 0 else w, m.random())
        }
        build.fill(-4, 68, -4, 4, 68, 4, Material.SMOOTH_STONE)
        for (i in 0..3) build.fill(-1, 65 + i, -8 + i, 1, 65 + i, -8 + i, Material.SMOOTH_STONE)
        for (x in -size + 1 until size step 3) for (z in -size + 1 until size step 3) {
            if (build.get(x, 65, z).isAir && build.get(x, 66, z).isAir) points += at(x + 0.5, 65.0, z + 0.5, Random.nextInt(360).toFloat())
        }
        points.shuffle()
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = points[index % points.size]

    /** As far from everyone else as possible, out of a few candidates. */
    protected fun freeSpot(g: Gamer): Location = points.shuffled().take(12).maxBy { l -> active.filter { it !== g }.minOfOrNull { it.player.location.distanceSquared(l) } ?: 0.0 }

    override fun onDeath(g: Gamer, killer: Gamer?) {
        killer?.point(1, "キル")
        respawn(g, 2) { freeSpot(g) }
    }

    override fun sidebar(g: Gamer) = ranking("キル")
}

/** One arrow, one hit; a kill gives the arrow back. */
class OneInTheQuiver(c: MatchContext) : ArenaGame(c) {
    private val goal = 20

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.WOODEN_SWORD), item(Material.BOW), item(Material.ARROW))
    }

    override fun onHit(attacker: Gamer, victim: Gamer, e: EntityDamageByEntityEvent) {
        if (e.damager is AbstractArrow) e.damage = 100.0
    }

    override fun onProjectile(shooter: Gamer, projectile: Projectile, e: ProjectileHitEvent) {
        if (e.hitBlock != null) projectile.remove()
    }

    override fun onDeath(g: Gamer, killer: Gamer?) {
        super.onDeath(g, killer)
        killer ?: return
        if (!killer.respawning) killer.player.inventory.addItem(item(Material.ARROW))
        if (killer.score >= goal) finish(listOf(killer))
    }
}

/** Railguns: right click, whoever is in the line explodes. */
class Quake(c: MatchContext) : ArenaGame(c, 26) {
    private val goal = 25

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.DIAMOND_HOE, "<aqua>レールガン <gray>(右クリックで発射)"), item(Material.FEATHER, "<white>ダッシュ <gray>(右クリック)"))
        p.effect(PotionEffectType.SPEED, -1, 2)
        p.effect(PotionEffectType.JUMP_BOOST, -1, 2)
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        val p = g.player
        if (item == null || p.hasCooldown(item.type)) return
        when (item.type) {
            Material.FEATHER -> {
                p.setCooldown(Material.FEATHER, 60)
                p.velocity = p.location.direction.multiply(1.4).setY(0.35)
            }
            Material.DIAMOND_HOE -> {
                p.setCooldown(Material.DIAMOND_HOE, 26)
                shoot(g)
            }
            else -> {}
        }
    }

    private fun shoot(g: Gamer) {
        val p = g.player
        val eye = p.eyeLocation
        val dir = eye.direction
        val wall = world.rayTraceBlocks(eye, dir, 90.0, FluidCollisionMode.NEVER, true)?.hitPosition?.distance(eye.toVector()) ?: 90.0
        var d = 1.0
        while (d < wall) {
            world.spawnParticle(Particle.ELECTRIC_SPARK, eye.clone().add(dir.clone().multiply(d)), 1, 0.0, 0.0, 0.0, 0.0)
            d += 0.7
        }
        world.playSound(eye, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 1f, 1.6f)
        val hit = active.filter { it !== g && it.player.boundingBox.expand(0.25).rayTrace(eye.toVector(), dir, wall) != null && it.player.noDamageTicks < 30 }
        hit.forEach {
            firework(it.player.location, org.bukkit.Color.AQUA)
            kill(it, g)
        }
        if (hit.size > 1) tell("<gold><bold>${g.name} ${hit.size}枚抜き!")
        if (g.score >= goal) finish(listOf(g))
    }
}

/** Every kill gives the next weapon; the last one is a carrot. */
class GunGame(c: MatchContext) : ArenaGame(c) {
    private val level = HashMap<Gamer, Int>()
    private val weapons = listOf(
        item(Material.NETHERITE_AXE), item(Material.DIAMOND_SWORD), item(Material.BOW, null, 1, Enchantment.POWER to 3, Enchantment.INFINITY to 1),
        item(Material.IRON_SWORD), item(Material.TRIDENT, null, 1, Enchantment.LOYALTY to 3), item(Material.STONE_AXE), item(Material.CROSSBOW, null, 1, Enchantment.QUICK_CHARGE to 3),
        item(Material.STONE_SWORD), item(Material.GOLDEN_SHOVEL), item(Material.WOODEN_SWORD), item(Material.STICK, "<gray>ただの棒"), item(Material.CARROT, "<gold>伝説のニンジン"),
    )

    override fun kit(p: Player, g: Gamer) {
        val w = weapons[(level[g] ?: 0).coerceAtMost(weapons.lastIndex)]
        p.inventory.clear()
        p.inventory.setItem(0, w)
        if (w.type == Material.BOW || w.type == Material.CROSSBOW) p.inventory.setItem(9, item(Material.ARROW, null, 32))
        p.inventory.setChestplate(item(Material.CHAINMAIL_CHESTPLATE))
        p.level = level[g] ?: 0
    }

    override fun onDeath(g: Gamer, killer: Gamer?) {
        // falling behind when beaten by the carrot
        if (killer != null && level[killer] == weapons.lastIndex) level.merge(g, -1, Int::plus)
        level[g] = maxOf(0, level[g] ?: 0)
        if (killer != null) {
            val n = level.merge(killer, 1, Int::plus)!!
            killer.score = n
            if (n >= weapons.size) return finish(listOf(killer))
            if (!killer.respawning) {
                kit(killer.player, killer)
                killer.player.playSound(killer.player.location, Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.5f)
            }
            if (n == weapons.lastIndex) tell("<gold><bold>${killer.name} がニンジンに到達! 次のキルで優勝")
        }
        respawn(g, 1) { freeSpot(g) }
    }

    override fun sidebar(g: Gamer) = ranking("/${weapons.size}")
}

/** Everybody gets a random kit each life. */
class KitBrawl(c: MatchContext) : ArenaGame(c, 24) {
    private class Kit(val name: String, val give: Match.(Player) -> Unit)

    private fun Player.wear(helmet: Material?, chest: Material?, legs: Material?, boots: Material?) = inventory.run {
        setHelmet(helmet?.let { item(it) })
        setChestplate(chest?.let { item(it) })
        setLeggings(legs?.let { item(it) })
        setBoots(boots?.let { item(it) })
    }

    private val kits = listOf(
        Kit("騎士") { p ->
            p.wear(Material.IRON_HELMET, Material.IRON_CHESTPLATE, Material.IRON_LEGGINGS, Material.IRON_BOOTS)
            p.inventory.addItem(item(Material.IRON_SWORD))
            p.inventory.setItemInOffHand(item(Material.SHIELD))
        },
        Kit("狙撃手") { p ->
            p.wear(null, Material.LEATHER_CHESTPLATE, Material.CHAINMAIL_LEGGINGS, Material.LEATHER_BOOTS)
            p.inventory.addItem(item(Material.BOW, null, 1, Enchantment.POWER to 3, Enchantment.PUNCH to 1), item(Material.STONE_SWORD), item(Material.ARROW, null, 48))
        },
        Kit("狂戦士") { p ->
            p.wear(null, null, Material.CHAINMAIL_LEGGINGS, Material.CHAINMAIL_BOOTS)
            p.inventory.addItem(item(Material.NETHERITE_AXE))
            p.effect(PotionEffectType.STRENGTH, -1, 1)
        },
        Kit("忍者") { p ->
            p.wear(null, null, null, Material.LEATHER_BOOTS)
            p.inventory.addItem(item(Material.GOLDEN_SWORD, null, 1, Enchantment.SHARPNESS to 3), item(Material.ENDER_PEARL, null, 4))
            p.effect(PotionEffectType.SPEED, -1, 3)
            p.effect(PotionEffectType.INVISIBILITY, 15)
        },
        Kit("重戦車") { p ->
            p.wear(Material.NETHERITE_HELMET, Material.NETHERITE_CHESTPLATE, Material.DIAMOND_LEGGINGS, Material.DIAMOND_BOOTS)
            p.inventory.addItem(item(Material.WOODEN_SWORD, null, 1, Enchantment.KNOCKBACK to 1))
            p.effect(PotionEffectType.SLOWNESS, -1, 2)
        },
        Kit("風使い") { p ->
            p.wear(null, Material.CHAINMAIL_CHESTPLATE, null, Material.IRON_BOOTS)
            p.inventory.addItem(item(Material.MACE), item(Material.WIND_CHARGE, null, 32))
        },
        Kit("釣り人") { p ->
            p.wear(Material.TURTLE_HELMET, Material.CHAINMAIL_CHESTPLATE, Material.CHAINMAIL_LEGGINGS, Material.CHAINMAIL_BOOTS)
            p.inventory.addItem(item(Material.FISHING_ROD), item(Material.TRIDENT, null, 1, Enchantment.LOYALTY to 3), item(Material.PUFFERFISH, "<yellow>毒味済みフグ", 1, Enchantment.SHARPNESS to 5))
        },
    )
    private var spawnKits = HashMap<Gamer, Kit>()

    init {
        useBlocks = false
        naturalRegen = true
    }

    override fun kit(p: Player, g: Gamer) {
        val k = kits.filter { it !== spawnKits[g] }.random()
        spawnKits[g] = k
        k.give(this, p)
        p.inventory.addItem(item(Material.GOLDEN_APPLE))
        p.sendMessage(mm("<gray>今回のキット: <yellow>${k.name}"))
    }
}

/** Two teams shoot paint; a hit is a kill. */
class Paintball(c: MatchContext) : ArenaGame(c, 26) {
    init {
        sides = listOf(Side(Dye.RED), Side(Dye.BLUE))
    }

    private fun base(s: Side?): Location {
        val z = if (s === sides[0]) -size + 2 else size - 2
        repeat(40) {
            val x = Random.nextInt(-size + 2, size - 1)
            if (build.get(x, 65, z).isAir && build.get(x, 66, z).isAir) return at(x + 0.5, 65.0, z + 0.5, if (z < 0) 0f else 180f)
        }
        return points.random()
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = base(g.team)

    override fun kit(p: Player, g: Gamer) {
        val color = g.team!!.dye.color
        p.inventory.armorContents = arrayOf(leather(Material.LEATHER_BOOTS, color), leather(Material.LEATHER_LEGGINGS, color), leather(Material.LEATHER_CHESTPLATE, color), leather(Material.LEATHER_HELMET, color))
        p.inventory.addItem(item(Material.IRON_HOE, "<yellow>ペイント銃 <gray>(右クリック)"))
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        val p = g.player
        if (item?.type != Material.IRON_HOE || p.hasCooldown(Material.IRON_HOE)) return
        p.setCooldown(Material.IRON_HOE, 6)
        p.launchProjectile(org.bukkit.entity.Snowball::class.java, p.location.direction.multiply(2.6))
        world.playSound(p.location, Sound.ENTITY_CHICKEN_EGG, 0.6f, 1.6f)
    }

    override fun onProjectile(shooter: Gamer, projectile: Projectile, e: ProjectileHitEvent) {
        val hit = (e.hitEntity as? Player)?.let { gamer(it) }
        if (hit != null) {
            if (hit.team !== shooter.team && hit.player.noDamageTicks < 30) kill(hit, shooter)
            return
        }
        val b = e.hitBlock ?: return
        if (b.type != Material.BARRIER) b.setType(shooter.team!!.dye.block("TERRACOTTA"), false)
    }

    override fun onDeath(g: Gamer, killer: Gamer?) {
        killer?.let {
            it.point(1, "ヒット")
            it.team!!.score++
        }
        respawn(g, 2) { base(g.team) }
        sides.firstOrNull { it.score >= 40 }?.let { finish(it) }
    }

    override fun sidebar(g: Gamer) = sideScores() + ranking("ヒット", 5)
}

/** Stand alone on the hill to score. */
class KingOfTheHill(c: MatchContext) : ArenaGame(c, 22) {
    private val goal = 60

    override fun build() {
        super.build()
        build.fill(-9, 65, -9, 9, 72, 9, Material.AIR)
        for (i in 0..3) build.disc(0, 65 + i, 0, 9 - i * 2, Material.CUT_SANDSTONE)
        build.disc(0, 68, 0, 3, Material.GOLD_BLOCK)
        points.removeIf { hypot(it.x, it.z) < 14 }
    }

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.STONE_SWORD, null, 1, Enchantment.KNOCKBACK to 1), item(Material.BOW, null, 1, Enchantment.PUNCH to 1), item(Material.ARROW, null, 12))
        p.inventory.setChestplate(item(Material.CHAINMAIL_CHESTPLATE))
    }

    override fun onDeath(g: Gamer, killer: Gamer?) = respawn(g, 3) { freeSpot(g) }

    override fun onSecond() {
        val on = active.filter { it.player.location.run { y >= 68.9 && hypot(x - 0.5, z - 0.5) < 4 } }
        if (on.size > 1) return bar("<red>奪い合い中!")
        val king = on.singleOrNull() ?: return
        king.score++
        bar("<gold>${king.name} <white>が占拠中 (${king.score}/$goal)")
        world.spawnParticle(Particle.HAPPY_VILLAGER, 0.5, 70.0, 0.5, 10, 2.0, 1.0, 2.0)
        if (king.score >= goal) finish(listOf(king))
    }

    override fun sidebar(g: Gamer) = ranking("秒")
}

/** Push the others off a shrinking ring. */
class Sumo(c: MatchContext) : Match(c) {
    private var radius = 11

    init {
        pvp = true
        freeze = 3
        voidY = 55.0
    }

    override fun build() {
        build.disc(0, 64, 0, radius, Material.SANDSTONE)
        build.ring(0, 64, 0, radius, 1, Material.HAY_BLOCK)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, 0.5, 65.0, 0.5, 8.0, total)[index]

    override fun kit(p: Player, g: Gamer) {
        p.inventory.setItem(0, item(Material.SALMON, "<red>はりて", 1, Enchantment.KNOCKBACK to 1))
    }

    override fun onHit(attacker: Gamer, victim: Gamer, e: EntityDamageByEntityEvent) {
        e.damage = 0.01
    }

    override fun onSecond() {
        if (left % 15 != 0 || radius <= 3) return
        build.disc(0, 64, 0, radius) { x, z -> Material.AIR.takeIf { !net.azisaba.jg.plugin.arcade.Builder.inDisc(x, z, radius - 1) } }
        radius--
        sound(Sound.BLOCK_STONE_BREAK, 0.6f)
        tell("<red>土俵が狭くなった!")
    }
}

/** Two teams on their halves of a floor; every kill moves the front. */
class TurfWars(c: MatchContext) : Match(c) {
    private val length = 30
    private var front = 0

    init {
        mode = GameMode.SURVIVAL
        sides = listOf(Side(Dye.RED), Side(Dye.BLUE))
        pvp = true
        respawns = true
        freeze = 5
    }

    override fun build() {
        paint()
        build.walls(-13, 64, -length - 1, 13, 68, length + 1, Material.GLASS)
    }

    private fun paint() = build.fill(-12, 64, -length, 12, 64, length) { _, _, z -> if (z < front) Material.RED_TERRACOTTA else Material.BLUE_TERRACOTTA }

    private fun home(g: Gamer) = if (g.team === sides[0]) at(Random.nextInt(-9, 10) + 0.5, 65.0, -length + 1.5) else at(Random.nextInt(-9, 10) + 0.5, 65.0, length - 0.5, 180f)

    override fun spawn(g: Gamer, index: Int, total: Int) = home(g)

    override fun kit(p: Player, g: Gamer) {
        val dye = g.team!!.dye
        p.inventory.setChestplate(leather(Material.LEATHER_CHESTPLATE, dye.color))
        p.inventory.setHelmet(leather(Material.LEATHER_HELMET, dye.color))
        p.inventory.addItem(item(Material.BOW), item(Material.ARROW, null, 3), item(dye.wool, null, 24), item(Material.SHEARS))
    }

    override fun onHit(attacker: Gamer, victim: Gamer, e: EntityDamageByEntityEvent) {
        if (e.damager is AbstractArrow) e.damage = 100.0
    }

    override fun onProjectile(shooter: Gamer, projectile: Projectile, e: ProjectileHitEvent) {
        val b = e.hitBlock ?: return
        if (b.type.name.endsWith("_WOOL")) b.type = Material.AIR
        projectile.remove()
    }

    private fun own(g: Gamer, z: Int) = if (g.team === sides[0]) z < front else z >= front

    override fun onMove(g: Gamer, from: Location, to: Location) {
        if (own(g, to.blockZ)) return
        // off to one's own side
        g.player.velocity = Vector(0.0, 0.25, if (g.team === sides[0]) -0.9 else 0.9)
    }

    override fun onPlace(g: Gamer, b: Block, e: BlockPlaceEvent) = own(g, b.z) && b.y < 70
    override fun onBreak(g: Gamer, b: Block, e: BlockBreakEvent): Boolean = b.type.name.endsWith("_WOOL")

    override fun onDeath(g: Gamer, killer: Gamer?) {
        if (killer != null) {
            killer.point(1, "キル")
            front += if (killer.team === sides[0]) 2 else -2
            paint()
            sides[0].score = front + length
            sides[1].score = length - front
            if (front >= length) return finish(sides[0])
            if (front <= -length) return finish(sides[1])
        }
        respawn(g, 2) { home(g) }
    }

    override fun onStart() = sides.forEach { it.score = length }

    override fun onSecond() {
        if (left % 4 == 0) active.forEach { g -> if (!g.player.inventory.contains(Material.ARROW, 4)) g.player.inventory.addItem(item(Material.ARROW)) }
        if (left % 10 == 0) active.forEach { g -> if (!g.player.inventory.contains(g.team!!.dye.wool, 32)) g.player.inventory.addItem(item(g.team!!.dye.wool, null, 4)) }
    }

    override fun sidebar(g: Gamer) = sideScores()
}

/** Steal the other team's banner and bring it to your own. */
class CaptureTheFlag(c: MatchContext) : Match(c) {
    private val carrier = HashMap<Side, Gamer>()
    private val length = 34

    init {
        sides = listOf(Side(Dye.RED), Side(Dye.BLUE))
        pvp = true
        respawns = true
        freeze = 5
    }

    private fun flagZ(s: Side) = if (s === sides[0]) -length + 4 else length - 4

    override fun build() {
        build.fill(-16, 64, -length, 16, 64, length) { _, _, z -> if (z == 0) Material.WHITE_CONCRETE else Material.GRASS_BLOCK }
        build.walls(-17, 64, -length - 1, 17, 69, length + 1, Material.STONE_BRICKS)
        repeat(34) {
            val x = Random.nextInt(-14, 13)
            val z = Random.nextInt(-length + 9, length - 8)
            build.fill(x, 65, z, x + Random.nextInt(1, 4), 65 + Random.nextInt(1, 3), z, listOf(Material.OAK_LOG, Material.MOSSY_COBBLESTONE, Material.HAY_BLOCK).random())
        }
        for (s in sides) {
            val z = flagZ(s)
            build.fill(-3, 64, z - 3, 3, 64, z + 3, s.dye.block("CONCRETE"))
            flag(s, true)
        }
    }

    private fun flag(s: Side, there: Boolean) {
        build.set(0, 65, flagZ(s), if (there) Material.OAK_FENCE else Material.AIR)
        build.set(0, 66, flagZ(s), if (there) Material.OAK_FENCE else Material.AIR)
        build.set(0, 67, flagZ(s), if (there) s.dye.wool else Material.AIR)
    }

    private fun home(g: Gamer): Location {
        val red = g.team === sides[0]
        return at(Random.nextInt(-10, 11) + 0.5, 65.0, if (red) -length + 1.5 else length - 0.5, if (red) 0f else 180f)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = home(g)

    override fun kit(p: Player, g: Gamer) {
        val color = g.team!!.dye.color
        p.inventory.armorContents = arrayOf(leather(Material.LEATHER_BOOTS, color), item(Material.CHAINMAIL_LEGGINGS), leather(Material.LEATHER_CHESTPLATE, color), leather(Material.LEATHER_HELMET, color))
        p.inventory.addItem(item(Material.STONE_SWORD), item(Material.BOW), item(Material.ARROW, null, 10), item(Material.GOLDEN_APPLE))
    }

    override fun onTick() {
        if (ticks % 4 != 0) return
        for (g in active) {
            val l = g.player.location
            val mine = g.team!!
            val other = sides.first { it !== mine }
            if (carrier[other] === g) {
                world.spawnParticle(Particle.DUST, l.clone().add(0.0, 2.4, 0.0), 4, 0.2, 0.2, 0.2, Particle.DustOptions(other.dye.color, 2f))
                if (carrier[mine] == null && hypot(l.x - 0.5, l.z - flagZ(mine) - 0.5) < 2.5) {
                    drop(g)
                    mine.score++
                    g.point(3, "旗を獲得!")
                    tell("${mine.label} <yellow>の ${g.name} が旗を持ち帰りました!")
                    sound(Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1f)
                    if (mine.score >= 3) return finish(mine)
                }
            } else if (carrier[other] == null && hypot(l.x - 0.5, l.z - flagZ(other) - 0.5) < 1.8) {
                carrier[other] = g
                flag(other, false)
                g.player.inventory.setHelmet(item(other.dye.block("BANNER")))
                g.player.isGlowing = true
                tell("${other.label} <red>の旗が ${g.name} に奪われました!")
                sound(Sound.ENTITY_WITHER_SPAWN, 1.6f, 0.4f)
            }
        }
    }

    private fun drop(g: Gamer) {
        val s = carrier.entries.firstOrNull { it.value === g }?.key ?: return
        carrier -= s
        flag(s, true)
        g.team?.let { if (g.alive) g.player.inventory.setHelmet(leather(Material.LEATHER_HELMET, it.dye.color)) }
        g.player.isGlowing = false
    }

    override fun onLeave(g: Gamer) {
        val s = carrier.entries.firstOrNull { it.value === g }?.key ?: return
        carrier -= s
        flag(s, true)
    }

    override fun onDeath(g: Gamer, killer: Gamer?) {
        if (carrier.containsValue(g)) tell("<yellow>旗が元の場所に戻りました")
        drop(g)
        killer?.point(1, "キル")
        respawn(g, 4) { home(g) }
    }

    override fun sidebar(g: Gamer) = sideScores() + sides.map { s -> "${s.label}<gray>の旗: " + (carrier[s]?.let { "<red>${it.name}" } ?: "<green>無事") }
}

/** Two teams, one narrow bridge: jump into the other side's goal. */
class TheBridge(c: MatchContext) : Match(c) {
    private val placed = HashSet<Block>()
    private val end = 26

    init {
        mode = GameMode.SURVIVAL
        sides = listOf(Side(Dye.RED), Side(Dye.BLUE))
        pvp = true
        respawns = true
        freeze = 5
        voidY = 52.0
    }

    override fun build() {
        for (s in sides) {
            val d = if (s === sides[0]) -1 else 1
            build.fill(-6, 64, d * end, 6, 64, d * (end + 12), s.dye.block("TERRACOTTA"))
            build.fill(-6, 60, d * (end + 4), 6, 63, d * (end + 12), s.dye.block("CONCRETE"))
            // the goal: a pit with a floor of end portal frames
            build.fill(-1, 61, d * (end + 6), 1, 64, d * (end + 8), Material.AIR)
            build.fill(-1, 60, d * (end + 6), 1, 60, d * (end + 8), Material.CRYING_OBSIDIAN)
            build.fill(-6, 65, d * (end + 12), 6, 67, d * (end + 12), s.dye.block("STAINED_GLASS"))
        }
        build.fill(0, 64, -end, 0, 64, end) { _, _, z -> if (z < 0) Material.RED_TERRACOTTA else if (z > 0) Material.BLUE_TERRACOTTA else Material.WHITE_TERRACOTTA }
        build.fill(0, 60, -end, 0, 63, end) { _, y, z -> Material.STONE.takeIf { kotlin.math.abs(z) > 14 && 64 - y < (kotlin.math.abs(z) - 12) / 3 } }
    }

    private fun home(g: Gamer): Location {
        val d = if (g.team === sides[0]) -1 else 1
        return at(Random.nextInt(-3, 4) + 0.5, 65.0, d * (end + 3) + 0.5, if (d < 0) 0f else 180f)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = home(g)

    override fun kit(p: Player, g: Gamer) {
        val dye = g.team!!.dye
        p.inventory.setChestplate(leather(Material.LEATHER_CHESTPLATE, dye.color))
        p.inventory.setLeggings(leather(Material.LEATHER_LEGGINGS, dye.color))
        p.inventory.addItem(item(Material.IRON_SWORD), item(Material.BOW), item(Material.DIAMOND_PICKAXE, null, 1, Enchantment.EFFICIENCY to 2), item(dye.block("TERRACOTTA"), null, 64), item(Material.GOLDEN_APPLE, null, 4), item(Material.ARROW))
    }

    override fun onPlace(g: Gamer, b: Block, e: BlockPlaceEvent): Boolean {
        if (b.y > 72 || kotlin.math.abs(b.z) >= end) return false
        return placed.add(b)
    }

    override fun onBreak(g: Gamer, b: Block, e: BlockBreakEvent): Boolean {
        e.isDropItems = false
        return kotlin.math.abs(b.z) < end && b.type != Material.AIR
    }

    override fun onTick() {
        for (g in active) {
            val l = g.player.location
            if (l.y > 62.5 || l.y < 60 || kotlin.math.abs(l.z) < end + 5) continue
            val goalOf = if (l.z < 0) sides[0] else sides[1]
            if (goalOf === g.team) {
                g.player.teleport(home(g))
                continue
            }
            val team = g.team!!
            team.score++
            g.point(1, "ゴール!")
            tell("${team.label} <yellow>の ${g.name} がゴール! <white>${sides[0].score} - ${sides[1].score}")
            sound(Sound.ENTITY_PLAYER_LEVELUP, 1f)
            if (team.score >= 5) return finish(team)
            active.forEach { respawn(it, 0) { home(it) } }
            return
        }
        if (ticks % 70 == 0) active.forEach { if (!it.player.inventory.contains(Material.ARROW)) it.player.inventory.addItem(item(Material.ARROW)) }
    }

    override fun onDeath(g: Gamer, killer: Gamer?) = respawn(g, 0) { home(g) }
    override fun sidebar(g: Gamer) = sideScores()
}
