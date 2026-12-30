package net.azisaba.jg.plugin.arcade

import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.joml.Matrix4f

/**
 * A model of the resource pack (`assets/junkarcade/items/<model>.json`) that glides from pose to pose.
 * Only [viewers] see it: without the pack there would be a purple block.
 *
 * Poses are matrices relative to [origin], in blocks; the middle of the model (8, 8, 8) is at zero.
 */
class Prop(plugin: Plugin, origin: Location, model: String, viewers: Collection<Player>, color: Color? = null) {
    val display: ItemDisplay = origin.world.spawn(origin, ItemDisplay::class.java) {
        it.isPersistent = false
        it.isVisibleByDefault = false
        it.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.NONE
        it.brightness = Display.Brightness(15, 15)
        it.setItemStack(stack(model, color))
        it.setTransformationMatrix(Matrix4f().scale(0f))
    }
    private var pose: Matrix4f? = null

    init {
        viewers.forEach { it.showEntity(plugin, display) }
    }

    /** Moves there within [over] ticks. */
    fun pose(to: Matrix4f, over: Int = 0) {
        if (pose == to) return
        pose = Matrix4f(to)
        display.interpolationDelay = 0
        display.interpolationDuration = over
        display.setTransformationMatrix(to)
    }

    fun remove() = display.remove()

    private fun stack(model: String, color: Color?) = ItemStack(Material.PAPER).apply {
        editMeta { meta ->
            meta.itemModel = NamespacedKey("junkarcade", model)
            if (color != null) meta.setCustomModelDataComponent(meta.customModelDataComponent.apply { colors = listOf(color) })
        }
    }
}
