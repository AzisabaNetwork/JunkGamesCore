package net.azisaba.jg.core.hub

import net.azisaba.jg.JunkGames
import net.azisaba.jg.api.runtime.Values
import net.azisaba.jg.core.Core
import net.azisaba.jg.core.provider.paper.VoidGenerator
import net.azisaba.jg.core.session.Sessions
import net.azisaba.jg.sdk.GuidePage
import net.azisaba.jg.sdk.IJunkGame
import net.azisaba.jg.sdk.JunkGamesSdk
import net.azisaba.jg.sdk.Leaderboard
import net.azisaba.jg.sdk.SessionGame
import net.azisaba.jg.sdk.SessionResult
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Bukkit
import org.bukkit.GameRules
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.WorldCreator
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemFlag
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The hub of JunkGames (restored from JunkGamesCore 0.x): lobby world and spawn, registry of SDK
 * games (plugins extending `JunkGame`) with world partitioning, and the game selection screen,
 * which lists SDK games and block-made games together.
 */
class Hub(private val plugin: Plugin) : JunkGamesSdk {
    lateinit var core: Core
    private val games = CopyOnWriteArrayList<IJunkGame>()
    private lateinit var lobbyWorld: World
    private lateinit var spawn: Location

    // ---------------------------------------------------------------- lobby

    /** The generated lobby, or null on servers with their own one. */
    var plaza: Plaza? = null
        private set
    val skins by lazy { Skins(plugin) }
    val menu = HubMenu(this)
    val parties = Parties(this)
    val sessions = Sessions(this)
    val leaderboards = CopyOnWriteArrayList<Leaderboard>()

