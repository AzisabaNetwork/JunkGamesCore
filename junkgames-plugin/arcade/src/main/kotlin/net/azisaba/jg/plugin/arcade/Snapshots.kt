package net.azisaba.jg.plugin.arcade

import org.bukkit.GameMode
import org.bukkit.attribute.Attribute
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.Base64

/**
 * What a player had before entering a match. Kept on disk while they play, so a crash never
 * loses inventories.
 */
class Snapshots(plugin: Arcade) {
    private val dir = plugin.dataFolder.resolve("snapshots")

    private fun file(p: Player) = dir.resolve("${p.uniqueId}.yml")

    fun save(p: Player) {
        val y = YamlConfiguration()
        y["inventory"] = Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(p.inventory.contents))
        y["health"] = p.health
        y["food"] = p.foodLevel
        y["saturation"] = p.saturation.toDouble()
        y["level"] = p.level
        y["exp"] = p.exp.toDouble()
        y["mode"] = p.gameMode.name
        y["flight"] = p.allowFlight
        y["effects"] = p.activePotionEffects.toList()
        y.save(file(p))
    }

    /** Gives everything back; false when there is nothing to restore. */
    fun restore(p: Player): Boolean {
        val f = file(p)
        if (!f.isFile) return false
        val y = YamlConfiguration.loadConfiguration(f)
        reset(p, runCatching { GameMode.valueOf(y.getString("mode")!!) }.getOrDefault(GameMode.SURVIVAL))
        p.inventory.contents = ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(y.getString("inventory")!!))
        p.health = y.getDouble("health").coerceIn(0.5, p.getAttribute(Attribute.MAX_HEALTH)!!.value)
        p.foodLevel = y.getInt("food")
        p.saturation = y.getDouble("saturation").toFloat()
        p.level = y.getInt("level")
        p.exp = y.getDouble("exp").toFloat()
        p.allowFlight = y.getBoolean("flight")
        y.getList("effects")?.filterIsInstance<org.bukkit.potion.PotionEffect>()?.forEach { p.addPotionEffect(it) }
        f.delete()
        return true
    }

    companion object {
        /** Attributes games may touch, with the vanilla player values. */
        private val ATTRIBUTES = mapOf(
            Attribute.MAX_HEALTH to 20.0, Attribute.SCALE to 1.0, Attribute.GRAVITY to 0.08, Attribute.JUMP_STRENGTH to 0.42, Attribute.ATTACK_SPEED to 4.0,
            Attribute.KNOCKBACK_RESISTANCE to 0.0, Attribute.BLOCK_BREAK_SPEED to 1.0, Attribute.STEP_HEIGHT to 0.6, Attribute.SAFE_FALL_DISTANCE to 3.0,
            Attribute.ENTITY_INTERACTION_RANGE to 3.0,
        )

        /** A clean player: no items, effects or changed attributes, full health. */
        fun reset(p: Player, mode: GameMode) {
            p.closeInventory()
            p.setItemOnCursor(null)
            p.leaveVehicle()
            p.inventory.clear()
            p.activePotionEffects.forEach { p.removePotionEffect(it.type) }
            ATTRIBUTES.forEach { (a, value) -> p.getAttribute(a)?.baseValue = value }
            p.health = p.getAttribute(Attribute.MAX_HEALTH)!!.value
            p.absorptionAmount = 0.0
            p.foodLevel = 20
            p.saturation = 5f
            p.level = 0
            p.exp = 0f
            p.fireTicks = 0
            p.freezeTicks = 0
            p.arrowsInBody = 0
            p.fallDistance = 0f
            p.isGlowing = false
            p.isInvisible = false
            p.isGliding = false
            p.walkSpeed = 0.2f
            p.gameMode = mode
            p.allowFlight = mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR
            p.isFlying = mode == GameMode.SPECTATOR
        }
    }
}
