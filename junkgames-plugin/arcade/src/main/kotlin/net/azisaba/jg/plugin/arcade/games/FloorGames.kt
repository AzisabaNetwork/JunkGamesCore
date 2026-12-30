package net.azisaba.jg.plugin.arcade.games

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import net.azisaba.jg.plugin.arcade.Dye
import net.azisaba.jg.plugin.arcade.Gamer
import net.azisaba.jg.plugin.arcade.Match
import net.azisaba.jg.plugin.arcade.MatchContext
import net.azisaba.jg.plugin.arcade.Prop
import net.azisaba.jg.plugin.arcade.circle
import net.azisaba.jg.plugin.arcade.item
import net.azisaba.jg.plugin.arcade.leather
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.block.Block
import org.bukkit.enchantments.Enchantment
import org.bukkit.entity.Creeper
import org.bukkit.entity.FallingBlock
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.entity.Snowball
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.entity.ProjectileHitEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Vector
import org.joml.Matrix4f

/** Games on a floor that is out to get you. */
abstract class FloorGame(c: MatchContext, private val spawnRadius: Double) : Match(c) {
    override fun spawn(g: Gamer, index: Int, total: Int): Location = circle(world, 0.5, FLOOR + 1.0, 0.5, spawnRadius, total)[index]

    protected companion object {
        const val FLOOR = 64
    }
}

class Spleef(c: MatchContext) : FloorGame(c, 14.0) {
    init {
        mode = GameMode.SURVIVAL
        freeze = 3
    }

    override fun build() {
        for (layer in 0..2) build.disc(0, FLOOR - layer * 8, 0, 18 - layer * 2, Material.SNOW_BLOCK)
    }

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.DIAMOND_SHOVEL, "<aqua>雪かきシャベル", 1, Enchantment.EFFICIENCY to 5))
    }

    /** Broken snow becomes ammunition. */
    override fun onBreak(g: Gamer, b: Block, e: BlockBreakEvent): Boolean {
        e.isDropItems = false
        if (b.type == Material.SNOW_BLOCK && Random.nextInt(3) == 0) g.player.inventory.addItem(item(Material.SNOWBALL))
        return b.type == Material.SNOW_BLOCK
    }

    override fun onProjectile(shooter: Gamer, projectile: Projectile, e: ProjectileHitEvent) {
        val b = e.hitBlock ?: return
        if (b.type == Material.SNOW_BLOCK) b.type = Material.AIR
    }

    /** No camping: the top layer melts at half time. */
    override fun onSecond() {
        if (left < spec.seconds / 2) repeat(12) { build.set(Random.nextInt(-18, 19), FLOOR - Random.nextInt(3) * 8, Random.nextInt(-18, 19), Material.AIR) }
    }
}

class BowSpleef(c: MatchContext) : FloorGame(c, 14.0) {
    init {
        freeze = 3
    }

    override fun build() {
        for (layer in 0..1) build.disc(0, FLOOR - layer * 10, 0, 18, Material.TNT)
    }

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.BOW, "<red>着火の弓", 1, Enchantment.INFINITY to 1, Enchantment.FLAME to 1), item(Material.FEATHER, "<aqua>二段ジャンプ <gray>(右クリック)", 5))
        p.inventory.setItem(17, item(Material.ARROW))
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        if (item?.type != Material.FEATHER || g.player.hasCooldown(Material.FEATHER)) return
        g.player.setCooldown(Material.FEATHER, 40)
        item.amount--
        g.player.velocity = g.player.location.direction.multiply(0.8).setY(0.9)
    }

    override fun onProjectile(shooter: Gamer, projectile: Projectile, e: ProjectileHitEvent) {
        projectile.remove()
        val b = e.hitBlock ?: return
        for (dx in -1..1) for (dz in -1..1) {
            val t = b.getRelative(dx, 0, dz)
            if (t.type != Material.TNT) continue
            t.type = Material.AIR
            world.spawnParticle(Particle.EXPLOSION, t.location, 1)
        }
        world.playSound(b.location, Sound.ENTITY_GENERIC_EXPLODE, 0.5f, 1.5f)
    }
}

/** Stand on the called colour before the rest of the floor disappears. */
class BlockParty(c: MatchContext) : FloorGame(c, 8.0) {
    private val colors = Dye.entries.filter { it != Dye.GRAY && it != Dye.GREEN }
    private val size = 20
    private var target = colors.first()
    private var round = 0
    private var phaseEnd = 0
    private var falling = false

