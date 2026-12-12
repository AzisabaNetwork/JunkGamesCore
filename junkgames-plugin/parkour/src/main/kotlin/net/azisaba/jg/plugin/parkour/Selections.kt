package net.azisaba.jg.plugin.parkour

import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import java.util.UUID

/**
 * Selecting a box with the selection tool (stone axe): left click a block for one corner, right click
 * for the other. A selection belongs to one course; while it exists,
 * `/parkoursetting` and `/checkarea` can omit the course name.
 */
class Selections(private val game: ParkourGame) : Listener {
    class Selection(val courseName: String) {
        var world: String? = null
        var corner1: IntArray? = null
        var corner2: IntArray? = null

        fun region(): BlockRegion? {
            val w = world ?: return null
            val a = corner1 ?: return null
            val b = corner2 ?: return null
            return BlockRegion.of(w, a[0], a[1], a[2], b[0], b[1], b[2])
        }

        override fun toString(): String {
            fun c(v: IntArray?) = v?.joinToString(",") ?: "?"
            return "${world ?: "?"},${c(corner1)},${c(corner2)}"
        }
    }

    private val key = NamespacedKey(game, "selection-tool")
    private val selections = HashMap<UUID, Selection>()

    operator fun get(player: Player): Selection? = selections[player.uniqueId]

    fun start(player: Player, course: Course) {
        val selection = Selection(course.name)
        selections[player.uniqueId] = selection
        player.inventory.addItem(tool(selection))
    }

    fun finish(player: Player) {
        selections.remove(player.uniqueId)
        player.inventory.contents.forEachIndexed { i, item -> if (isTool(item)) player.inventory.setItem(i, null) }
    }

    private fun tool(selection: Selection): ItemStack = ItemStack(Material.STONE_AXE).apply {
        editMeta { it.persistentDataContainer.set(key, PersistentDataType.BYTE, 1) }
    }.named(label(selection), listOf("§7@SelectionTool")).glowing()

    private fun label(selection: Selection) = "§b${selection.courseName} §r§7@ §7$selection"

    private fun isTool(item: ItemStack?): Boolean =
        item != null && !item.isEmpty && item.persistentDataContainer.has(key, PersistentDataType.BYTE)

    @EventHandler
    fun onInteract(e: PlayerInteractEvent) {
        if (e.hand != EquipmentSlot.HAND) return
        val selection = selections[e.player.uniqueId] ?: return
        val block = e.clickedBlock ?: return
        val item = e.item
        if (!isTool(item)) return
        val corner = intArrayOf(block.x, block.y, block.z)
        when (e.action) {
            Action.LEFT_CLICK_BLOCK -> selection.corner1 = corner
            Action.RIGHT_CLICK_BLOCK -> selection.corner2 = corner
            else -> return
        }
        e.isCancelled = true
        selection.world = block.world.name
        e.player.inventory.setItemInMainHand(item!!.clone().apply { editMeta { it.displayName(itemText(label(selection))) } })
    }

    @EventHandler
    fun onQuit(e: PlayerQuitEvent) {
        selections.remove(e.player.uniqueId)
    }
}
