package net.azisaba.jg.plugin.arcade.games

import kotlin.random.Random
import net.azisaba.jg.plugin.arcade.Dye
import net.azisaba.jg.plugin.arcade.Gamer
import net.azisaba.jg.plugin.arcade.Match
import net.azisaba.jg.plugin.arcade.MatchContext
import net.azisaba.jg.plugin.arcade.MatchState
import net.azisaba.jg.plugin.arcade.Prop
import net.azisaba.jg.plugin.arcade.circle
import net.azisaba.jg.plugin.arcade.item
import net.azisaba.jg.plugin.arcade.leather
import net.azisaba.jg.plugin.arcade.mm
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.block.data.BlockData
import org.bukkit.entity.AbstractArrow
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Entity
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.entity.Snowball
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.ProjectileHitEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.potion.PotionEffectType
import org.bukkit.util.Vector
import org.joml.Matrix4f

/** Games in a house of random rooms, with one side hunting the other. */
abstract class MansionGame(c: MatchContext) : Match(c) {
    protected val rooms = ArrayList<Location>()
    protected val grid = 4
    protected val room = 9
    protected val extent = grid * room / 2

    /** Furniture blocks; also what hiders can be. */
    protected val furniture = listOf(
        Material.BOOKSHELF, Material.BARREL, Material.CRAFTING_TABLE, Material.HAY_BLOCK, Material.PUMPKIN,
        Material.MELON, Material.JUKEBOX, Material.LOOM, Material.CAULDRON, Material.FLETCHING_TABLE,
    )

    override val spectate get() = at(0.5, 72.0, 0.5)

    override fun build() {
        val floors = listOf(Material.OAK_PLANKS, Material.SPRUCE_PLANKS, Material.WHITE_WOOL, Material.POLISHED_DIORITE, Material.RED_WOOL, Material.BRICKS)
        build.fill(-extent, 63, -extent, extent, 63, extent, Material.STONE)
        for (gx in 0 until grid) for (gz in 0 until grid) {
            val x = -extent + gx * room
            val z = -extent + gz * room
            build.fill(x, 64, z, x + room, 64, z + room, floors.random())
            rooms += at(x + room / 2 + 0.5, 65.0, z + room / 2 + 0.5)
        }
        for (i in 0..grid) {
            val w = -extent + i * room
            build.fill(w, 65, -extent, w, 68, extent, Material.STRIPPED_SPRUCE_WOOD)
            build.fill(-extent, 65, w, extent, 68, w, Material.STRIPPED_SPRUCE_WOOD)
        }
        for (gx in 0 until grid) for (gz in 0 until grid) {
            val x = -extent + gx * room
            val z = -extent + gz * room
            // a doorway in every inner wall
            if (gx > 0) build.fill(x, 65, z + 4, x, 66, z + 5, Material.AIR)
            if (gz > 0) build.fill(x + 4, 65, z, x + 5, 66, z, Material.AIR)
            build.set(x + room / 2, 68, z + room / 2, Material.SEA_LANTERN)
            repeat(Random.nextInt(4, 8)) {
                val fx = x + Random.nextInt(1, room)
                val fz = z + Random.nextInt(1, room)
                val nearDoor = fx - x in 3..6 && (fz - z <= 2 || fz - z >= room - 2) || fz - z in 3..6 && (fx - x <= 2 || fx - x >= room - 2)
                val middle = fx - x in 3..5 && fz - z in 3..5
                if (!nearDoor && !middle) build.set(fx, 65, fz, furniture.random())
            }
        }
        build.fill(-extent, 69, -extent, extent, 69, extent, Material.BARRIER)
        rooms.shuffle()
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = rooms[index % rooms.size].clone().add(Random.nextDouble(-1.0, 1.0), 0.0, Random.nextDouble(-1.0, 1.0))
}

/** マーダーミステリー: one murderer, one detective, everyone else collects gold for a bow. */
class MurderMystery(c: MatchContext) : MansionGame(c) {
    private lateinit var murderer: Gamer
    private var detective: Gamer? = null
    private var bowDropped: Item? = null

    init {
        pvp = true
        hideNames = true
        naturalRegen = false
    }