    override fun build() = paint()

    private fun paint() {
        val seeds = List(26) { Triple(Random.nextInt(-size, size), Random.nextInt(-size, size), colors.random()) }
        build.fill(-size, FLOOR, -size, size, FLOOR, size) { x, _, z ->
            seeds.minBy { (sx, sz, _) -> (sx - x) * (sx - x) + (sz - z) * (sz - z) }.third.block("CONCRETE")
        }
    }

    override fun onStart() = next()

    private fun next() {
        round++
        falling = false
        paint()
        // only a colour that is really on the floor
        val there = HashSet<Material>()
        for (x in -size..size) for (z in -size..size) there += build.get(x, FLOOR, z)
        target = colors.filter { it.block("CONCRETE") in there }.random()
        phaseEnd = ticks + maxOf(30, 110 - round * 8)
        active.forEach { g ->
            for (slot in 0..8) g.player.inventory.setItem(slot, item(target.block("CONCRETE"), "<${target.tag}>${target.label}に乗れ!"))
        }
        sound(Sound.BLOCK_NOTE_BLOCK_BIT, 0.8f + round * 0.05f)
    }

    override fun onTick() {
        if (!falling) {
            val rest = phaseEnd - ticks
            if (rest <= 0) {
                falling = true
                build.fill(-size, FLOOR, -size, size, FLOOR, size) { x, y, z -> Material.AIR.takeIf { build.get(x, y, z) != target.block("CONCRETE") } }
                sound(Sound.ENTITY_ITEM_BREAK, 0.6f)
                phaseEnd = ticks + 50
            }
        } else if (ticks >= phaseEnd) next()
    }

    override fun sidebar(g: Gamer) = listOf("<gray>ラウンド <white>$round", "<gray>色 <${target.tag}>${target.label}")

    override fun phase() = if (falling) null else Phase("<${target.tag}>■ ${target.label}</${target.tag}> に乗れ!", phaseEnd - ticks)
}

class AnvilRain(c: MatchContext) : FloorGame(c, 5.0) {
    init {
        voidY = 55.0
    }

    override fun build() {
        build.fill(-8, FLOOR, -8, 8, FLOOR, 8, Material.SMOOTH_STONE)
        build.walls(-9, FLOOR, -9, 9, FLOOR + 6, 9, Material.GLASS)
    }

    override fun onTick() {
        val seconds = ticks / 20
        if (ticks % maxOf(1, 6 - seconds / 12) != 0) return
        repeat(1 + seconds / 25) {
            // every fourth one aims at somebody
            val aim = active.randomOrNull()?.player?.location?.takeIf { Random.nextInt(4) == 0 }
            val x = aim?.blockX ?: Random.nextInt(-8, 9)
            val z = aim?.blockZ ?: Random.nextInt(-8, 9)
            world.spawn(at(x + 0.5, FLOOR + 22.0, z + 0.5), FallingBlock::class.java) { f ->
                f.blockData = Material.ANVIL.createBlockData()
                f.dropItem = false
                f.setHurtEntities(true)
                f.damagePerBlock = 4f
                f.maxDamage = 40
            }
        }
    }

    override fun onBlockChange(e: EntityChangeBlockEvent) {
        if (e.entity !is FallingBlock) return
        e.isCancelled = true
        e.entity.remove()
        world.playSound(e.block.location, Sound.BLOCK_ANVIL_LAND, 0.3f, 1f)
        world.spawnParticle(Particle.BLOCK, e.block.location.add(0.5, 0.2, 0.5), 8, 0.3, 0.1, 0.3, Material.ANVIL.createBlockData())
    }

    override fun onDamage(g: Gamer, e: EntityDamageEvent) {
        if (e.cause == EntityDamageEvent.DamageCause.FALLING_BLOCK) e.damage = 40.0
    }
}

/** Climb a random tower while lava rises below; pushing is allowed. */
class LavaRising(c: MatchContext) : FloorGame(c, 7.0) {
    private var lava = FLOOR - 1
    private val top = FLOOR + 90

    init {
        pvp = true
        naturalRegen = false
        freeze = 3
    }

    override val spectate get() = at(0.5, lava + 20.0, 0.5)

