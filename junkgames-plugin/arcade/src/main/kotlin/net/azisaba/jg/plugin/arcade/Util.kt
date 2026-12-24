package net.azisaba.jg.plugin.arcade

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Color
import org.bukkit.Difficulty
import org.bukkit.GameRules
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.WorldCreator
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.type.Leaves
import org.bukkit.enchantments.Enchantment
import org.bukkit.generator.ChunkGenerator
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.LeatherArmorMeta
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** MiniMessage text without the default italics of item names. */
fun mm(text: String): Component = MiniMessage.miniMessage().deserialize(text).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)

/** An item; named kit items never wear out. */
fun item(material: Material, name: String? = null, amount: Int = 1, vararg enchants: Pair<Enchantment, Int>): ItemStack =
    ItemStack(material, amount).apply {
        editMeta { m ->
            if (name != null) m.displayName(mm(name))
            if (material.maxDurability > 0) m.isUnbreakable = true
            enchants.forEach { (e, level) -> m.addEnchant(e, level, true) }
        }
    }

fun leather(material: Material, color: Color): ItemStack = item(material).apply { editMeta(LeatherArmorMeta::class.java) { it.setColor(color) } }

/** The colours used for teams and coloured blocks. */
enum class Dye(val label: String, val text: NamedTextColor, val color: Color) {
    RED("赤", NamedTextColor.RED, Color.fromRGB(0xE03030)),
    BLUE("青", NamedTextColor.BLUE, Color.fromRGB(0x3050E0)),
    LIME("緑", NamedTextColor.GREEN, Color.fromRGB(0x50D030)),
    YELLOW("黄", NamedTextColor.YELLOW, Color.fromRGB(0xF0E030)),
    ORANGE("橙", NamedTextColor.GOLD, Color.fromRGB(0xF09020)),
    PURPLE("紫", NamedTextColor.DARK_PURPLE, Color.fromRGB(0x9030C0)),
    PINK("桃", NamedTextColor.LIGHT_PURPLE, Color.fromRGB(0xF090C0)),
    LIGHT_BLUE("水", NamedTextColor.AQUA, Color.fromRGB(0x60B0F0)),
    WHITE("白", NamedTextColor.WHITE, Color.WHITE),
    BLACK("黒", NamedTextColor.DARK_GRAY, Color.BLACK),
    CYAN("青緑", NamedTextColor.DARK_AQUA, Color.TEAL),
    BROWN("茶", NamedTextColor.DARK_RED, Color.MAROON),
    GREEN("深緑", NamedTextColor.DARK_GREEN, Color.GREEN),
    GRAY("灰", NamedTextColor.GRAY, Color.GRAY),
    ;

    /** `block("WOOL")` → red wool and so on. */
    fun block(kind: String): Material = Material.valueOf("${name}_$kind")
    val wool: Material get() = block("WOOL")
    val tag: String get() = text.toString()
}

/** Creates a match world: empty, nothing saved, noon forever, no natural spawns. Main thread. */
fun createVoidWorld(key: NamespacedKey): World {
    val world = WorldCreator(key).generator(EmptyGenerator).generateStructures(false).createWorld() ?: error("ワールド $key を作れませんでした")
    world.isAutoSave = false
    world.difficulty = Difficulty.NORMAL
    world.time = 6000
    for (rule in listOf(
        GameRules.ADVANCE_TIME, GameRules.ADVANCE_WEATHER, GameRules.SPAWN_MOBS, GameRules.SHOW_DEATH_MESSAGES,
        GameRules.SHOW_ADVANCEMENT_MESSAGES, GameRules.MOB_GRIEFING, GameRules.LOCATOR_BAR,
    )) world.setGameRule(rule, false)
    world.setGameRule(GameRules.IMMEDIATE_RESPAWN, true)
    world.setGameRule(GameRules.RANDOM_TICK_SPEED, 0)
    world.setGameRule(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0)
    return world
}

private object EmptyGenerator : ChunkGenerator() {
    override fun getFixedSpawnLocation(world: World, random: java.util.Random) = Location(world, 0.5, 65.0, 0.5)
}

/** Block painting for arenas, without physics. */
class Builder(val world: World) {
    fun set(x: Int, y: Int, z: Int, m: Material) = world.getBlockAt(x, y, z).setType(m, false)
    fun set(x: Int, y: Int, z: Int, data: BlockData) = world.getBlockAt(x, y, z).setBlockData(data, false)
    fun get(x: Int, y: Int, z: Int): Material = world.getBlockAt(x, y, z).type