    override fun onStart() {
        val list = gamers.values.shuffled()
        murderer = list[0]
        detective = list.getOrNull(1)
        for (g in list) {
            val p = g.player
            val (role, text) = when (g) {
                murderer -> "<red><bold>殺人鬼" to "10秒後に剣が手に入る。全員倒せ!"
                detective -> "<aqua><bold>探偵" to "弓で殺人鬼を撃て。間違えたら自分も死ぬ"
                else -> "<green><bold>市民" to "殺人鬼から逃げろ。金を10個集めると弓がもらえる"
            }
            p.showTitle(titleOf(role, "<white>$text", 5, 80))
            p.sendMessage(mm("<gray>あなたは $role <gray>です。$text"))
        }
        later(200) {
            if (murderer.alive) murderer.player.inventory.setItem(1, item(Material.IRON_SWORD, "<red>凶器 <gray>(右クリックで投げる)"))
            detective?.takeIf { it.alive }?.player?.inventory?.apply {
                setItem(1, item(Material.BOW, "<aqua>探偵の弓"))
                setItem(9, item(Material.ARROW))
            }
            tell("<red>殺人鬼が凶器を手に入れた…")
        }
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        if (item?.type != Material.IRON_SWORD || g !== murderer || g.player.hasCooldown(Material.IRON_SWORD)) return
        g.player.setCooldown(Material.IRON_SWORD, 100)
        g.player.launchProjectile(Snowball::class.java, g.player.location.direction.multiply(1.6)).item = item(Material.IRON_SWORD)
    }

    override fun onHit(attacker: Gamer, victim: Gamer, e: EntityDamageByEntityEvent) {
        val melee = e.damager is Player
        val stab = attacker === murderer && (if (melee) attacker.player.inventory.itemInMainHand.type == Material.IRON_SWORD else e.damager is Snowball)
        val shot = e.damager is AbstractArrow
        if (!stab && !shot) {
            e.isCancelled = true
            return
        }
        e.damage = 1000.0
        // the wrong one was shot
        if (shot && attacker !== murderer && victim !== murderer) later(1) {
            tell("<yellow>無実の人が撃たれた…")
            kill(attacker, silent = true)
        }
    }

    override fun onProjectile(shooter: Gamer, projectile: Projectile, e: ProjectileHitEvent) {
        if (projectile is AbstractArrow && e.hitBlock != null) projectile.remove()
        if (shooter === detective) later(80) { if (shooter.alive) shooter.player.inventory.setItem(9, item(Material.ARROW)) }
    }

    override fun onDeath(g: Gamer, killer: Gamer?) {
        val l = g.player.location
        val hero = killer?.takeIf { g === murderer }
        if (g === detective) bowDropped = world.dropItem(l, item(Material.BOW, "<aqua>探偵の弓")).also { it.isGlowing = true }
        if (killer === murderer) killer.score++
        if (g === murderer) {
            g.alive = false
            g.player.gameMode = GameMode.SPECTATOR
            return finish(alive.toList(), hero?.let { "${it.name} が殺人鬼 ${g.name} を倒した!" } ?: "殺人鬼 ${g.name} は死んだ!")
        }
        eliminate(g)
    }

    override fun onLeave(g: Gamer) {
        if (::murderer.isInitialized && g === murderer) finish(alive.filter { it !== g }, "殺人鬼が逃げ出した! 市民の勝利!")
    }

    override fun checkEnd() {
        if (!::murderer.isInitialized || started == 1) return super.checkEnd()
        if (murderer.alive && alive.size == 1) finish(listOf(murderer), "殺人鬼 ${murderer.name} の勝利!")
    }

    override fun onTimeUp() = finish(alive.filter { it !== murderer }, "市民が生き残った! 殺人鬼は ${murderer.name}")

    override fun onPickup(g: Gamer, item: Item): Boolean {
        if (item === bowDropped || item.itemStack.type == Material.BOW) {
            if (g === murderer) return false
            detective = g
            g.player.inventory.setItem(9, item(Material.ARROW))
            tell("<aqua>誰かが探偵の弓を拾った!")
            return true
        }
        if (item.itemStack.type != Material.GOLD_INGOT) return false
        later(1) {
            val inv = g.player.inventory
            if (g !== murderer && g.alive && inv.contains(Material.GOLD_INGOT, 10)) {
                inv.removeItem(ItemStack(Material.GOLD_INGOT, 10))
                if (!inv.contains(Material.BOW)) inv.addItem(item(Material.BOW, "<gold>金の弓"))
                inv.addItem(item(Material.ARROW))
                g.player.sendMessage(mm("<gold>金10個で矢を手に入れた!"))
            }
        }
        return true
    }

    override fun onSecond() {
        if (left % 3 == 0) rooms.random().let { world.dropItem(it.clone().add(Random.nextDouble(-2.0, 2.0), 0.5, Random.nextDouble(-2.0, 2.0)), ItemStack(Material.GOLD_INGOT)) }
        if (left == 30 && murderer.alive) {
            active.forEach { it.player.isGlowing = true }
            tell("<red>残り30秒! 全員の位置が光ります")
        }
    }

