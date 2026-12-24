package net.azisaba.jg.core.hub

import com.destroystokyo.paper.profile.PlayerProfile
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Profiles with skins, for figures and heads: from the players themselves, or looked up once for those who are away. */
class Skins(private val plugin: Plugin) : Listener {
    private val known = ConcurrentHashMap<UUID, PlayerProfile>()
    private val asked = ConcurrentHashMap<UUID, Long>()

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(e: PlayerJoinEvent) = remember(e.player)

    private fun remember(p: Player) {
        p.playerProfile.takeIf { it.hasTextures() }?.let { known[p.uniqueId] = it }
    }

    /** Without the skin when it is not known yet; ask again later. */
    fun of(id: UUID, name: String): PlayerProfile {
        Bukkit.getPlayer(id)?.let { remember(it) }
        known[id]?.let { return it }
        val profile = Bukkit.createProfile(id, name)
        val now = System.currentTimeMillis()
        if (now - (asked[id] ?: 0) >= RETRY) {
            asked[id] = now
            // as an online mode server would: this one sits behind a proxy, and update() asks nobody then
            val found = profile.clone()
            Bukkit.getAsyncScheduler().runNow(plugin) {
                if (found.complete(true, true) && found.hasTextures()) known.putIfAbsent(id, found)
            }
        }
        return profile
    }

    private companion object {
        const val RETRY = 10 * 60_000L
    }
}