    fun fill(x1: Int, y1: Int, z1: Int, x2: Int, y2: Int, z2: Int, m: Material) = fill(x1, y1, z1, x2, y2, z2) { _, _, _ -> m }

    fun fill(x1: Int, y1: Int, z1: Int, x2: Int, y2: Int, z2: Int, m: (Int, Int, Int) -> Material?) {
        for (x in minOf(x1, x2)..maxOf(x1, x2)) for (y in minOf(y1, y2)..maxOf(y1, y2)) for (z in minOf(z1, z2)..maxOf(z1, z2)) {
            m(x, y, z)?.let { set(x, y, z, it) }
        }
    }

    /** The four walls of a box, without floor and ceiling. */
    fun walls(x1: Int, y1: Int, z1: Int, x2: Int, y2: Int, z2: Int, m: Material) =
        fill(x1, y1, z1, x2, y2, z2) { x, _, z -> m.takeIf { x == x1 || x == x2 || z == z1 || z == z2 } }

    fun disc(cx: Int, y: Int, cz: Int, radius: Int, m: Material) = disc(cx, y, cz, radius) { _, _ -> m }

    fun disc(cx: Int, y: Int, cz: Int, radius: Int, m: (Int, Int) -> Material?) {
        for (x in -radius..radius) for (z in -radius..radius) {
            if (inDisc(x, z, radius)) m(cx + x, cz + z)?.let { set(cx + x, y, cz + z, it) }
        }
    }

    /** The edge of a disc, [height] blocks high. */
    fun ring(cx: Int, y: Int, cz: Int, radius: Int, height: Int, m: Material) {
        for (x in -radius..radius) for (z in -radius..radius) {
            if (!inDisc(x, z, radius) || inDisc(x, z, radius - 1)) continue
            for (h in 0 until height) set(cx + x, y + h, cz + z, m)
        }
    }

    fun sphere(cx: Int, cy: Int, cz: Int, radius: Int, m: (Int, Int, Int) -> Material?) {
        for (x in -radius..radius) for (y in -radius..radius) for (z in -radius..radius) {
            if (x * x + y * y + z * z <= radius * radius + radius) m(cx + x, cy + y, cz + z)?.let { set(cx + x, cy + y, cz + z, it) }
        }
    }

    /** A floating island: grass top at [y], a stone cone below. */
    fun island(cx: Int, y: Int, cz: Int, radius: Int, top: Material = Material.GRASS_BLOCK, body: Material = Material.STONE) {
        for (d in 0..radius) {
            val r = if (d < 2) radius else radius - d + 1
            disc(cx, y - d, cz, r) { _, _ -> if (d == 0) top else if (d < 3) Material.DIRT else if (Random.nextInt(5) == 0) Material.ANDESITE else body }
        }
    }

    fun tree(x: Int, y: Int, z: Int, log: Material = Material.OAK_LOG, leaf: Material = Material.OAK_LEAVES) {
        val height = Random.nextInt(4, 7)
        val leaves = leaf.createBlockData().also { (it as? Leaves)?.isPersistent = true }
        for (dy in height - 2..height + 1) {
            val r = if (dy < height) 2 else 1
            for (dx in -r..r) for (dz in -r..r) {
                if (abs(dx) == r && abs(dz) == r && (dy > height || Random.nextBoolean())) continue
                if (get(x + dx, y + dy, z + dz).isAir) set(x + dx, y + dy, z + dz, leaves)
            }
        }
        for (dy in 0 until height) set(x, y + dy, z, log)
    }

    companion object {
        fun inDisc(x: Int, z: Int, radius: Int) = x * x + z * z <= radius * radius + radius
    }
}

/** [count] places on a circle, all looking at its centre. */
fun circle(world: World, x: Double, y: Double, z: Double, radius: Double, count: Int): List<Location> = (0 until maxOf(1, count)).map { i ->
    val a = Math.PI * 2 * i / maxOf(1, count)
    Location(world, x + cos(a) * radius, y, z + sin(a) * radius).apply { direction = org.bukkit.util.Vector(-cos(a), 0.0, -sin(a)) }
}

fun time(seconds: Int): String = "%d:%02d".format(seconds / 60, seconds % 60)

val SIDES = listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)

/** Picks by weight. */
fun <T> List<Pair<Int, T>>.weighted(): T {
    var roll = Random.nextInt(sumOf { it.first })
    for ((w, v) in this) {
        roll -= w
        if (roll < 0) return v
    }
    return last().second
}
