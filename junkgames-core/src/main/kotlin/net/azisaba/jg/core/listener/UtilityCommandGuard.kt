package net.azisaba.jg.core.listener

import net.azisaba.jg.core.Core
import net.azisaba.jg.core.hub.Hub
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.command.PluginIdentifiableCommand
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerCommandPreprocessEvent
import org.bukkit.event.server.PluginEnableEvent
import org.bukkit.plugin.Plugin

/**
 * Keeps utility plugins such as EssentialsX out of the games: their commands (`/home`, `/fly`, `/heal` …) do not
 * work in there, their teleports lead neither in nor out, and god mode and flying end at the door.
 * Everywhere else they work as usual. EssentialsX is optional and only reached by reflection.
 */
class UtilityCommandGuard(private val core: Core, private val hub: Hub) : Listener {
    private val blocked: Set<String> =
        (if (core.plugin.config.isSet(KEY)) core.plugin.config.getStringList(KEY) else listOf(ESSENTIALS)).map { it.lowercase() }.toSet()

    init {
        Bukkit.getPluginManager().getPlugin(ESSENTIALS)?.takeIf { it.isEnabled }?.let { hookTeleports(it) }
    }

    @EventHandler
    fun onEnable(e: PluginEnableEvent) {
        if (e.plugin.name != ESSENTIALS) return
        hookTeleports(e.plugin)
        // matches start and respawn by teleport: nobody could be hit for that long
        for (key in listOf("teleport-invulnerability", "login-attack-delay")) {
            val seconds = YamlConfiguration.loadConfiguration(e.plugin.dataFolder.resolve("config.yml")).getInt(key)
            if (seconds > 0) core.plugin.logger.warning("Essentials の $key が $seconds 秒になっています。試合の開始や復活のあと攻撃が効かなくなるので、0 にしてください")
        }
    }

    private fun isGame(world: World?) = world != null && (hub.getJunkGame(world) != null || core.instances.byWorld(world) != null)
    private fun mayAnything(p: Player) = p.hasPermission("junkgames.bypass.commands")

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onCommand(e: PlayerCommandPreprocessEvent) {
        val p = e.player
        if (!isGame(p.world) || mayAnything(p)) return
        val label = e.message.removePrefix("/").substringBefore(' ').lowercase()
        val command = Bukkit.getCommandMap().getCommand(label) ?: return
        val owner = (command as? PluginIdentifiableCommand)?.plugin?.name?.lowercase() ?: return
        if (owner !in blocked) return
        val allowed = core.settings.allowedCommandsInGame
        if (label.substringAfter(':') in allowed || command.name.lowercase() in allowed) return
        e.isCancelled = true
        p.sendRichMessage("<red>ゲーム中はこのコマンドを使えません。<gray>/leave で退出できます")
    }

    /** `/tpa`, `/back`, `/home` … into a game, or taking a player out of one. */
    private fun hookTeleports(essentials: Plugin) {
        if (ESSENTIALS.lowercase() !in blocked) return
        runCatching {
            val type = Class.forName("net.ess3.api.events.teleport.PreTeleportEvent", true, essentials.javaClass.classLoader).asSubclass(Event::class.java)
            val teleportee = type.getMethod("getTeleportee")
            val player = teleportee.returnType.getMethod("getBase")
            val target = type.getMethod("getTarget")
            val location = target.returnType.getMethod("getLocation")
            Bukkit.getPluginManager().registerEvent(type, this, EventPriority.LOW, { _, e ->
                if (type.isInstance(e)) {
                    val p = player.invoke(teleportee.invoke(e)) as Player
                    val to = target.invoke(e)?.let { location.invoke(it) as Location? }
                    if (!mayAnything(p) && (isGame(p.world) || isGame(to?.world))) {
                        (e as Cancellable).isCancelled = true
                        p.sendRichMessage("<red>ゲームの中と外の間は、このコマンドで移動できません")
                    }
                }
            }, core.plugin, true)
        }.onFailure { core.plugin.logger.warning("Essentials のテレポートを制限できませんでした: $it") }
    }

    /** First of all listeners: a game may allow flying again. */
    @EventHandler(priority = EventPriority.LOWEST)
    fun onChangedWorld(e: PlayerChangedWorldEvent) {
        val p = e.player
        if (!isGame(p.world)) return
        if (p.allowFlight && !mayAnything(p) && (p.gameMode == GameMode.SURVIVAL || p.gameMode == GameMode.ADVENTURE)) p.allowFlight = false
        val essentials = Bukkit.getPluginManager().getPlugin(ESSENTIALS)?.takeIf { it.isEnabled } ?: return
        runCatching {
            val user = essentials.javaClass.getMethod("getUser", Player::class.java).invoke(essentials, e.player) ?: return
            if (user.javaClass.getMethod("isGodModeEnabledRaw").invoke(user) != true) return
            user.javaClass.getMethod("setGodModeEnabled", Boolean::class.java).invoke(user, false)
            e.player.sendRichMessage("<gray>ゲームに入ったので、無敵モードを解除しました")
        }.onFailure { core.plugin.logger.warning("Essentials の無敵モードを解除できませんでした: $it") }
    }

    private companion object {
        const val KEY = "blocked-plugins-in-game"
        const val ESSENTIALS = "Essentials"
    }
}
