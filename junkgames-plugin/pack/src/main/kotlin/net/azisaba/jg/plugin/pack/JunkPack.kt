package net.azisaba.jg.plugin.pack

import com.sun.net.httpserver.HttpServer
import net.azisaba.jg.sdk.ResourcePack
import net.kyori.adventure.resource.ResourcePackInfo
import net.kyori.adventure.resource.ResourcePackRequest
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.server.ServerLoadEvent
import org.bukkit.plugin.java.JavaPlugin
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.logging.Level

/**
 * Whatever a plugin depending on JunkGamesCore has under `assets/` in its jar is part of the pack; there is nothing
 * to register. Packs written by model plugins are taken in as well.
 */
class JunkPack : JavaPlugin(), Listener {
    @Volatile
    private var pack: PackFile? = null
    private var http: HttpServer? = null
    private val threads = Executors.newFixedThreadPool(4) { Thread(it, "JunkPack-HTTP").apply { isDaemon = true } }
    private var stamps: Map<Path, Long> = emptyMap()

    private val url: String get() = (System.getenv("JUNKPACK_PUBLIC_URL")?.takeIf { it.isNotBlank() } ?: config.getString("public-url").orEmpty()).trim()

    override fun onEnable() {
        saveDefaultConfig()
        server.pluginManager.registerEvents(this, this)
        http = HttpServer.create(InetSocketAddress(config.getInt("port", 8085)), 0).apply {
            executor = threads
            createContext("/") { exchange ->
                exchange.use {
                    val bytes = pack?.bytes
                    if (bytes == null) return@createContext it.sendResponseHeaders(503, -1)
                    it.responseHeaders.add("Content-Type", "application/zip")
                    val head = it.requestMethod == "HEAD"
                    it.sendResponseHeaders(200, if (head) -1 else bytes.size.toLong())
                    if (!head) it.responseBody.write(bytes)
                }
            }
            start()
        }
        if (url.isEmpty()) logger.warning("public-url が空なので、リソースパックを配りません")
    }

    override fun onDisable() {
        http?.stop(0)
        threads.shutdownNow()
    }

    /** All plugins are there now. Model plugins may still be writing their packs: look again a little later. */
    @EventHandler
    fun onLoad(e: ServerLoadEvent) {
        rebuild()
        for (seconds in listOf(15L, 60L)) server.scheduler.runTaskLater(this, Runnable { if (zips().associateWith { stamp(it) } != stamps) rebuild() }, seconds * 20)
    }

    private fun zips(): List<Path> = config.getStringList("include-zips").map { server.pluginsFolder.toPath().resolve(it) }.filter { Files.isRegularFile(it) }
    private fun stamp(file: Path) = Files.getLastModifiedTime(file).toMillis()

    /** Sends the pack again to everyone when it has changed. */
    private fun rebuild(done: (String) -> Unit = {}) {
        val plugins = server.pluginManager.plugins.filter { it.isEnabled && ("JunkGamesCore" in it.pluginMeta.pluginDependencies || it.name == "JunkGamesCore") }
        val zips = zips()
        stamps = zips.associateWith { stamp(it) }
        server.scheduler.runTaskAsynchronously(this, Runnable {
            val built = try {
                PackFile.build {
                    zips.forEach { includeZip(it, "assets", "assets") }
                    plugins.forEach { includeJavaResources(it::class) }
                }
            } catch (e: Exception) {
                logger.log(Level.SEVERE, "リソースパックを作れませんでした", e)
                return@Runnable done("<red>リソースパックを作れませんでした。ログを見てください")
            }
            val changed = built.sha1 != pack?.sha1
            pack = built
            logger.info("リソースパックを作りました (${built.bytes.size / 1024} KB, ${built.sha1.take(8)})")
            if (isEnabled) server.scheduler.runTask(this, Runnable {
                if (changed) server.onlinePlayers.forEach { send(it) }
                done(if (changed) "<green>作り直して、送り直しました" else "<gray>変更はありませんでした")
            })
        })
    }

    private fun send(p: Player) {
        val built = pack ?: return
        if (url.isEmpty()) return
        // the hash keeps caches in between from serving an old one
        val address = url + (if (URI.create(url).rawQuery == null) "?" else "&") + "sha1=" + built.sha1
        p.sendResourcePacks(
            ResourcePackRequest.resourcePackRequest()
                .packs(ResourcePackInfo.resourcePackInfo(ResourcePack.ID, URI.create(address), built.sha1))
                .replace(false)
                .required(config.getBoolean("required", false))
                .prompt(MiniMessage.miniMessage().deserialize(config.getString("prompt").orEmpty()))
                .build(),
        )
    }

    @EventHandler
    fun onJoin(e: PlayerJoinEvent) = send(e.player)

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        if (args.firstOrNull() != "reload") return false
        reloadConfig()
        rebuild { sender.sendRichMessage(it) }
        return true
    }
}