    override fun build() {
        build.walls(-11, FLOOR - 1, -11, 11, top + 6, 11, Material.GLASS)
        build.fill(-10, FLOOR, -10, 10, FLOOR, 10, Material.STONE)
        val blocks = listOf(Material.STONE, Material.COBBLESTONE, Material.OAK_PLANKS, Material.TERRACOTTA, Material.PRISMARINE)
        // several random walks upwards, each step reachable with one jump
        repeat(4) {
            var x = Random.nextInt(-8, 9)
            var z = Random.nextInt(-8, 9)
            for (y in FLOOR + 1..top) {
                val m = blocks[(y - FLOOR) / 19 % blocks.size]
                build.set(x, y, z, m)
                if (Random.nextInt(3) == 0) build.set((x + 1).coerceAtMost(10), y, z, m)
                val dir = listOf(2 to 0, -2 to 0, 0 to 2, 0 to -2, 2 to 1, -1 to 2, 1 to -2, -2 to -1)
                    .filter { (dx, dz) -> x + dx in -9..9 && z + dz in -9..9 }.random()
                x += dir.first
                z += dir.second
            }
        }
        build.fill(-4, top + 1, -4, 4, top + 1, 4, Material.GOLD_BLOCK)
    }

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.SNOWBALL, "<white>雪玉", 8), item(Material.STICK, "<yellow>押し出し棒", 1, Enchantment.KNOCKBACK to 1))
    }

    override fun onHit(attacker: Gamer, victim: Gamer, e: org.bukkit.event.entity.EntityDamageByEntityEvent) {
        e.damage = 0.01
    }

    override fun onProjectile(shooter: Gamer, projectile: Projectile, e: ProjectileHitEvent) {
        val hit = (e.hitEntity as? Player)?.let { gamer(it) } ?: return
        hit.player.velocity = projectile.velocity.normalize().multiply(0.5).setY(0.3)
    }

    override fun onDamage(g: Gamer, e: EntityDamageEvent) {
        if (e.cause == EntityDamageEvent.DamageCause.LAVA) {
            e.isCancelled = true
            kill(g)
        }
    }

    override fun onSecond() {
        val every = maxOf(1, 3 - (spec.seconds - left) / 60)
        if (spec.seconds - left < 10 || left % every != 0 || lava >= top) return
        lava++
        build.fill(-10, lava, -10, 10, lava, 10, Material.LAVA)
        active.filter { it.player.y > top + 1 }.let { if (it.isNotEmpty()) finish(it) }
    }

    override fun sidebar(g: Gamer) = listOf("<gray>溶岩まで <white>${maxOf(0, g.player.location.blockY - lava)}m", "<gray>頂上まで <white>${maxOf(0, top + 1 - g.player.location.blockY)}m")
}

/** Walls with a hole come flying; whoever is swept off the platform is out. */
class HoleInTheWall(c: MatchContext) : FloorGame(c, 3.0) {
    private var wallZ = 99
    private var holes: Set<Pair<Int, Int>> = emptySet()
    private var speed = 4
    private var count = 0

    override fun spawn(g: Gamer, index: Int, total: Int) = at(index % 9 - 3.5, FLOOR + 1.0, 0.5 + index / 9)

    override fun build() {
        build.fill(-5, FLOOR, -2, 5, FLOOR, 2, Material.QUARTZ_BLOCK)
        build.fill(-6, FLOOR, -30, -6, FLOOR, 12, Material.SEA_LANTERN)
        build.fill(6, FLOOR, -30, 6, FLOOR, 12, Material.SEA_LANTERN)
    }

    private fun newWall() {
        count++
        speed = maxOf(1, 4 - count / 5)
        val width = maxOf(1, 3 - count / 6)
        holes = buildSet {
            repeat(maxOf(1, 3 - count / 8)) {
                val x = Random.nextInt(-5, 6 - width)
                // some holes need a jump
                val y = if (count > 3 && Random.nextInt(3) == 0) 2 else 1
                for (dx in 0 until width) for (dy in 0..1) add(x + dx to FLOOR + y + dy)
            }
        }
        wallZ = -30
    }

    private fun draw(z: Int, m: Material) = build.fill(-5, FLOOR + 1, z, 5, FLOOR + 5, z) { x, y, _ -> m.takeIf { x to y !in holes } }

