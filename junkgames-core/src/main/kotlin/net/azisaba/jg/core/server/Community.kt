package net.azisaba.jg.core.server

import io.papermc.paper.event.player.AsyncChatEvent
import net.azisaba.jg.core.command.SimpleCommand
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.TextReplacementConfig
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.FireworkEffect
import org.bukkit.command.CommandSender
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Firework
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.regex.Pattern

private val mm = MiniMessage.miniMessage()

/** A small YAML file in the plugin folder, written off the main thread. */
internal class DataFile(private val file: File, private val io: Executor) {
    fun load(): YamlConfiguration = YamlConfiguration.loadConfiguration(file)

    fun save(snapshot: Map<String, Any>) {
        io.execute {
            val yml = YamlConfiguration()
            snapshot.forEach { (k, v) -> yml.set(k, v) }
            yml.save(file)
        }
    }
}

// ---------------------------------------------------------------- /help, /wiki

/** `/help [section]`: shows the lines under `help.<section>` in config.yml (MiniMessage). */
class HelpCommand(private val plugin: JavaPlugin) : SimpleCommand() {
    private fun sections(): Set<String> = plugin.config.getConfigurationSection("help")?.getKeys(false).orEmpty()

    override fun execute(sender: CommandSender, args: Array<String>) {
        val name = args.firstOrNull() ?: "menu"
        val section = sections().firstOrNull { it.equals(name, true) }
            ?: return sender.sendMessage(mm.deserialize("<red>そのヘルプはありません。<gray>/help で一覧を表示します。"))
        plugin.config.getStringList("help.$section").forEach { sender.sendMessage(mm.deserialize(it)) }
    }

    override fun suggest(sender: CommandSender, args: Array<String>): List<String> =
        if (args.size == 1) sections().toList() else emptyList()
}

/** `/wiki`: clickable links from `links.wiki` (name → URL). */
class WikiCommand(private val plugin: JavaPlugin) : SimpleCommand() {
    override fun execute(sender: CommandSender, args: Array<String>) {
        val links = plugin.config.getConfigurationSection("links.wiki")
        if (links == null || links.getKeys(false).isEmpty()) return sender.sendMessage(mm.deserialize("<gray>Wiki はまだ設定されていません。"))
        for (name in links.getKeys(false)) sender.sendMessage(link(name, links.getString(name).orEmpty()))
    }
}

private fun link(name: String, url: String): Component =
    mm.deserialize("<dark_aqua><name>: </dark_aqua><white><u><url>", Placeholder.unparsed("name", name), Placeholder.unparsed("url", url))
        .clickEvent(ClickEvent.openUrl(url))

// ---------------------------------------------------------------- NG words

/**
 * Personal NG words: each player lists words they don't want to see, and chat shown to them has
 * those words masked with `*`. Only what that player sees changes; nobody else is affected.
 */
class NgWords(private val plugin: JavaPlugin, io: Executor) : Listener {
    private val file = DataFile(File(plugin.dataFolder, "ngwords.yml"), io)
    private val words = ConcurrentHashMap<UUID, Set<String>>()

    init {
        val yml = file.load()
        for (key in yml.getKeys(false)) {
            val id = runCatching { UUID.fromString(key) }.getOrNull() ?: continue
            words[id] = yml.getStringList(key).toSet()
        }
    }

    fun get(id: UUID): Set<String> = words[id].orEmpty()

    /** Returns false when the list is full. */
    fun add(id: UUID, word: String): Boolean {
        val max = plugin.config.getInt("ngword.max-words", 100)
        var added = false
        words.compute(id) { _, old ->
            val set = old.orEmpty()
            if (set.size >= max) set else (set + word).also { added = true }
        }
        if (added) save()
        return added
    }

    fun remove(id: UUID, word: String): Boolean {
        var removed = false
        words.computeIfPresent(id) { _, old -> (old - word).also { removed = it.size != old.size }.ifEmpty { null } }
        if (removed) save()
        return removed
    }

    fun clear(id: UUID) {
        if (words.remove(id) != null) save()
    }

    private fun save() = file.save(words.entries.associate { (k, v) -> k.toString() to v.toList() })

