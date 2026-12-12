package net.azisaba.jg.plugin.parkour

import com.destroystokyo.paper.profile.ProfileProperty
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.SkullMeta
import org.bukkit.persistence.PersistentDataType
import java.io.InputStreamReader
import java.util.UUID

/**
 * The five items on the hotbar, on slots 0, 2, 4, 6 and 8.
 * They are recognized by a data tag, not by their material.
 */
enum class HotbarItem(val slot: Int) {
    CHECKPOINT_TELEPORTER(0),
    CHECKPOINT_LIST(2),
    COURSE_LIST(4),
    HIDE_MODE(6),
    PROFILE(8);

    companion object {
        fun bySlot(slot: Int): HotbarItem? = entries.firstOrNull { it.slot == slot }
    }
}

class Hotbar(private val plugin: ParkourGame) {
    private val key = NamespacedKey(plugin, "hotbar")

    fun build(item: HotbarItem, player: Player, user: User): ItemStack = when (item) {
        HotbarItem.CHECKPOINT_TELEPORTER -> ItemStack(Material.LIGHT_BLUE_DYE)
            .named(player.tr("§bチェックポイントにテレポートする §7(最新 @ 左 / 最終 @ 右)", "§bTeleport to Checkpoint §7(Latest @ L / Last @ R)"))
            .glowing(user.currentCheckArea != null)
        HotbarItem.CHECKPOINT_LIST -> ItemStack(Material.CYAN_DYE)
            .named(player.tr("§bチェックポイント一覧を開く §7(最新 @ 左 / 最終 @ 右)", "§bOpen Checkpoint List §7(Latest @ L / Last @ R)"))
        HotbarItem.COURSE_LIST -> ItemStack(Material.HEART_OF_THE_SEA)
            .named(player.tr("§bアスレチック一覧を開く", "§bOpen Parkour List"))
        HotbarItem.HIDE_MODE -> ItemStack(if (user.hideMode) Material.GLASS else Material.BEACON)
            .named(if (user.hideMode) player.tr("§bプレイヤーを表示する", "§bShow Players") else player.tr("§bプレイヤーを非表示にする", "§bHide Players"))
        HotbarItem.PROFILE -> ItemStack(Material.PLAYER_HEAD).apply {
            editMeta(SkullMeta::class.java) { it.owningPlayer = player }
        }.named(player.tr("§bプロフィールを開く", "§bOpen My Profile"))
    }.apply { editMeta { it.persistentDataContainer.set(key, PersistentDataType.STRING, item.name) } }

    fun typeOf(stack: ItemStack?): HotbarItem? {
        if (stack == null || stack.isEmpty) return null
        val name = stack.persistentDataContainer.get(key, PersistentDataType.STRING) ?: return null
        return runCatching { HotbarItem.valueOf(name) }.getOrNull()
    }

    fun giveAll(player: Player) {
        val user = plugin.users[player]
        HotbarItem.entries.forEach { player.inventory.setItem(it.slot, build(it, player, user)) }
    }

    fun update(player: Player, item: HotbarItem) {
        if (!plugin.isPlayer(player)) return
        player.inventory.setItem(item.slot, build(item, player, plugin.users[player]))
    }
}

/** A hat (player head) that can be bought with coins. */
class Hat(val id: Int, val value: Int, val name: String, private val texture: String) {
    fun item(): ItemStack = ItemStack(Material.PLAYER_HEAD).apply {
        editMeta(SkullMeta::class.java) { meta ->
            val profile = Bukkit.createProfile(UUID.nameUUIDFromBytes("parkour-hat:$id".toByteArray()), null)
            profile.setProperty(ProfileProperty("textures", texture))
            meta.playerProfile = profile
        }
    }

    companion object {
        /** Reads `hats.yml` bundled in the jar. */
        fun loadAll(plugin: ParkourGame): List<Hat> {
            val stream = plugin.getResource("hats.yml") ?: return emptyList()
            val yaml = InputStreamReader(stream, Charsets.UTF_8).use { YamlConfiguration.loadConfiguration(it) }
            return yaml.getMapList("hats").mapNotNull { m ->
                val id = (m["id"] as? Number)?.toInt() ?: return@mapNotNull null
                Hat(id, (m["value"] as? Number)?.toInt() ?: 0, m["name"]?.toString() ?: "?", m["texture"]?.toString() ?: return@mapNotNull null)
            }
        }
    }
}
