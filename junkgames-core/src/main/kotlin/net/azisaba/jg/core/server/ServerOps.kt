package net.azisaba.jg.core.server

import com.sun.management.GarbageCollectionNotificationInfo
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import net.azisaba.jg.core.command.SimpleCommand
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.player.AsyncPlayerPreLoginEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.plugin.java.JavaPlugin
import java.lang.management.ManagementFactory
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.management.ListenerNotFoundException
import javax.management.Notification
import javax.management.NotificationEmitter
import javax.management.NotificationListener
import javax.management.openmbean.CompositeData

private val mm = MiniMessage.miniMessage()
private const val PREFIX = "<gold>[<light_purple>お知らせ</light_purple>]</gold> "

/**
 * Restart reservation: announces the time left, turns the whitelist on shortly before, kicks every
 * player (their matches end and their belongings are restored by the usual quit handling) and stops
 * the server. Uses the global region scheduler, so it works on Paper and Folia alike.
 */
class RestartScheduler(private val plugin: JavaPlugin) {
    private var task: ScheduledTask? = null
    private var remaining = -1
    private var whitelistWasOn = false
    private var whitelistChanged = false

    /** Seconds left, or null when no restart is scheduled. */
    val secondsLeft: Int? get() = remaining.takeIf { task != null }

    fun schedule(seconds: Int) {
        cancel(announce = false)
        remaining = seconds.coerceAtLeast(0)
        broadcast(remaining)
        task = Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, { tick() }, 20L, 20L)
    }

    fun cancel(announce: Boolean = true): Boolean {
        val t = task ?: return false
        t.cancel()
        task = null
        remaining = -1
        if (whitelistChanged) {
            Bukkit.setWhitelist(whitelistWasOn)
            whitelistChanged = false
        }
        if (announce) Bukkit.broadcast(mm.deserialize(PREFIX + "<green>再起動の予定は取り消されました。"))
        return true
    }

    private fun tick() {
        remaining--
        val whitelistAt = plugin.config.getInt("server.restart.whitelist-before-seconds", 120)
        if (remaining == whitelistAt && !whitelistChanged) {
            whitelistWasOn = Bukkit.hasWhitelist()
            whitelistChanged = true
            Bukkit.setWhitelist(true)
        }
        if (remaining in MILESTONES) broadcast(remaining)
        if (remaining > 0) return
        task?.cancel()
        task = null
        val message = mm.deserialize(plugin.config.getString("server.restart.kick-message", "サーバーを再起動します").orEmpty())
        for (p in Bukkit.getOnlinePlayers()) p.scheduler.run(plugin, { p.kick(message) }, null)
        Bukkit.getGlobalRegionScheduler().runDelayed(plugin, {
            if (whitelistChanged) Bukkit.setWhitelist(whitelistWasOn)
            Bukkit.shutdown()
        }, 60L)
    }

    private fun broadcast(seconds: Int) {
        val time = if (seconds >= 60 && seconds % 60 == 0) "<light_purple>${seconds / 60}分後</light_purple>" else "<red>${seconds}秒後</red>"
        Bukkit.broadcast(mm.deserialize(PREFIX + "<green>このサーバーは$time<green>に再起動されます。"))
    }

    companion object {
        private val MILESTONES: Set<Int> =
            (listOf(60, 55, 50, 45, 40, 35, 30, 25, 20, 15, 10, 5, 4, 3, 2, 1).map { it * 60 } + listOf(30, 10, 5, 4, 3, 2, 1)).toSet()

        /** `10` (minutes), `90s` (seconds). */
        fun parseSeconds(text: String): Int? =
            if (text.endsWith("s", true)) text.dropLast(1).toIntOrNull() else text.toIntOrNull()?.times(60)
    }
}

/**
 * Watches full garbage collections. When old-generation collections keep coming (memory is running
 * out), a restart is scheduled and players can vote with `/restartextend` to push it back once.
 * Off by default (`server.restart.gc-watchdog.enabled`).
 */
class GcWatchdog(private val plugin: JavaPlugin, private val restart: RestartScheduler) : NotificationListener {
    private var lastGc = 0L
    private var count = 0
    private val voters = HashSet<UUID>()

    @Volatile
    var triggered = false
        private set

    private fun cfg(key: String) = "server.restart.gc-watchdog.$key"

    fun register() {
        if (!plugin.config.getBoolean(cfg("enabled"), false)) return
        ManagementFactory.getGarbageCollectorMXBeans().forEach { (it as? NotificationEmitter)?.addNotificationListener(this, null, null) }
    }

    fun unregister() {
        ManagementFactory.getGarbageCollectorMXBeans().forEach {
            try {
                (it as? NotificationEmitter)?.removeNotificationListener(this)
            } catch (_: ListenerNotFoundException) {
            }
        }
    }

