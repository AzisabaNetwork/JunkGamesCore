package net.azisaba.jg.plugin.arcade.games

import net.azisaba.jg.plugin.arcade.Gamer
import net.azisaba.jg.plugin.arcade.Match
import net.azisaba.jg.plugin.arcade.MatchContext
import net.azisaba.jg.plugin.arcade.MatchState
import net.azisaba.jg.plugin.arcade.circle
import net.azisaba.jg.plugin.arcade.item
import net.azisaba.jg.plugin.arcade.mm
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.block.Block
import org.bukkit.block.Container
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import org.bukkit.entity.TNTPrimed
import org.bukkit.entity.TextDisplay
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.potion.PotionEffectType
import org.bukkit.util.noise.SimplexOctaveGenerator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** Shared by the chest games: loot, graves, TNT and the end-game border. */
abstract class ChestGame(c: MatchContext) : Match(c) {
    /** Unopened chests, true for good ones. */
    protected val chests = HashMap<Block, Boolean>()
    private val opened = HashSet<Block>()
    private val graves = HashMap<Block, Inventory>()

    init {
        mode = GameMode.SURVIVAL
        pvp = true
        fallDamage = true
        hunger = true
        dropItems = true
        pickUp = true
        useBlocks = true
        moveItems = true
    }

    protected fun chest(x: Int, y: Int, z: Int, rich: Boolean) {
        build.set(x, y, z, if (rich) Material.TRAPPED_CHEST else Material.CHEST)
        chests[world.getBlockAt(x, y, z)] = rich
    }

    protected fun refill() {
        opened.clear()
        tell("<gold><bold>チェストの中身が補充されました!")
        sound(Sound.BLOCK_CHEST_OPEN, 0.8f)
    }

    protected fun loot(b: Block) {
        val rich = chests[b] ?: return
        if (!opened.add(b)) return
        (b.state as? Container)?.let { Loot.fill(it, if (rich) Loot.RICH else Loot.BASIC, Random.nextInt(4, 8)) }
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        val b = e.clickedBlock ?: return
        graves[b]?.let {
            e.isCancelled = true
            g.player.openInventory(it)
            world.playSound(b.location, Sound.BLOCK_GRAVEL_BREAK, 1f, 0.7f)
            return
        }
        loot(b)
    }

    /** Chests and graves stay whatever happens around them. */
    protected fun isKept(b: Block) = b in chests || b in graves

    /** Whoever falls leaves a grave with everything they carried. */
    protected fun bury(g: Gamer) {
        val p = g.player
        val items = p.inventory.contents.filterNotNull().filter { !it.type.isAir }
        val ground = groundBelow(p.location) ?: return
        val stone = ground.getRelative(0, 1, 0)
        if (chests.containsKey(stone) || graves.containsKey(stone)) return items.forEach { world.dropItemNaturally(p.location, it) }
        if (!chests.containsKey(ground)) ground.setType(Material.PODZOL, false)
        stone.setType(Material.MOSSY_COBBLESTONE_WALL, false)
        val inventory = Bukkit.createInventory(null, 54, mm("<dark_gray>${g.name}の墓"))
        items.forEach { inventory.addItem(it) }
        world.spawn(stone.location.add(0.5, 1.4, 0.5), TextDisplay::class.java) {
            it.text(mm("<gray>☠ <white>${g.name}の墓</white> ☠<newline><dark_gray>右クリックで漁る"))
            it.billboard = Display.Billboard.CENTER
        }
        graves[stone] = inventory
        world.spawnParticle(Particle.SOUL, stone.location.add(0.5, 0.5, 0.5), 25, 0.3, 0.6, 0.3, 0.03)
        world.playSound(stone.location, Sound.BLOCK_BELL_USE, 1f, 0.5f)
    }

    private fun groundBelow(l: Location): Block? {
        var b = l.block
        while (b.y > voidY - 5 && b.y > world.minHeight) {
            if (b.type.isSolid) return b
            b = b.getRelative(0, -1, 0)
        }
        return null
    }