    override fun onTick() {
        if (wallZ > 12) {
            if (ticks % 30 == 0) newWall()
            return
        }
        if (ticks % speed != 0) return
        if (wallZ > -30) draw(wallZ, Material.AIR)
        wallZ++
        if (wallZ > 12) return
        // shove everyone the wall runs into
        for (g in active) {
            val l = g.player.location
            if (l.z > wallZ + 1.6 || l.z < wallZ - 0.6) continue
            val y = l.blockY
            if (listOf(l.blockX to y, l.blockX to y + 1).all { it in holes }) continue
            g.player.teleport(l.clone().apply { z = wallZ + 1.4 })
            g.player.velocity = Vector(0.0, 0.1, 0.6)
        }
        draw(wallZ, listOf(Material.RED_CONCRETE, Material.ORANGE_CONCRETE, Material.LIME_CONCRETE)[count % 3])
    }

    override fun sidebar(g: Gamer) = listOf("<gray>壁 <white>${count}枚目")
}

/** Run over the floor to paint it; the biggest area wins. */
class PaintFloor(c: MatchContext) : FloorGame(c, 13.0) {
    private val color = HashMap<Gamer, Dye>()
    private val owner = HashMap<Pair<Int, Int>, Gamer>()

    init {
        freeze = 3
        pvp = true
        respawns = true
    }

    override fun build() {
        build.disc(0, FLOOR, 0, 17, Material.WHITE_CONCRETE)
        build.ring(0, FLOOR + 1, 0, 18, 3, Material.GLASS)
    }

    override fun kit(p: Player, g: Gamer) {
        val dye = color.getOrPut(g) { Dye.entries.filter { it != Dye.WHITE }.let { it[color.size % it.size] } }
        p.inventory.setHelmet(leather(Material.LEATHER_HELMET, dye.color))
        p.inventory.setChestplate(leather(Material.LEATHER_CHESTPLATE, dye.color))
        p.inventory.addItem(item(Material.SNOWBALL, "<white>ペイント弾", 3))
    }

    private fun paint(g: Gamer, x: Int, z: Int) {
        if (build.get(x, FLOOR, z) == Material.AIR) return
        val before = owner.put(x to z, g)
        if (before === g) return
        before?.let { it.score-- }
        g.score++
        build.set(x, FLOOR, z, color.getValue(g).block("CONCRETE"))
    }

    override fun onMove(g: Gamer, from: Location, to: Location) = paint(g, to.blockX, to.blockZ)

    override fun onHit(attacker: Gamer, victim: Gamer, e: org.bukkit.event.entity.EntityDamageByEntityEvent) {
        e.damage = 0.01
    }

    override fun onProjectile(shooter: Gamer, projectile: Projectile, e: ProjectileHitEvent) {
        val l = projectile.location
        for (dx in -2..2) for (dz in -2..2) if (dx * dx + dz * dz <= 5) paint(shooter, l.blockX + dx, l.blockZ + dz)
        world.playSound(l, Sound.BLOCK_SLIME_BLOCK_PLACE, 1f, 1f)
    }

    override fun onSecond() {
        if (left % 10 == 0) active.forEach { it.player.inventory.addItem(item(Material.SNOWBALL, "<white>ペイント弾", 2)) }
    }

    override fun onDeath(g: Gamer, killer: Gamer?) = respawn(g, 0) { at(0.5, FLOOR + 1.0, 0.5) }
    override fun sidebar(g: Gamer) = ranking("マス")
}

/** Everyone leaves a trail; stepping on any trail but your latest steps is out. */
class LineTag(c: MatchContext) : FloorGame(c, 16.0) {
    private val trail = HashMap<Pair<Int, Int>, Pair<Gamer, Int>>()
    private val color = HashMap<Gamer, Dye>()

    init {
        freeze = 3
    }

    override fun build() {
        build.disc(0, FLOOR, 0, 22, Material.BLACK_CONCRETE)
        build.ring(0, FLOOR + 1, 0, 23, 3, Material.LIGHT_BLUE_STAINED_GLASS)
    }

    override fun kit(p: Player, g: Gamer) {
        val dye = color.getOrPut(g) { Dye.entries.filter { it != Dye.BLACK }.let { it[color.size % it.size] } }
        p.inventory.setHelmet(item(dye.block("STAINED_GLASS")))
        p.getAttribute(org.bukkit.attribute.Attribute.JUMP_STRENGTH)?.baseValue = 0.0
        p.sendRichMessage("<gray>あなたの色は <${dye.tag}>${dye.label}</${dye.tag}> です。止まり続けるのもアウト!")
    }

    private val lastMove = HashMap<Gamer, Int>()