    override fun sidebar(g: Gamer) = listOf(
        "<gray>役職 " + if (!::murderer.isInitialized) "?" else when (g) {
            murderer -> "<red>殺人鬼"
            detective -> "<aqua>探偵"
            else -> "<green>市民"
        },
    )

    override fun phase() = Phase("殺人鬼が凶器を手に入れるまで", 200 - ticks)
}

/** Whoever holds the TNT when it goes off is out. */
class TntTag(c: MatchContext) : ArenaGameBase(c) {
    private val holders = LinkedHashSet<Gamer>()
    private var fuse = 0
    private val bombs = HashMap<Gamer, Prop>()
    private val stage by lazy { stage(at(0.5, 65.0, 0.5)) }

    /** Over the heads of the holders, beating faster and faster. */
    private fun bombs(rest: Int) {
        bombs.keys.filter { it !in holders || !it.alive || it.id !in gamers }.forEach { g -> bombs.remove(g)?.let { stage.drop(it) } }
        val beat = maxOf(2, rest / 40)
        for (g in holders) {
            if (!g.alive || g.id !in gamers) continue
            val over = g.player.location.add(0.0, 2.75, 0.0)
            val p = bombs.getOrPut(g) { stage.prop("bomb", at = over) }
            p.move(over, 2)
            val yaw = ((180f - over.yaw) / 180f * Math.PI).toFloat()
            p.pose(Matrix4f().rotateY(yaw).scale(1f + 0.15f * kotlin.math.sin(ticks * Math.PI / beat / 2).toFloat()), 2)
        }
    }

    init {
        pvp = true
        freeze = 3
    }

    override fun onStart() = round()

    private fun round() {
        holders.clear()
        fuse = ticks + if (ticks == 0) 33 * 20 else 25 * 20
        active.shuffled().take(maxOf(1, active.size / 4)).forEach { give(it) }
        tell("<red><bold>${holders.joinToString("、") { it.name }} がTNTを持っています!")
    }

    private fun give(g: Gamer) {
        holders += g
        val p = g.player
        p.inventory.setHelmet(item(Material.TNT))
        for (i in 0..8) p.inventory.setItem(i, item(Material.TNT, "<red>誰かを殴って押し付けろ!"))
        p.effect(PotionEffectType.SPEED, -1, 3)
        p.isGlowing = true
        p.playSound(p.location, Sound.ENTITY_TNT_PRIMED, 1f, 1f)
    }

    private fun take(g: Gamer) {
        holders -= g
        val p = g.player
        p.inventory.clear()
        p.isGlowing = false
        p.effect(PotionEffectType.SPEED, -1, 2)
    }

    override fun kit(p: Player, g: Gamer) {
        p.effect(PotionEffectType.SPEED, -1, 2)
    }

    override fun onHit(attacker: Gamer, victim: Gamer, e: EntityDamageByEntityEvent) {
        e.damage = 0.01
        if (attacker !in holders || victim in holders) return
        take(attacker)
        give(victim)
        tell("<yellow>${attacker.name}</yellow> <gray>→</gray> <red>${victim.name}")
    }

    override fun onLeave(g: Gamer) {
        holders -= g
    }

    override fun onTick() {
        val rest = fuse - ticks
        if (ticks % 2 == 0) bombs(rest)
        if (rest > 0) {
            if (rest < 100 && rest % 10 == 0) sound(Sound.BLOCK_NOTE_BLOCK_HAT, 2f)
            if (holders.isEmpty()) round()
            return
        }
        holders.toList().forEach {
            world.spawnParticle(Particle.EXPLOSION_EMITTER, it.player.location, 1)
            world.playSound(it.player.location, Sound.ENTITY_GENERIC_EXPLODE, 1f, 1f)
            kill(it)
        }
        if (state == MatchState.PLAYING) round()
    }