    /** Runs after the chat routing ([net.azisaba.jg.core.hub.HubListener]) has set its renderer. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onChat(e: AsyncChatEvent) {
        val inner = e.renderer()
        e.renderer { source, name, message, viewer ->
            val rendered = inner.render(source, name, message, viewer)
            val list = (viewer as? Player)?.let { get(it.uniqueId) }.orEmpty()
            if (list.isEmpty()) rendered else mask(rendered, list)
        }
    }

    companion object {
        fun mask(component: Component, words: Set<String>): Component {
            var c = component
            for (word in words) {
                if (word.isEmpty()) continue
                val config = TextReplacementConfig.builder()
                    .match(Pattern.compile(Pattern.quote(word), Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))
                    .replacement { b: TextComponent.Builder -> b.content("*".repeat(b.content().length)) }
                    .build()
                c = c.replaceText(config)
            }
            return c
        }
    }
}

/** `/ngword <add|remove|clear|list> [word]` */
class NgWordCommand(private val plugin: JavaPlugin, private val ng: NgWords) : SimpleCommand() {
    override fun execute(sender: CommandSender, args: Array<String>) {
        val p = sender as? Player ?: return sender.sendMessage("Please run this from within the game.")
        val word = args.drop(1).joinToString(" ").trim()
        val maxLength = plugin.config.getInt("ngword.max-length", 32)
        when (args.firstOrNull()?.lowercase()) {
            "add" -> when {
                word.isEmpty() -> p.sendMessage(mm.deserialize("<red>/ngword add <ワード>"))
                word.length > maxLength -> p.sendMessage(mm.deserialize("<red>NGワードは${maxLength}文字までです。"))
                !ng.add(p.uniqueId, word) -> p.sendMessage(mm.deserialize("<red>NGワードはこれ以上登録できません。"))
                else -> p.sendMessage(mm.deserialize("<green>NGワードを追加しました: <white><w>", Placeholder.unparsed("w", word)))
            }
            "remove" -> when {
                word.isEmpty() -> p.sendMessage(mm.deserialize("<red>/ngword remove <ワード>"))
                ng.remove(p.uniqueId, word) -> p.sendMessage(mm.deserialize("<green>NGワードを削除しました: <white><w>", Placeholder.unparsed("w", word)))
                else -> p.sendMessage(mm.deserialize("<red>そのワードは登録されていません。"))
            }
            "clear" -> {
                ng.clear(p.uniqueId)
                p.sendMessage(mm.deserialize("<green>NGワードをすべて削除しました。"))
            }
            "list" -> {
                val list = ng.get(p.uniqueId)
                if (list.isEmpty()) return p.sendMessage(mm.deserialize("<gray>NGワードは登録されていません。"))
                p.sendMessage(mm.deserialize("<green>NGワード（${list.size}件）:"))
                list.sorted().forEach { p.sendMessage(Component.text(" - $it", NamedTextColor.RED)) }
            }
            else -> p.sendMessage(mm.deserialize("<red>/ngword <add|remove|clear|list> [ワード]"))
        }
    }

    override fun suggest(sender: CommandSender, args: Array<String>): List<String> = when {
        args.size == 1 -> listOf("add", "remove", "clear", "list")
        args.size == 2 && args[0].equals("remove", true) && sender is Player -> ng.get(sender.uniqueId).toList()
        else -> emptyList()
    }
}

// ---------------------------------------------------------------- vote

/**
 * Server list votes. `/vote` shows the vote sites; when NuVotifier is installed, each vote is
 * thanked and rewarded (players who were offline get theirs on their next join). Rewards are
 * listed under `vote.rewards`; every vote also adds a vote point (shown by `/vote`).
 */
class Votes(private val plugin: JavaPlugin, io: Executor) : Listener {
    private val file = DataFile(File(plugin.dataFolder, "votes.yml"), io)
    private val points = ConcurrentHashMap<String, Int>()   // uuid → total votes
    private val pending = ConcurrentHashMap<String, Int>()  // lowercase name → votes not yet rewarded

    init {
        val yml = file.load()
        yml.getConfigurationSection("points")?.let { s -> s.getKeys(false).forEach { points[it] = s.getInt(it) } }
        yml.getConfigurationSection("pending")?.let { s -> s.getKeys(false).forEach { pending[it] = s.getInt(it) } }
    }

    fun points(id: UUID): Int = points[id.toString()] ?: 0

    private fun save() {
        val snapshot = HashMap<String, Any>()
        points.forEach { (k, v) -> snapshot["points.$k"] = v }
        pending.forEach { (k, v) -> snapshot["pending.$k"] = v }
        file.save(snapshot)
    }

    /** Hooks into NuVotifier's VotifierEvent when that plugin is present (no compile-time dependency). */
    fun hookVotifier() {
        val votifier = Bukkit.getPluginManager().getPlugin("Votifier") ?: return
        val type = runCatching {
            @Suppress("UNCHECKED_CAST")
            Class.forName("com.vexsoftware.votifier.model.VotifierEvent", true, votifier.javaClass.classLoader) as Class<out Event>
        }.getOrElse {
            plugin.logger.warning("Votifier が見つかりましたが、VotifierEvent を読み込めませんでした")
            return
        }
        Bukkit.getPluginManager().registerEvent(type, this, EventPriority.NORMAL, { _, event ->
            if (!type.isInstance(event)) return@registerEvent
            val vote = event.javaClass.getMethod("getVote").invoke(event)
            val name = vote.javaClass.getMethod("getUsername").invoke(vote) as? String ?: return@registerEvent
            val service = vote.javaClass.getMethod("getServiceName").invoke(vote) as? String ?: "?"
            Bukkit.getGlobalRegionScheduler().run(plugin) { onVote(name, service) }
        }, plugin)
        plugin.logger.info("Votifier と連携しました")
    }