    override fun onMove(g: Gamer, from: Location, to: Location) {
        val key = to.blockX to to.blockZ
        if (from.blockX == to.blockX && from.blockZ == to.blockZ) return
        lastMove[g] = ticks
        trail[key]?.let { (who, at) -> if (who !== g || ticks - at > 15) return kill(g, who) }
        trail[key] = g to ticks
        if (build.get(to.blockX, FLOOR, to.blockZ) != Material.AIR) build.set(to.blockX, FLOOR, to.blockZ, color.getValue(g).block("CONCRETE"))
    }

    override fun onSecond() {
        for (g in active) {
            val idle = ticks - (lastMove[g] ?: (freeze * 20))
            if (idle > 100) kill(g) else if (idle > 40) g.player.sendMessage(net.azisaba.jg.plugin.arcade.mm("<red>動かないと脱落します!"))
        }
    }
}

/** A beam sweeps around the arena at ankle height, faster and faster. */
class JumpRope(c: MatchContext) : FloorGame(c, 6.0) {
    private var angle = 0.0
    private val hitAt = HashMap<Gamer, Int>()

    init {
        freeze = 3
    }

    override fun build() {
        build.disc(0, FLOOR, 0, 10, Material.STRIPPED_OAK_WOOD)
        build.fill(0, FLOOR + 1, 0, 0, FLOOR + 3, 0, Material.IRON_BLOCK)
    }

    /** Right behind one of the two arms, so that the rope has a long way to go before the first jump. */
    override fun spawn(g: Gamer, index: Int, total: Int): Location {
        val behind = Math.toRadians(15.0 + 45.0 * (index / 2) / maxOf(1, (total - 1) / 2))
        val a = index % 2 * PI - behind
        val r = if (index / 2 % 2 == 0) 6.0 else 4.5
        return at(0.5 + cos(a) * r, FLOOR + 1.0, 0.5 + sin(a) * r, Math.toDegrees(a).toFloat() + 90f)
    }

    override fun onStart() {
        val s = stage(at(0.5, FLOOR + 1.0, 0.5))
        s.prop("hub").pose(Matrix4f().translate(0f, 1.6f, 0f).scale(1.7f))
        beams = listOf(0, 1).map { s.prop("beam") }
        // to be seen while everyone is still held
        for (t in 1 until freeze * 20 step 2) later(t) { draw() }
    }

    private var beams: List<Prop> = emptyList()

    private fun draw() {
        beams.forEachIndexed { arm, p -> p.pose(Matrix4f().rotateY(-(angle + arm * PI).toFloat()).translate(5.6f, 0.3f, 0f).rotateX(angle.toFloat() * 6).scale(9f / 3, 0.9f, 0.9f), 1) }
        // fire for those who see no beam
        val plain = world.players.filter { !dressed(it) }
        if (plain.isNotEmpty()) for (arm in 0..1) {
            val a = angle + arm * PI
            for (r in 2..20) for (p in plain) p.spawnParticle(Particle.FLAME, 0.5 + cos(a) * r / 2, FLOOR + 1.3, 0.5 + sin(a) * r / 2, 1, 0.0, 0.0, 0.0, 0.0)
        }
    }

    override fun onTick() {
        val passed = ticks - freeze * 20
        // slow at first, then faster and faster
        val speed = if (passed < 100) 0.035 + passed * 0.00035 else minOf(0.32, 0.07 + (passed - 100) / 20 * 0.003)
        val before = angle
        angle += speed
        draw()
        for (g in active) {
            val l = g.player.location
            if (l.y > FLOOR + 1.45 || ticks - (hitAt[g] ?: -99) < 15) continue
            val at = Math.floorMod(Math.toDegrees(kotlin.math.atan2(l.z - 0.5, l.x - 0.5)).toInt(), 180)
            val sweep = (0..4).map { Math.floorMod(Math.toDegrees(before + (angle - before) * it / 4).toInt(), 180) }
            if (sweep.none { kotlin.math.abs(it - at) <= 3 }) continue
            hitAt[g] = ticks
            // knocked outwards and along with the beam: near the edge that is the end
            val out = Vector(l.x - 0.5, 0.0, l.z - 0.5).normalize()
            g.player.velocity = out.multiply(0.9).add(Vector(-out.z, 0.0, out.x).multiply(0.5)).setY(0.45)
            world.playSound(l, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1f, 1f)
        }
    }
}

/** Creepers drop in and blow the floor apart. */
class CreeperHouse(c: MatchContext) : FloorGame(c, 9.0) {
    init {
        naturalRegen = false
    }