    /** Loads (or creates) the lobby world and spawn. Main thread, on enable. */
    fun setupLobby() {
        val c = plugin.config
        val name = c.getString("lobby.world").takeUnless { it.isNullOrBlank() } ?: "lobby"
        var created = false
        val world = Bukkit.getWorld(name) ?: if (c.getBoolean("lobby.create-if-missing", true)) {
            created = true
            WorldCreator(name).generator(VoidGenerator()).createWorld()?.also { w ->
                w.setGameRule(GameRules.ADVANCE_TIME, false)
                w.setGameRule(GameRules.ADVANCE_WEATHER, false)
                w.time = 6000
            }
        } else null
        lobbyWorld = world ?: Bukkit.getWorlds().first().also { plugin.logger.warning("ロビーワールド $name がないため ${it.name} を使います") }
        // `spawn:` is the key of the old config.yml; `lobby:` the new one
        val s = c.getConfigurationSection("lobby")?.takeIf { it.contains("x") } ?: c.getConfigurationSection("spawn")
        spawn = if (s != null) {
            Location(lobbyWorld, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"), s.getDouble("yaw").toFloat(), s.getDouble("pitch").toFloat())
        } else lobbyWorld.spawnLocation
        if (created) {
            // a void lobby: give the spawn something to stand on
            val b = spawn.block.getRelative(0, -1, 0)
            for (dx in -3..3) for (dz in -3..3) {
                val t = b.getRelative(dx, 0, dz)
                if (t.type.isAir) t.type = Material.SMOOTH_STONE
            }
        }
        plaza = Plaza.prepare(this, spawn, c.getString("lobby.plaza", "auto")!!)
        JunkGames.lobby = lobbyWorld
        JunkGames.spawn = spawn
    }

    override fun getLobby(): World = lobbyWorld

    override fun getSpawn(): Location = spawn.clone()

    // ---------------------------------------------------------------- SDK games

    /** The connect commands registered for each game (`/<game>` and `/junkgames:<game>`). */
    private val connectCommands = ConcurrentHashMap<IJunkGame, JunkGameConnectCommand>()

    /**
     * Registers a game and, as in 0.x, its connect command `/<game>` (also `/junkgames:<game>`).
     * Called from `JunkGame`'s constructor, i.e. while plugins are loading.
     */
    override fun register(game: IJunkGame) {
        if (games.any { it === game }) return
        games += game
        val command = JunkGameConnectCommand(game, this)
        connectCommands[game] = command
        Bukkit.getCommandMap().register(game.getName(), COMMAND_PREFIX, command)
    }

    override fun unregister(game: IJunkGame) {
        games.removeIf { it === game }
        val command = connectCommands.remove(game) ?: return
        val map = Bukkit.getCommandMap()
        command.unregister(map)
        // the map's iterator does not support removal
        map.knownCommands.filterValues { it === command }.keys.toList().forEach { map.knownCommands.remove(it) }
    }

    override fun getJunkGame(world: World): IJunkGame? = games.firstOrNull { it.contains(world) }

    override fun getJunkGame(player: Player): IJunkGame? = getJunkGame(player.world)

    /** Sorted when read: Kotlin subclasses' `priority` is not initialized yet while registering. */
    override fun getJunkGames(): List<IJunkGame> = games.sortedBy { it.priority }

    override fun openMenu(player: Player) {
        if (plugin.config.getString("menu", "dialog") == "chest") JunkGamesMenu(this, player) else menu.home(player)
    }

    override fun addLeaderboard(board: Leaderboard) {
        leaderboards.removeIf { it.id == board.id }
        leaderboards += board
    }

    override fun openGuide(player: Player, game: IJunkGame) {
        entries().firstOrNull { it.id == game.getName() }?.let { menu.guide(player, it, 0) }
    }

    override fun isReadingGuide(player: Player): Boolean = menu.isReading(player)

    override fun closeGuide(player: Player) = menu.dismiss(player)

    private val seenGuides by lazy { NamespacedKey(plugin, "seen_guides") }

    private fun seen(p: Player): List<String> = p.persistentDataContainer.get(seenGuides, PersistentDataType.LIST.strings()).orEmpty()

    /** The guide of the game [id] does not come up by itself any more. */
    fun markSeen(p: Player, id: String) {
        val seen = seen(p)
        if (id !in seen) p.persistentDataContainer.set(seenGuides, PersistentDataType.LIST.strings(), seen + id)
    }

    /** The first visit to a game starts with its guide. */
    fun introduce(player: Player, game: Entry) {
        if (game.guide.isEmpty() || !plugin.config.getBoolean("guide-on-first-join", true)) return
        if (game.id in seen(player)) return
        // not before the player has arrived in the world of the game
        player.scheduler.runDelayed(plugin, {
            if (!game.isPlaying(player)) return@runDelayed
            markSeen(player, game.id)
            menu.guide(player, game, 0)
        }, null, 15)
    }

    /** Those who have loaded the pack. */
    val dressed: MutableSet<java.util.UUID> = ConcurrentHashMap.newKeySet()

    override fun hasResourcePack(player: Player): Boolean = player.uniqueId in dressed

    /** Runs [task] where state shared by all worlds may be changed. */
    fun global(task: () -> Unit) = core.capabilities.execution.runGlobal(core.plugin, task)

    /** Whether [player] is in the middle of a game and must not be pulled out of it. */
    fun isBusy(player: Player): Boolean = isInGame(player) || sessions.of(player) != null

    fun isInGame(player: Player): Boolean =
        core.instances.byPlayer(player.uniqueId) != null || getJunkGame(player)?.isPlayer(player) == true

    override fun connect(player: Player, game: IJunkGame) {
        if (game.isPlayer(player)) {
            player.sendMessage(Component.text("あなたは既に ${game.getName()} に接続しています", NamedTextColor.RED))
            return
        }
        game.onJunkGameCommand(player)
        entries().firstOrNull { it.id == game.getName() }?.let { introduce(player, it) }
        parties.follow(player) { connect(it, game) }
    }

    // ---------------------------------------------------------------- selection screen entries

    /** One game in the selection screen, either an SDK game or a block-made game. */
    class Entry(
        val id: String,
        val priority: Int,
        val stack: ItemStack,
        val favicon: Material,
        category: String,
        val name: Component,
        val waiting: () -> Int,
        val guide: List<GuidePage>,
        /** The details page. */
        val about: (Player) -> List<Component>,
        val isPlaying: (Player) -> Boolean,
        val playerCount: () -> Int,
        /** Null for games that have no matches of their own. */
        val session: SessionStart?,
        val connect: (Player) -> Unit,
    ) {
        /** A game can be in several categories, separated by spaces. */
        val categories: List<String> = category.split(' ').filter { it.isNotBlank() }.ifEmpty { listOf("その他") }
    }

    /**
     * How a session starts a match; see [SessionGame].
     * @property inside whether a player is still at the match, be it as a spectator. Null when some are sent back
     *   before the end.
     */
    class SessionStart(val players: IntRange, val inside: ((Player) -> Boolean)?, val start: (List<Player>, (SessionResult) -> Unit) -> Boolean)

    /** Games by category, in the order of the selection screen. */
    fun entriesByCategory(): Map<String, List<Entry>> {
        val all = entries()
        return all.flatMap { it.categories }.distinct().associateWith { c -> all.filter { c in it.categories } }
    }

    fun entries(): List<Entry> {
        val out = ArrayList<Entry>()
        for (g in games) {
            if ((g as? Plugin)?.isEnabled == false) continue
            // like 0.x, the screen runs the game's connect command (so other plugins can hook it)
            out += Entry(
                g.getName(), g.priority, g.stack, g.favicon, g.category, g.displayName, { g.waitingPlayers }, g.guide, { p -> g.lore + g.about(p) },
                { g.isPlayer(it) }, { g.players.size }, (g as? SessionGame)?.let { SessionStart(it.sessionPlayers, { p -> g.contains(p.world) }, it::startSession) },
            ) { p ->
                p.performCommand("$COMMAND_PREFIX:${g.getName().lowercase()}")
            }
        }
        for (lg in core.definitions.games()) {
            val c = lg.compiled ?: continue
            if (!lg.playable || core.definitions.compatibleMaps(c).isEmpty()) continue
            val m = c.definition.meta
            val favicon = Values.parseMaterial(m.favicon)?.takeIf { it.isItem } ?: Material.PAPER
            val mm = MiniMessage.miniMessage()
            val stack = ItemStack(favicon).apply {
                editMeta { meta ->
                    meta.displayName(Component.text(m.displayName, NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false))
                    meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS)
                    val lines = ArrayList<Component>()
                    lines += Component.text(m.category.ifBlank { "ミニゲーム" }, NamedTextColor.DARK_GRAY)
                    lines += Component.empty()
                    if (m.description.isNotBlank()) lines += Component.text(m.description, NamedTextColor.GRAY)
                    m.lore.forEach { lines += mm.deserialize(it) }
                    lines += Component.text("${m.minPlayers}〜${m.maxPlayers}人", NamedTextColor.GRAY)
                    meta.lore(lines.map { it.decoration(TextDecoration.ITALIC, false) })
                }
            }
            out += Entry(
                c.id, m.priority, stack, favicon, m.category.ifBlank { "ミニゲーム" }, Component.text(m.displayName, NamedTextColor.GREEN), { 0 }, emptyList(), { stack.lore().orEmpty().drop(2) },
                { p -> core.instances.byPlayer(p.uniqueId)?.compiled?.id == c.id },
                { core.instances.all().filter { it.compiled.id == c.id }.sumOf { it.players().size } },
                SessionStart(m.minPlayers..m.maxPlayers, null) { players, finished -> core.instances.startSession(players, c.id, finished) },
                { p ->
                    core.instances.join(p, c.id, null)
                    parties.follow(p) { core.instances.join(it, c.id, null) }
                },
            )
        }
        return out.sortedBy { it.priority }
    }

    companion object {
        /** Namespace of the connect commands, kept from 0.x (whose plugin was named JunkGames). */
        const val COMMAND_PREFIX = "junkgames"
    }
}

/**
 * `/<game>` / `/junkgames:<game>`: connects to an SDK game (0.x behaviour kept). This is the one
 * kind of command not declared in plugin.yml, because it exists once per installed game.
 */
class JunkGameConnectCommand(private val game: IJunkGame, private val hub: Hub) : Command(game.getName()) {
    init {
        description = "${game.getName()} に接続する"
        usage = "/${game.getName()}"
    }

    override fun execute(sender: CommandSender, label: String, args: Array<String>): Boolean {
        val player = sender as? Player ?: run {
            sender.sendMessage(Component.text("Please run this from within the game.", NamedTextColor.RED))
            return true
        }
        if (args.isNotEmpty()) {
            sender.sendMessage(Component.text("Correct syntax: /${game.getName()}", NamedTextColor.RED))
            return true
        }
        hub.connect(player, game) // "already connected" check included
        return true
    }

    override fun tabComplete(sender: CommandSender, alias: String, args: Array<String>): List<String> = emptyList()
}