    override fun phase() = Phase("爆発まで", fuse - ticks)
}

/** The arena of [ArenaGame] without its rules, for elimination games. */
abstract class ArenaGameBase(c: MatchContext) : Match(c) {
    override fun build() {
        build.fill(-20, 64, -20, 20, 64, 20) { x, _, z -> if ((x + z) % 7 == 0) Material.LIGHT_GRAY_CONCRETE else Material.GRAY_CONCRETE }
        build.walls(-21, 64, -21, 21, 71, 21, Material.POLISHED_BLACKSTONE_BRICKS)
        repeat(26) {
            val x = Random.nextInt(-18, 17)
            val z = Random.nextInt(-18, 17)
            if (x * x + z * z < 30) return@repeat
            val h = Random.nextInt(1, 5)
            build.fill(x, 65, z, x + Random.nextInt(0, 4), 64 + h, z + Random.nextInt(0, 4), Dye.entries.random().block("CONCRETE"))
            // a step to get up there
            build.set(x - 1, 65, z, Material.QUARTZ_BLOCK)
        }
        for ((x, y, z) in circle(world, 0.5, 65.0, 0.5, 14.0, 24).map { Triple(it.blockX, 65, it.blockZ) }) build.fill(x, y, z, x, y + 2, z, Material.AIR)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, 0.5, 65.0, 0.5, 14.0, 24)[index % 24]
}

/** ゾンビ鬼ごっこ: the caught join the zombies; the last humans win when time runs out. */
class Infection(c: MatchContext) : MansionGame(c) {
    private val zombies = HashSet<Gamer>()

    init {
        pvp = true
        respawns = true
        naturalRegen = false
    }

    override fun kit(p: Player, g: Gamer) {
        if (g in zombies) {
            p.inventory.setHelmet(item(Material.ZOMBIE_HEAD))
            p.inventory.setChestplate(leather(Material.LEATHER_CHESTPLATE, org.bukkit.Color.GREEN))
            p.inventory.setItem(0, item(Material.ROTTEN_FLESH, "<dark_green>感染の手"))
            p.effect(PotionEffectType.SPEED, -1, 1)
        } else p.inventory.addItem(item(Material.STICK, "<yellow>護身用の棒", 1, org.bukkit.enchantments.Enchantment.KNOCKBACK to 2), item(Material.SNOWBALL, null, 6))
    }

    override fun onStart() {
        tell("<gray>10秒後に感染者が決まります。逃げろ!")
        later(200) { repeat(maxOf(1, active.size / 6)) { active.filter { it !in zombies }.randomOrNull()?.let { infect(it, null) } } }
    }

    private fun infect(g: Gamer, by: Gamer?) {
        if (!zombies.add(g)) return
        by?.point(1, "感染させた!")
        tell("<dark_green>${g.name} <gray>が感染した!" + if (humans().isNotEmpty()) " <white>生存者 残り${humans().size}人" else "")
        world.playSound(g.player.location, Sound.ENTITY_ZOMBIE_INFECT, 2f, 1f)
        world.spawnParticle(Particle.DUST, g.player.location.add(0.0, 1.0, 0.0), 40, 0.4, 0.8, 0.4, Particle.DustOptions(org.bukkit.Color.GREEN, 1.5f))
        respawn(g, 0) { g.player.location }
        if (humans().isEmpty()) finish(zombies.filter { it.id in gamers }, "感染者の勝利! 人類は滅亡した")
    }

    private fun humans() = alive.filter { it !in zombies }

    override fun onHit(attacker: Gamer, victim: Gamer, e: EntityDamageByEntityEvent) {
        if ((attacker in zombies) == (victim in zombies)) {
            e.isCancelled = true
            return
        }
        e.damage = 0.01
        if (attacker in zombies) later(1) { if (victim.id in gamers && attacker.id in gamers) infect(victim, attacker) }
    }

    override fun onLeave(g: Gamer) {
        zombies -= g
    }

    override fun checkEnd() {
        if (alive.isEmpty()) return finish(emptyList())
        if (started == 1 || spec.seconds - left < 11) return
        if (humans().isEmpty()) finish(alive, "感染者の勝利!")
        else if (zombies.isEmpty()) humans().random().let { infect(it, null) }
    }

    override fun onDeath(g: Gamer, killer: Gamer?) = respawn(g, 0) { rooms.random().clone() }
    override fun onTimeUp() = finish(humans(), "${humans().size}人が生き残った!")
    override fun sidebar(g: Gamer) = listOf("<green>生存者 <white>${humans().size}", "<dark_green>感染者 <white>${zombies.size}")

    override fun phase() = Phase("感染者が決まるまで", 200 - ticks)
}

/** かくれんぼ: hiders look like a piece of furniture. */
class PropHunt(c: MatchContext) : MansionGame(c) {
    private val seekers = HashSet<Gamer>()
    private val props = HashMap<Gamer, BlockDisplay>()
    private val shape = HashMap<Gamer, BlockData>()
    private var released = false

    init {
        pvp = true
        hideNames = true
        naturalRegen = false
    }