    override fun onDeath(g: Gamer, killer: Gamer?) {
        bury(g)
        killer?.let {
            it.score++
            it.player.effect(PotionEffectType.REGENERATION, 5, 2)
        }
        eliminate(g)
        if (state == MatchState.PLAYING) sound(Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1f, 0.5f)
    }

    override fun onPlace(g: Gamer, b: Block, e: BlockPlaceEvent): Boolean {
        if (b.type != Material.TNT) return false
        later(1) {
            b.setType(Material.AIR, false)
            world.spawn(b.location.add(0.5, 0.0, 0.5), TNTPrimed::class.java) {
                it.fuseTicks = 40
                it.source = g.player
            }
        }
        return true
    }

    override fun onExplode(e: EntityExplodeEvent) {
        e.blockList().removeIf { isKept(it) }
        e.yield = 0f
    }

    protected fun border(centerSize: Double, start: Double, seconds: Long) {
        world.worldBorder.apply {
            setCenter(0.5, 0.5)
            size = start
            damageAmount = 1.0
            damageBuffer = 0.0
            warningDistance = 5
            changeSize(centerSize, seconds * 20)
        }
    }

    /** Time is up: kills decide among the survivors. */
    override fun onTimeUp() {
        val best = alive.maxOfOrNull { it.kills } ?: 0
        finish(alive.filter { it.kills == best })
    }
}

/**
 * チェストサバイバル: a generated island with ruins full of chests. Everyone starts around the
 * middle with nothing; the fallen leave graves to loot, and the border closes in.
 */
class SurvivalGames(c: MatchContext) : ChestGame(c) {
    private val radius = 62
    private val trees = listOf(Material.OAK_LOG to Material.OAK_LEAVES, Material.BIRCH_LOG to Material.BIRCH_LEAVES, Material.SPRUCE_LOG to Material.SPRUCE_LEAVES)
    private val noise = SimplexOctaveGenerator(Random.nextLong(), 4).apply { setScale(1 / 60.0) }

    init {
        freeze = 10
        voidY = 45.0
    }

    override val spectate get() = at(0.5, 90.0, 0.5)

    private fun height(x: Int, z: Int): Int {
        val d = hypot(x.toDouble(), z.toDouble())
        val hills = noise.noise(x.toDouble(), z.toDouble(), 0.5, 0.5, true) * 9
        val flat = ((d - 14) / 12).coerceIn(0.0, 1.0)
        val shore = ((d - (radius - 14)) / 14).coerceIn(0.0, 1.0)
        return (64 + 2 + hills * flat - shore * 9).toInt()
    }

    override fun build() {
        build.disc(0, 64, 0, radius) { x, z ->
            val h = height(x, z)
            val sand = h <= 63
            for (y in h - 4 until h) build.set(x, y, z, if (y == h - 4) Material.BEDROCK else if (sand) Material.SANDSTONE else if (y < h - 2) Material.STONE else Material.DIRT)
            build.set(x, h, z, if (sand) Material.SAND else Material.GRASS_BLOCK)
            for (y in h + 1..62) build.set(x, y, z, Material.WATER)
            if (!sand && hypot(x.toDouble(), z.toDouble()) > 18) when (Random.nextInt(60)) {
                in 0..9 -> build.set(x, h + 1, z, Material.SHORT_GRASS)
                10 -> build.set(x, h + 1, z, listOf(Material.POPPY, Material.DANDELION, Material.CORNFLOWER, Material.OXEYE_DAISY).random())
                11 -> if (Random.nextInt(2) == 0) trees.random().let { (log, leaf) -> build.tree(x, h + 1, z, log, leaf) }
            }
            null
        }
        centre()
        repeat(9) { i ->
            val a = PI * 2 * i / 9 + Random.nextDouble(0.4)
            val r = Random.nextDouble(26.0, 44.0)
            val x = (cos(a) * r).toInt()
            val z = (sin(a) * r).toInt()
            if (i % 3 == 0) tower(x, z) else ruin(x, z)
        }
        // chests lying about in the wild
        var left = 26
        while (left > 0) {
            val x = Random.nextInt(-50, 51)
            val z = Random.nextInt(-50, 51)
            if (hypot(x.toDouble(), z.toDouble()) !in 18.0..50.0) continue
            val y = world.getHighestBlockYAt(x, z)
            if (build.get(x, y, z).let { it != Material.GRASS_BLOCK && it != Material.SAND }) {
                left--
                continue
            }
            chest(x, y + 1, z, false)
            left--
        }
    }

