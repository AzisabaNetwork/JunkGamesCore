package net.azisaba.jg.plugin.arcade

import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Display
import org.bukkit.entity.Entity
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.joml.Matrix4f
import kotlin.math.PI

/**
 * A model of the resource pack (`assets/junkarcade/items/<model>.json`) that glides from pose to pose.
 * Only [viewers] see it: without the pack there would be a purple block.
 *
 * Poses are matrices relative to [origin], in blocks; the middle of the model (8, 8, 8) is at zero, and its axes are
 * those of the world.
 */
class Prop(plugin: Plugin, origin: Location, private val look: String, viewers: Collection<Player>, color: Color? = null, range: Float = 2f) {
    val display: ItemDisplay = origin.world.spawn(origin.clone().apply { yaw = 0f; pitch = 0f }, ItemDisplay::class.java) {
        it.isPersistent = false
        it.isVisibleByDefault = false
        it.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.NONE
        it.viewRange = range
        it.brightness = Display.Brightness(15, 15)
        it.setItemStack(stack(look, color))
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
        // items are drawn turned around in displays
        display.setTransformationMatrix(Matrix4f(to).rotateY(PI.toFloat()))
    }

    fun paint(color: Color) = display.setItemStack(stack(look, color))

    /** Moves the whole thing, whatever its pose. */
    fun move(to: Location, over: Int) {
        if (display.teleportDuration != over) display.teleportDuration = over
        display.teleport(to.clone().apply { yaw = 0f; pitch = 0f })
    }

    fun remove() = display.remove()

    private fun stack(model: String, color: Color?) = ItemStack(Material.PAPER).apply {
        editMeta { meta ->
            meta.itemModel = NamespacedKey("junkarcade", model)
            if (color != null) meta.setCustomModelDataComponent(meta.customModelDataComponent.apply { colors = listOf(color) })
        }
    }
}

/** Everything shown to the same people at the same place, to be cleared away together. */
class Stage(val plugin: Plugin, val origin: Location, val viewers: Collection<Player>, private val range: Float = 2f) {
    private val props = LinkedHashSet<Prop>()

    fun prop(model: String, color: Color? = null, at: Location = origin): Prop = Prop(plugin, at, model, viewers, color, range).also { props += it }

    fun drop(p: Prop) {
        if (props.remove(p)) p.remove()
    }

    /** The plain version of something is not for these viewers. */
    fun instead(e: Entity) = viewers.forEach { it.hideEntity(plugin, e) }

    fun clear() {
        props.forEach { it.remove() }
        props.clear()
    }
}