    override fun onStart() {
        val list = gamers.values.shuffled()
        seekers += list.take(if (list.size == 1) 0 else maxOf(1, list.size / 5))
        for (g in list) {
            val p = g.player
            if (g in seekers) {
                p.effect(PotionEffectType.BLINDNESS, 25)
                p.effect(PotionEffectType.SLOWNESS, 25, 10)
                p.showTitle(titleOf("<red><bold>鬼", "<white>25秒後に探し始めよう", 5, 80))
            } else {
                disguise(g, furniture.random().createBlockData())
                p.showTitle(titleOf("<green><bold>隠れる側", "<white>家具になりきって隠れろ! (スニークで変身)", 5, 80))
            }
        }
        later(500) {
            released = true
            tell("<red><bold>鬼が動き出した!")
            seekers.filter { it.alive }.forEach { g ->
                g.player.inventory.addItem(item(Material.DIAMOND_SWORD, "<red>鬼の剣"), item(Material.BOW), item(Material.ARROW, null, 5))
                g.player.inventory.setChestplate(item(Material.IRON_CHESTPLATE))
                g.player.effect(PotionEffectType.SPEED, -1, 1)
            }
        }
    }

    private fun disguise(g: Gamer, data: BlockData) {
        shape[g] = data
        props.remove(g)?.remove()
        val p = g.player
        p.isInvisible = true
        p.effect(PotionEffectType.INVISIBILITY, -1)
        p.inventory.setItem(0, item(data.material, "<green>あなたはこれです"))
        props[g] = world.spawn(p.location.apply { yaw = 0f; pitch = 0f }, BlockDisplay::class.java) {
            it.block = data
            it.teleportDuration = 2
            it.transformation = it.transformation.apply { translation.set(-0.5f, 0f, -0.5f) }
        }
    }

    /** Copies the block being looked at. */
    override fun onSneak(g: Gamer) {
        if (g in seekers) return
        val b = g.player.getTargetBlockExact(4) ?: return
        if (b.type in furniture) {
            disguise(g, b.blockData)
            g.player.playSound(g.player.location, Sound.ITEM_ARMOR_EQUIP_LEATHER, 1f, 1f)
        }
    }

    override fun onTick() {
        for ((g, display) in props) {
            val l = g.player.location
            // standing still snaps to the block grid, like real furniture
            val still = g.player.velocity.let { it.x * it.x + it.z * it.z } < 0.0001 && lastMove[g]?.let { ticks - it > 30 } == true
            val to = if (still) at(l.blockX + 0.5, l.y, l.blockZ + 0.5) else at(l.x, l.y, l.z)
            if (display.location.distanceSquared(to) > 0.0001) display.teleport(to)
        }
        if (released && ticks % 400 == 0) props.keys.forEach { world.playSound(it.player.location, Sound.ENTITY_CHICKEN_AMBIENT, 2f, 1f) }
        if (ticks % 2 == 0) for (g in props.keys) {
            val l = g.player.location
            if (before[g]?.let { it.distanceSquared(l) > 0.001 } != false) lastMove[g] = ticks
            before[g] = l
        }
    }

    private val lastMove = HashMap<Gamer, Int>()
    private val before = HashMap<Gamer, Location>()

    override fun onHit(attacker: Gamer, victim: Gamer, e: EntityDamageByEntityEvent) {
        if (attacker !in seekers || victim in seekers || !released) e.isCancelled = true
    }

    /** Hitting real furniture hurts. */
    override fun onSwing(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        if (g !in seekers || !released) return
        val b = e.clickedBlock ?: return
        val hider = active.firstOrNull { it !in seekers && it.player.location.distanceSquared(b.location.add(0.5, 0.0, 0.5)) < 1.0 }
        if (hider != null) hider.player.damage(7.0, g.player)
        else if (b.type in furniture) g.player.damage(1.0)
    }

    override fun onDeath(g: Gamer, killer: Gamer?) {
        props.remove(g)?.remove()
        killer?.let { it.score++ }
        eliminate(g)
    }

    override fun onLeave(g: Gamer) {
        props.remove(g)?.remove()
    }

    private fun hiders() = alive.filter { it !in seekers }

    override fun checkEnd() {
        if (alive.isEmpty()) return finish(emptyList())
        if (started == 1 || seekers.isEmpty()) return
        if (hiders().isEmpty()) finish(seekers.filter { it.id in gamers }, "鬼の勝利! 全員見つかった")
        else if (seekers.none { it.alive }) finish(hiders(), "隠れた人の勝利! 鬼は全滅した")
    }

    override fun onTimeUp() = finish(hiders(), "${hiders().size}人が隠れきった!")
    override fun sidebar(g: Gamer) = listOf("<red>鬼 <white>${seekers.count { it.alive }}", "<green>隠れている人 <white>${hiders().size}")

    override fun phase() = Phase("鬼が動き出すまで", 500 - ticks)
}