    private fun centre() {
        build.disc(0, 66, 0, 11, Material.STONE_BRICKS)
        for (y in 67..73) build.disc(0, y, 0, 11, Material.AIR)
        build.disc(0, 67, 0, 3, Material.CHISELED_STONE_BRICKS)
        build.set(0, 68, 0, Material.LODESTONE)
        for ((x, z) in listOf(2 to 0, -2 to 0, 0 to 2, 0 to -2)) chest(x, 68, z, true)
        for ((x, z) in listOf(7 to 7, -7 to 7, 7 to -7, -7 to -7)) {
            build.fill(x, 67, z, x, 71, z, Material.STONE_BRICK_WALL)
            build.set(x, 72, z, Material.SEA_LANTERN)
        }
    }

    private fun ruin(cx: Int, cz: Int) {
        val y = height(cx, cz)
        build.fill(cx - 3, y, cz - 3, cx + 3, y, cz + 3, Material.OAK_PLANKS)
        build.fill(cx - 3, y + 1, cz - 3, cx + 3, y + 5, cz + 3, Material.AIR)
        build.fill(cx - 3, y - 5, cz - 3, cx + 3, y - 1, cz + 3, Material.COBBLESTONE)
        build.walls(cx - 3, y + 1, cz - 3, cx + 3, y + 3, cz + 3, Material.COBBLESTONE)
        for (dy in 1..3) build.fill(cx - 3, y + dy, cz - 3, cx + 3, y + dy, cz + 3) { x, _, z ->
            Material.AIR.takeIf { (x == cx - 3 || x == cx + 3 || z == cz - 3 || z == cz + 3) && (Random.nextInt(5) < dy - 1 || (x == cx && dy < 3)) }
        }
        build.set(cx, y + 3, cz, Material.LANTERN)
        chest(cx - 2, y + 1, cz - 2, false)
        chest(cx + 2, y + 1, cz + 2, Random.nextInt(3) == 0)
    }

    private fun tower(cx: Int, cz: Int) {
        val y = height(cx, cz)
        build.fill(cx - 2, y - 4, cz - 2, cx + 2, y, cz + 2, Material.STONE_BRICKS)
        build.fill(cx - 2, y + 1, cz - 2, cx + 2, y + 14, cz + 2, Material.AIR)
        build.walls(cx - 2, y + 1, cz - 2, cx + 2, y + 9, cz + 2, Material.STONE_BRICKS)
        build.fill(cx, y + 1, cz - 2, cx, y + 2, cz - 2, Material.AIR)
        val ladder = Material.LADDER.createBlockData { (it as org.bukkit.block.data.Directional).facing = org.bukkit.block.BlockFace.NORTH }
        build.fill(cx - 2, y + 9, cz - 2, cx + 2, y + 9, cz + 2, Material.OAK_PLANKS)
        for (dy in 1..9) build.set(cx, y + dy, cz + 1, ladder)
        build.walls(cx - 2, y + 10, cz - 2, cx + 2, y + 10, cz + 2, Material.STONE_BRICK_WALL)
        chest(cx - 1, y + 1, cz, false)
        chest(cx - 1, y + 10, cz - 1, true)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, 0.5, 67.0, 0.5, 9.0, total)[index]

    override fun kit(p: Player, g: Gamer) {
        p.inventory.setItem(8, item(Material.COMPASS, "<yellow>索敵コンパス"))
        // 1.8-style fighting: no attack cooldown
        p.getAttribute(org.bukkit.attribute.Attribute.ATTACK_SPEED)?.baseValue = 24.0
    }

    override fun onStart() {
        world.worldBorder.setCenter(0.5, 0.5)
        world.worldBorder.size = radius * 2.0
        tell("<gray>チェストは島じゅうの廃墟と塔にあります。赤いチェストは当たり!")
    }

