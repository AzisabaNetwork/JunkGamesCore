package net.azisaba.jg.plugin.arcade.games

import net.azisaba.jg.plugin.arcade.item
import net.azisaba.jg.plugin.arcade.weighted
import org.bukkit.Material
import org.bukkit.block.Container
import org.bukkit.enchantments.Enchantment
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.PotionMeta
import org.bukkit.potion.PotionType
import kotlin.random.Random

/** Chest contents of the survival games. */
object Loot {
    private fun one(m: Material, vararg e: Pair<Enchantment, Int>): () -> ItemStack = { item(m, null, 1, *e) }
    private fun some(m: Material, min: Int, max: Int): () -> ItemStack = { item(m, null, Random.nextInt(min, max + 1)) }
    private fun potion(type: PotionType, splash: Boolean = false): () -> ItemStack = {
        ItemStack(if (splash) Material.SPLASH_POTION else Material.POTION).apply { editMeta(PotionMeta::class.java) { it.basePotionType = type } }
    }

    val BASIC: List<Pair<Int, () -> ItemStack>> = listOf(
        10 to one(Material.WOODEN_SWORD), 10 to one(Material.STONE_SWORD), 8 to one(Material.STONE_AXE), 6 to one(Material.WOODEN_AXE),
        8 to one(Material.LEATHER_HELMET), 8 to one(Material.LEATHER_CHESTPLATE), 8 to one(Material.LEATHER_LEGGINGS), 8 to one(Material.LEATHER_BOOTS),
        5 to one(Material.CHAINMAIL_HELMET), 4 to one(Material.CHAINMAIL_CHESTPLATE), 4 to one(Material.CHAINMAIL_LEGGINGS), 5 to one(Material.CHAINMAIL_BOOTS),
        6 to one(Material.GOLDEN_HELMET), 5 to one(Material.GOLDEN_BOOTS),
        6 to one(Material.BOW), 9 to some(Material.ARROW, 3, 8), 5 to one(Material.FISHING_ROD), 4 to one(Material.SHIELD),
        12 to some(Material.BREAD, 1, 3), 10 to some(Material.COOKED_BEEF, 1, 3), 10 to some(Material.APPLE, 1, 4), 6 to some(Material.PUMPKIN_PIE, 1, 2),
        5 to some(Material.SNOWBALL, 3, 8), 4 to some(Material.EGG, 3, 8), 4 to some(Material.STICK, 1, 2), 3 to some(Material.IRON_INGOT, 1, 2), 2 to one(Material.DIAMOND),
        3 to one(Material.FLINT_AND_STEEL), 3 to some(Material.TNT, 1, 2), 4 to one(Material.CRAFTING_TABLE),
    )

    val RICH: List<Pair<Int, () -> ItemStack>> = listOf(
        9 to one(Material.IRON_SWORD), 5 to one(Material.STONE_SWORD, Enchantment.SHARPNESS to 2), 3 to one(Material.DIAMOND_SWORD), 6 to one(Material.IRON_AXE), 2 to one(Material.DIAMOND_AXE),
        8 to one(Material.IRON_HELMET), 7 to one(Material.IRON_CHESTPLATE), 7 to one(Material.IRON_LEGGINGS), 8 to one(Material.IRON_BOOTS),
        2 to one(Material.DIAMOND_HELMET), 1 to one(Material.DIAMOND_CHESTPLATE), 2 to one(Material.DIAMOND_BOOTS),
        6 to one(Material.BOW, Enchantment.POWER to 1), 4 to one(Material.CROSSBOW), 9 to some(Material.ARROW, 8, 16),
        8 to some(Material.GOLDEN_APPLE, 1, 2), 5 to some(Material.ENDER_PEARL, 1, 2), 8 to some(Material.COOKED_BEEF, 2, 5), 5 to some(Material.TNT, 2, 4),
        4 to potion(PotionType.HEALING, true), 3 to potion(PotionType.SWIFTNESS), 3 to potion(PotionType.STRENGTH), 3 to potion(PotionType.HARMING, true),
        3 to one(Material.TOTEM_OF_UNDYING), 3 to some(Material.DIAMOND, 1, 2), 3 to one(Material.FLINT_AND_STEEL), 2 to some(Material.WIND_CHARGE, 2, 6),
    )

    fun fill(chest: Container, table: List<Pair<Int, () -> ItemStack>>, count: Int) {
        val inv = chest.inventory
        inv.clear()
        inv.contents.indices.shuffled().take(count).forEach { inv.setItem(it, table.weighted()()) }
    }
}