    override fun handleNotification(notification: Notification, handback: Any?) {
        if (notification.type != GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION) return
        val info = GarbageCollectionNotificationInfo.from(notification.userData as CompositeData)
        if (!info.gcAction.contains("major", true) && !info.gcName.contains("Old", true)) return
        plugin.logger.info("GC: ${info.gcName} (${info.gcCause})")
        onFullGc()
    }

    @Synchronized
    private fun onFullGc() {
        if (triggered) return
        val now = System.currentTimeMillis()
        val minutes = TimeUnit.MILLISECONDS.toMinutes(now - lastGc)
        lastGc = now
        if (minutes >= plugin.config.getInt(cfg("max-minutes-between"), 5)) {
            count = 0
            return
        }
        if (++count >= plugin.config.getInt(cfg("count"), 10)) Bukkit.getGlobalRegionScheduler().run(plugin) { trigger() }
    }

    /** Schedules the restart now (also `/schedulerestart gc`). */
    @Synchronized
    fun trigger() {
        if (triggered) return
        triggered = true
        restart.schedule(plugin.config.getInt(cfg("restart-after-seconds"), 600))
        val votes = plugin.config.getInt(cfg("extend-votes"), 5)
        Bukkit.broadcast(
            Component.text("再起動までの時間を延長するには、このメッセージをクリックしてください。", NamedTextColor.AQUA, TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.runCommand("/restartextend")),
        )
        Bukkit.broadcast(Component.text("${votes}人が上のメッセージをクリックすると、再起動が延期されます。", NamedTextColor.GREEN))
    }

    /** A vote to push the restart back; returns the message for the voter. */
    @Synchronized
    fun vote(player: Player): String {
        if (!triggered || restart.secondsLeft == null) return "<red>延長できる再起動はありません。"
        if (!voters.add(player.uniqueId)) return "<red>すでに投票済みです。"
        val needed = plugin.config.getInt(cfg("extend-votes"), 5)
        if (player.hasPermission("junkgames.restart.extend-immediately") || voters.size >= needed) {
            voters.clear()
            restart.schedule(plugin.config.getInt(cfg("extend-to-seconds"), 900))
        }
        return "<green>投票しました。"
    }
}

/**
 * Small server-wide safeguards: refuses logins for the first seconds after startup (plugins are still
 * getting ready), logs game mode changes, and resends the inventory after a menu closes (removes
 * items that the client still shows after a cancelled click).
 */
class ServerGuardListener(private val plugin: JavaPlugin) : Listener {
    private val enabledAt = System.nanoTime()

    @EventHandler
    fun onPreLogin(e: AsyncPlayerPreLoginEvent) {
        val guard = plugin.config.getLong("server.join-guard-seconds", 10)
        if (TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - enabledAt) < guard) {
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Component.text("サーバーの起動直後です。${guard}秒ほど待ってから接続してください。"))
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onGameModeChange(e: PlayerGameModeChangeEvent) {
        if (!plugin.config.getBoolean("server.log-gamemode-changes", true)) return
        plugin.logger.info("ゲームモード変更: ${e.player.name} ${e.player.gameMode.name} → ${e.newGameMode.name}")
    }

    @EventHandler
    fun onInventoryClose(e: InventoryCloseEvent) {
        val p = e.player as? Player ?: return
        p.scheduler.run(plugin, { if (p.isOnline) p.updateInventory() }, null)
    }
}

/** `/schedulerestart <minutes | <seconds>s | cancel | status | gc>` */
class ScheduleRestartCommand(private val restart: RestartScheduler, private val gc: GcWatchdog) : SimpleCommand() {
    override fun execute(sender: CommandSender, args: Array<String>) {
        val arg = args.firstOrNull() ?: return sender.sendMessage(mm.deserialize("<red>/schedulerestart <分 | 秒s | cancel | status | gc>"))
        when (arg.lowercase()) {
            "cancel" -> if (!restart.cancel()) sender.sendMessage(mm.deserialize("<red>再起動は予定されていません。"))
            "status" -> sender.sendMessage(mm.deserialize(restart.secondsLeft?.let { "<green>再起動まで ${it} 秒です。" } ?: "<gray>再起動は予定されていません。"))
            "gc" -> gc.trigger()
            else -> {
                val seconds = RestartScheduler.parseSeconds(arg) ?: return sender.sendMessage(mm.deserialize("<red>時間は分（例: 10）か秒（例: 90s）で指定してください。"))
                restart.schedule(seconds)
            }
        }
    }

    override fun suggest(sender: CommandSender, args: Array<String>): List<String> =
        if (args.size == 1) listOf("5", "10", "30", "60s", "cancel", "status", "gc") else emptyList()
}

/** `/restartextend`: a vote to push back a restart scheduled by the GC watchdog. */
class RestartExtendCommand(private val gc: GcWatchdog) : SimpleCommand() {
    override fun execute(sender: CommandSender, args: Array<String>) {
        val p = sender as? Player ?: return
        p.sendMessage(mm.deserialize(gc.vote(p)))
    }
}