    override fun build() {
        build.fill(-13, FLOOR - 2, -13, 13, FLOOR, 13) { _, y, _ -> if (y == FLOOR) Material.GRASS_BLOCK else Material.DIRT }
    }

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.STICK, "<green>匠おい払い棒", 1, Enchantment.KNOCKBACK to 2))
        p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH)?.baseValue = 40.0
        p.health = 40.0
    }

    override fun onSecond() {
        val seconds = spec.seconds - left
        if (seconds % 3 == 0) repeat(minOf(8, 1 + seconds / 15)) {
            world.spawn(at(Random.nextInt(-11, 12) + 0.5, FLOOR + 8.0, Random.nextInt(-11, 12) + 0.5), Creeper::class.java) { m ->
                m.maxFuseTicks = 25
                m.explosionRadius = 3
                m.isPowered = seconds > 60 && Random.nextInt(4) == 0
                m.target = active.randomOrNull()?.player
            }
        }
    }

    override fun onExplode(e: EntityExplodeEvent) {
        e.yield = 0f
    }

    override fun onEntityDamage(target: org.bukkit.entity.Entity, attacker: Gamer?, e: EntityDamageEvent) {
        if (attacker != null) e.damage = 0.5
        if (e.cause == EntityDamageEvent.DamageCause.FALL) e.isCancelled = true
    }
}

/** Snowball fight that pushes: the more you were hit, the farther you fly. */
class SnowSmash(c: MatchContext) : FloorGame(c, 9.0) {
    private val percent = HashMap<Gamer, Int>()
    private val lives = HashMap<Gamer, Int>()

    init {
        pvp = true
        freeze = 3
    }

    override fun build() {
        build.island(0, FLOOR, 0, 11, Material.SNOW_BLOCK, Material.PACKED_ICE)
        for ((x, z) in listOf(7 to 0, -7 to 0, 0 to 7, 0 to -7)) build.fill(x - 1, FLOOR + 4, z - 1, x + 1, FLOOR + 4, z + 1, Material.BLUE_ICE)
    }

    override fun kit(p: Player, g: Gamer) {
        percent[g] = 0
        lives.putIfAbsent(g, 3)
        p.inventory.addItem(item(Material.STICK, "<gold>ホームランバット"), item(Material.SNOWBALL, "<white>雪玉", 16), item(Material.FEATHER, "<aqua>空中ジャンプ <gray>(右クリック)"))
    }

    override fun onHit(attacker: Gamer, victim: Gamer, e: org.bukkit.event.entity.EntityDamageByEntityEvent) {
        val snow = e.damager is Snowball
        val bat = attacker.player.inventory.itemInMainHand.type == Material.STICK
        percent.merge(victim, if (snow) 6 else if (bat) 11 else 4, Int::plus)
        e.damage = 0.01
        val power = 0.35 + percent.getValue(victim) / 100.0 * 1.3
        val dir = victim.player.location.toVector().subtract(if (snow) e.damager.location.toVector() else attacker.player.location.toVector()).setY(0)
        if (dir.lengthSquared() > 0.001) dir.normalize()
        later(1) { if (victim.alive && victim.id in gamers) victim.player.velocity = dir.multiply(power).setY(0.25 + power * 0.3) }
        victim.player.level = percent.getValue(victim)
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        if (item?.type != Material.FEATHER || g.player.hasCooldown(Material.FEATHER)) return
        g.player.setCooldown(Material.FEATHER, 80)
        g.player.velocity = g.player.location.direction.multiply(0.6).setY(1.0)
    }

    override fun onSecond() {
        if (left % 5 == 0) active.forEach { g -> if (!g.player.inventory.contains(Material.SNOWBALL, 16)) g.player.inventory.addItem(item(Material.SNOWBALL, "<white>雪玉", 2)) }
    }

    override fun onDeath(g: Gamer, killer: Gamer?) {
        killer?.let { it.score++ }
        val rest = lives.merge(g, -1, Int::plus)!!
        if (rest <= 0) return eliminate(g)
        respawn(g, 2) { at(0.5, FLOOR + 6.0, 0.5) }
    }

    override fun onTimeUp() {
        val best = alive.maxOf { lives[it] ?: 0 }
        finish(alive.filter { lives[it] == best })
    }

    override fun sidebar(g: Gamer) = alive.sortedByDescending { lives[it] }.take(10).map { "<white>${it.name} <red>${"❤".repeat(lives[it] ?: 0)} <yellow>${percent[it] ?: 0}%" }
}