    /** Plants, leaves and webs only: the map stays whole. */
    override fun onBreak(g: Gamer, b: Block, e: BlockBreakEvent): Boolean {
        e.isDropItems = false
        return !b.type.isSolid || b.type.name.endsWith("_LEAVES")
    }

    override fun onExplode(e: EntityExplodeEvent) = e.blockList().clear()

    override fun onSecond() {
        val passed = spec.seconds - left
        when (passed) {
            15 -> tell("<yellow>無敵時間が終わりました!")
            spec.seconds * 2 / 5 -> refill()
            spec.seconds / 2 -> {
                tell("<red><bold>ワールドボーダーが縮み始めました!")
                border(14.0, radius * 2.0, spec.seconds / 3L)
            }
        }
        for (g in active) {
            val p = g.player
            val near = active.filter { it !== g }.minByOrNull { it.player.location.distanceSquared(p.location) } ?: continue
            p.compassTarget = near.player.location
            if (p.inventory.itemInMainHand.type == Material.COMPASS) p.sendActionBar(mm("<yellow>${near.name} <white>${near.player.location.distance(p.location).toInt()}m"))
        }
    }

    override fun onDamage(g: Gamer, e: EntityDamageEvent) {
        if (spec.seconds - left < 15) e.isCancelled = true
    }

    override fun sidebar(g: Gamer) = listOf("<gray>キル <white>${g.kills}", "<gray>ボーダー <white>${world.worldBorder.size.toInt()}m")
}

/** スカイウォーズ: islands in the sky, bridge over and push the others off. */
class SkyWars(c: MatchContext) : ChestGame(c) {
    private val spawns = circle(world, 0.5, 66.0, 0.5, 30.0, 12)

    init {
        freeze = 5
        voidY = 35.0
    }

    override fun build() {
        for (l in spawns) {
            val x = l.blockX
            val z = l.blockZ
            build.island(x, 65, z, 4)
            build.tree(x + if (x > 0) 2 else -2, 66, z + if (z > 0) 2 else -2)
            chest(x - 1, 66, z + 1, false)
            chest(x + 1, 66, z - 1, false)
        }
        build.island(0, 66, 0, 10, Material.MOSS_BLOCK)
        build.fill(-1, 67, -1, 1, 69, 1, Material.STONE_BRICKS)
        for ((x, z) in listOf(3 to 0, -3 to 0, 0 to 3, 0 to -3, 6 to 6, -6 to -6)) chest(x, 67, z, true)
        build.set(0, 70, 0, Material.ENCHANTING_TABLE)
        for ((x, z) in listOf(18 to 5, -18 to -5, 5 to -18, -5 to 18)) {
            build.island(x, 70, z, 2, Material.END_STONE, Material.END_STONE)
            chest(x, 71, z, true)
        }
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = spawns[index * 12 / maxOf(total, 1) % 12].clone()

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.STONE_PICKAXE), item(Material.OAK_PLANKS, null, 32), item(Material.COOKED_BEEF, null, 4))
        p.getAttribute(org.bukkit.attribute.Attribute.ATTACK_SPEED)?.baseValue = 24.0
    }

    override fun onBreak(g: Gamer, b: Block, e: BlockBreakEvent) = !isKept(b)
    override fun onPlace(g: Gamer, b: Block, e: BlockPlaceEvent) = if (b.type == Material.TNT) super.onPlace(g, b, e) else b.y < 110

    override fun onSecond() {
        val passed = spec.seconds - left
        if (passed == spec.seconds * 2 / 5) refill()
        if (passed == spec.seconds * 2 / 3) {
            tell("<red><bold>ワールドボーダーが縮み始めました!")
            border(16.0, 90.0, spec.seconds / 4L)
        }
    }

    override fun sidebar(g: Gamer) = listOf("<gray>キル <white>${g.kills}")

    override fun phase() = Phase("チェストの補充まで", (spec.seconds * 2 / 5 - (spec.seconds - left)) * 20)
}