    /** A vote arrived (also `/debugvote`). */
    fun onVote(name: String, service: String) {
        if (name.isBlank()) return
        Bukkit.broadcast(
            mm.deserialize(
                "<gold>[<yellow>投票</yellow>]</gold> <red><name></red><green> さんが <service> で投票しました！ <gray>/vote",
                Placeholder.unparsed("name", name), Placeholder.unparsed("service", service),
            ),
        )
        plugin.logger.info("投票: $name ($service)")
        val player = Bukkit.getPlayerExact(name)
        if (player == null) {
            pending.merge(name.lowercase(), 1, Int::plus)
            save()
            return
        }
        player.scheduler.run(plugin, { reward(player, 1) }, null)
    }

    @EventHandler
    fun onJoin(e: PlayerJoinEvent) {
        val p = e.player
        p.scheduler.runDelayed(plugin, {
            val count = pending.remove(p.name.lowercase()) ?: return@runDelayed
            save()
            reward(p, count)
        }, null, 20L * 5)
    }

    /** Runs on the player's thread. */
    private fun reward(p: Player, count: Int) {
        if (!p.isOnline) {
            pending.merge(p.name.lowercase(), count, Int::plus)
            save()
            return
        }
        val total = points.merge(p.uniqueId.toString(), count, Int::plus) ?: count
        save()
        repeat(count) {
            for (r in plugin.config.getMapList("vote.rewards")) {
                when (r["type"]?.toString()?.lowercase()) {
                    "command" -> {
                        val cmd = r["command"]?.toString()?.removePrefix("/")?.replace("<player>", p.name) ?: continue
                        Bukkit.getGlobalRegionScheduler().run(plugin) { Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd) }
                    }
                    "message" -> p.sendMessage(mm.deserialize(r["text"]?.toString().orEmpty()))
                    "firework" -> launchFirework(p)
                }
            }
        }
        p.sendMessage(mm.deserialize("<green>投票ありがとうございます！ ${count}回分の報酬を受け取りました。<gray>（投票ポイント: $total）"))
    }

    private fun launchFirework(p: Player) {
        p.world.spawn(p.location, Firework::class.java) { fw ->
            fw.fireworkMeta = fw.fireworkMeta.apply {
                addEffect(FireworkEffect.builder().with(FireworkEffect.Type.BALL_LARGE).withColor(Color.AQUA, Color.LIME).withFade(Color.WHITE).build())
                power = 1
            }
            fw.addScoreboardTag("junkgames-vote")
        }
    }

    /** Vote fireworks are only for show. */
    @EventHandler(ignoreCancelled = true)
    fun onFireworkDamage(e: org.bukkit.event.entity.EntityDamageByEntityEvent) {
        if (e.damager is Firework && "junkgames-vote" in e.damager.scoreboardTags) e.isCancelled = true
    }
}

/** `/vote`: the vote sites (`vote.sites`, name → URL) and the player's vote points. */
class VoteCommand(private val plugin: JavaPlugin, private val votes: Votes) : SimpleCommand() {
    override fun execute(sender: CommandSender, args: Array<String>) {
        val sites = plugin.config.getConfigurationSection("vote.sites")
        if (sites == null || sites.getKeys(false).isEmpty()) {
            sender.sendMessage(mm.deserialize("<gray>投票サイトはまだ設定されていません。"))
        } else {
            sender.sendMessage(mm.deserialize("<green>投票にご協力ください！ クリックでサイトを開きます。"))
            for (name in sites.getKeys(false)) sender.sendMessage(link(name, sites.getString(name).orEmpty()))
        }
        if (sender is Player) sender.sendMessage(mm.deserialize("<gray>あなたの投票ポイント: <yellow>${votes.points(sender.uniqueId)}"))
    }
}

/** `/debugvote <player> [service]`: behaves as if a vote arrived. */
class DebugVoteCommand(private val votes: Votes) : SimpleCommand() {
    override fun execute(sender: CommandSender, args: Array<String>) {
        val name = args.firstOrNull() ?: return sender.sendMessage(mm.deserialize("<red>/debugvote <プレイヤー> [サイト名]"))
        votes.onVote(name, args.getOrNull(1) ?: "debug")
    }

    override fun suggest(sender: CommandSender, args: Array<String>): List<String> =
        if (args.size == 1) Bukkit.getOnlinePlayers().map { it.name } else emptyList()
}

/** The Wiki and vote sites as buttons of the pause menu ("サーバーリンク"). */
class PauseMenuLinks(private val plugin: org.bukkit.plugin.Plugin) {
    private val added = ArrayList<org.bukkit.ServerLinks.ServerLink>()

    fun add() {
        for ((section, suffix) in listOf("links.wiki" to "", "vote.sites" to " で投票")) {
            val links = plugin.config.getConfigurationSection(section) ?: continue
            for (name in links.getKeys(false)) runCatching { added += org.bukkit.Bukkit.getServerLinks().addLink(Component.text(name + suffix), java.net.URI.create(links.getString(name).orEmpty())) }
                .onFailure { plugin.logger.warning("リンク $name の URL が正しくありません") }
        }
    }

    fun remove() = added.forEach { org.bukkit.Bukkit.getServerLinks().removeLink(it) }
}
