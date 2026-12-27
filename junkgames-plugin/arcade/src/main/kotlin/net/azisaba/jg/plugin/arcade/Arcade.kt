package net.azisaba.jg.plugin.arcade

import net.azisaba.jg.sdk.GuidePage
import net.azisaba.jg.sdk.IJunkGame
import net.azisaba.jg.sdk.IJunkGameCommand
import net.azisaba.jg.sdk.JunkGamesSdk
import net.azisaba.jg.sdk.SessionGame
import net.azisaba.jg.sdk.SessionResult
import net.azisaba.jg.sdk.Leaderboard
import net.azisaba.jg.sdk.event.JunkGameEvent
import net.azisaba.jg.sdk.event.JunkGameListener
import net.azisaba.jg.sdk.event.PlayerChatEvent
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemFlag
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.java.JavaPlugin
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/** What a game is: everything known before a match exists. */
class GameSpec(
    val id: String,
    val title: String,
    val icon: Material,
    val category: String,
    var min: Int,
    var max: Int,
    /** Time limit of a match. */
    var seconds: Int,
    /** Rules, one MiniMessage line each. Shown in the selection screen and when joining. */
    vararg val rules: String,
    val create: (MatchContext) -> Match,
) {
    /** Null where personal bests make no sense. */
    var record: Record? = null
        private set

    infix fun best(record: Record) = apply { this.record = record }
}

/** Handed to a [Match] by the framework; games only pass it through. */
class MatchContext(val plugin: Arcade, val entry: ArcadeGame, val world: World)

/**
 * JunkArcade: many small games in one plugin. Every [GameSpec] becomes its own entry in the
 * `/jg` selection screen ([ArcadeGame]); matches run in throwaway void worlds.
 */
class Arcade : JavaPlugin() {
    lateinit var games: List<ArcadeGame>
        private set
    lateinit var stats: Stats
        private set
    lateinit var snapshots: Snapshots
        private set
    private var worldCounter = 0

    val matches: List<Match> get() = games.flatMap { it.matches }

    override fun onEnable() {
        saveDefaultConfig()
        deleteTree(worldRoot()) // left over from a crash
        stats = Stats(this)
        snapshots = Snapshots(this)
        val disabled = config.getStringList("disabled-games").toSet()
        games = GAMES.filter { it.id !in disabled }.mapIndexed { i, spec ->
            config.getConfigurationSection("games.${spec.id}")?.let { c ->
                spec.max = c.getInt("max", spec.max).coerceAtLeast(1)
                spec.min = c.getInt("min", spec.min).coerceIn(1, spec.max)
                spec.seconds = c.getInt("seconds", spec.seconds).coerceAtLeast(10)
            }
            ArcadeGame(this, spec, 200 + i)
        }
        games.forEach { JunkGamesSdk.get().register(it) }
        JunkGamesSdk.get().addLeaderboard(Leaderboard(this, "arcade_wins", mm("<yellow>通算勝利数")) { stats.winners() })
        for (g in games) g.spec.record?.let { JunkGamesSdk.get().addLeaderboard(Leaderboard(this, g.spec.id, mm("<yellow>${g.spec.title}")) { stats.bests(g.spec) }) }
        server.pluginManager.registerEvents(ArcadeListener(this), this)
        val command = ArcadeCommand(this)
        getCommand("arcade")!!.apply {
            setExecutor(command)
            tabCompleter = command
        }
        server.scheduler.runTaskTimer(this, Runnable { matches.forEach { it.heartbeat() } }, 1, 1)
        logger.info("${games.size} 個のゲームを登録しました")
    }

    override fun onDisable() {
        if (!::games.isInitialized) return
        matches.forEach { it.close() }
        games.forEach { JunkGamesSdk.getOrNull()?.unregister(it) }
        stats.save()
    }

    fun matchOf(world: World): Match? {
        if (world.key.namespace != NAMESPACE) return null
        return games.firstNotNullOfOrNull { g -> g.matches.firstOrNull { it.world == world } }
    }

    fun matchOf(player: Player): Match? = matches.firstOrNull { player.uniqueId in it.gamers }

    /** Puts [player] into a waiting match of [game], creating one if needed. */
    fun join(player: Player, game: ArcadeGame) {
        val waiting = game.matches.firstOrNull { it.state == MatchState.WAITING && it.session == null && it.gamers.size < game.spec.max }
        if (waiting == null && matches.size >= config.getInt("max-matches", 12)) {
            return player.sendRichMessage("<red>開催中の試合が多すぎます。少し待ってからもう一度試してください")
        }
        val match = waiting ?: open(game)
        matchOf(player)?.leave(player, toLobby = false)
        match.join(player)
    }

    /** A match of its own for a session. */
    fun startSession(players: List<Player>, game: ArcadeGame, finished: (SessionResult) -> Unit): Boolean {
        if (matches.size >= config.getInt("max-matches", 12)) return false
        val match = open(game)
        match.session = finished
        players.forEach {
            matchOf(it)?.leave(it, toLobby = false)
            match.join(it)
        }
        return true
    }

    private fun open(game: ArcadeGame): Match {
        val key = NamespacedKey(NAMESPACE, "${game.spec.id}_${++worldCounter}")
        val world = createVoidWorld(key)
        return try {
            game.spec.create(MatchContext(this, game, world)).also {
                it.prepare()
                game.matches += it
            }
        } catch (e: Exception) {
            discard(world)
            throw e
        }
    }

    /** Unloads a match world and deletes its folder. Everyone must have left it. */
    fun discard(world: World) {
        val folder = world.worldPath
        world.players.forEach { it.teleport(JunkGamesSdk.get().getSpawn()) }
        if (!Bukkit.unloadWorld(world, false)) return logger.warning("ワールド ${world.key} をアンロードできませんでした")
        if (isEnabled) server.scheduler.runTaskAsynchronously(this, Runnable { deleteTree(folder) }) else deleteTree(folder)
    }

    /** `<level>/dimensions/junkarcade`, next to `<level>/dimensions/minecraft/overworld`. */
    private fun worldRoot(): Path = Bukkit.getWorlds().first().worldPath.toAbsolutePath().normalize().parent.resolveSibling(NAMESPACE)

    private fun deleteTree(dir: Path) {
        if (!Files.exists(dir)) return
        runCatching {
            Files.walk(dir).use { s -> s.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
        }.onFailure { logger.warning("$dir を削除できませんでした: $it") }
    }

    companion object {
        const val NAMESPACE = "junkarcade"
    }
}

/** One game as seen by the hub: `/<id>`, an icon in the selection screen, and its running matches. */
class ArcadeGame(private val plugin: Arcade, val spec: GameSpec, override val priority: Int) : SessionGame {
    val matches = CopyOnWriteArrayList<Match>()

    override fun getName(): String = spec.id
    override val displayName: Component = mm("<green>${spec.title}")
    override val favicon: Material = spec.icon
    override val category: String = spec.category
    override val lore: List<Component>
        get() = spec.rules.map { mm("<gray>$it") } + mm("<dark_gray>${if (spec.min == spec.max) "${spec.min}" else "${spec.min}〜${spec.max}"}人") +
            listOfNotNull(spec.record?.let { r -> plugin.stats.champion(spec)?.let { (name, value) -> mm("<gold>サーバー記録 <white>${r.show(value)} <gray>($name)") } }) +
            listOfNotNull(matches.firstOrNull { it.state == MatchState.WAITING && it.session == null }?.let { mm("<yellow>参加者募集中! ${it.gamers.size}/${spec.max}") })
    override val stack: ItemStack
        get() = item(favicon).apply {
            val text: List<Component> = listOf(mm("<dark_gray>$category"), Component.empty()) + this@ArcadeGame.lore
            editMeta { m ->
                m.displayName(displayName)
                m.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS)
                m.lore(text)
            }
        }
    override val sessionPlayers: IntRange get() = spec.min..spec.max
    override fun startSession(players: List<Player>, finished: (SessionResult) -> Unit): Boolean = plugin.startSession(players, this, finished)
    override val worlds: List<World> get() = matches.map { it.world }
    override val players: List<Player> get() = matches.flatMap { it.world.players }
    override val listeners: List<JunkGameListener> get() = emptyList()
    override val commands: MutableList<IJunkGameCommand> = CopyOnWriteArrayList()

    override val waitingPlayers: Int get() = matches.filter { it.state == MatchState.WAITING && it.session == null }.sumOf { it.gamers.size }

    override val guide: List<GuidePage> get() = Guides.of(spec.id)

    override fun about(player: Player): List<Component> =
        listOfNotNull(spec.record?.let { r -> plugin.stats.best(player.uniqueId, spec.id)?.let { mm("<yellow>自己ベスト <white>${r.show(it)}") } })

    /** Still taking part: the eliminated and those looking at the results may join another match. */
    override fun isPlayer(player: Player): Boolean {
        val match = matches.firstOrNull { player.uniqueId in it.gamers } ?: return false
        return match.state != MatchState.ENDED && match.gamer(player)?.alive == true
    }

    override fun onJunkGameCommand(player: Player) = plugin.join(player, this)
    override fun onJunkGameLeave(player: Player): Boolean {
        (plugin.matchOf(player) ?: return false).leave(player)
        return true
    }

    /** Chat stays inside the match, not just inside the game. Runs on the chat thread. */
    override fun call(event: JunkGameEvent) {
        if (event !is PlayerChatEvent) return
        val match = matches.firstOrNull { it.world == event.sender.world } ?: return
        event.bukkitEvent.viewers().removeIf { it is Player && it.world != match.world }
        match.onChat(event.sender, event.planeMessage, event.bukkitEvent)
    }

    override fun contains(world: World): Boolean = matches.any { it.world == world }
    override fun broadcast(message: Component) = players.forEach { it.sendMessage(message) }
}

/** Wins, plays and personal bests, `stats.yml`. */
class Stats(private val plugin: Arcade) {
    private val file = plugin.dataFolder.resolve("stats.yml")
    private val yaml = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file)

    fun record(id: UUID, name: String, game: String, won: Boolean) {
        yaml["$id.name"] = name
        yaml["$id.$game.plays"] = plays(id, game) + 1
        if (won) yaml["$id.$game.wins"] = wins(id, game) + 1
        places.remove("")
    }

    fun plays(id: UUID, game: String) = yaml.getInt("$id.$game.plays")
    fun wins(id: UUID, game: String) = yaml.getInt("$id.$game.wins")

    /** Names and wins, best first; over all games when [game] is null. */
    fun top(game: String?): List<Pair<String, Int>> = yaml.getKeys(false).map { id ->
        val games = game?.let { listOf(it) } ?: yaml.getConfigurationSection(id)!!.getKeys(false)
        yaml.getString("$id.name", "?")!! to games.sumOf { yaml.getInt("$id.$it.wins") }
    }.filter { it.second > 0 }.sortedByDescending { it.second }.take(10)

    fun best(id: UUID, game: String): Long? = if (yaml.contains("$id.$game.best")) yaml.getLong("$id.$game.best") else null

    /** The best of the server by game id, kept so that nobody has to search for it. */
    private val champions = HashMap<String, Pair<String, Long>?>()

    fun champion(spec: GameSpec): Pair<String, Long>? = champions.getOrPut(spec.id) { ranked(spec).firstOrNull()?.let { (_, name, value) -> name to value } }

    /** For the leaderboards of the hub, kept until the next best. */
    private val places = HashMap<String, List<Leaderboard.Place>>()

    fun bests(spec: GameSpec): List<Leaderboard.Place> = places.getOrPut(spec.id) {
        ranked(spec).take(10).map { (id, name, value) -> Leaderboard.Place(UUID.fromString(id), name, mm("<aqua>${spec.record!!.show(value)}")) }
    }

    fun winners(): List<Leaderboard.Place> = places.getOrPut("") {
        yaml.getKeys(false).map { id -> id to yaml.getConfigurationSection(id)!!.getKeys(false).sumOf { yaml.getInt("$id.$it.wins") } }
            .filter { it.second > 0 }.sortedByDescending { it.second }.take(10)
            .map { (id, wins) -> Leaderboard.Place(UUID.fromString(id), yaml.getString("$id.name", "?")!!, mm("<aqua>${wins}勝")) }
    }

    /** What players think of a game: 1 or -1, one vote each. */
    fun rate(id: UUID, game: String, vote: Int) {
        yaml["$id.$game.vote"] = vote
    }

    /** Good and bad votes of a game. */
    fun ratings(game: String): Pair<Int, Int> = yaml.getKeys(false).map { yaml.getInt("$it.$game.vote") }.let { all -> all.count { it > 0 } to all.count { it < 0 } }

    /** Ids, names and personal bests, best first. */
    fun ranked(spec: GameSpec): List<Triple<String, String, Long>> {
        val record = spec.record ?: return emptyList()
        val all = yaml.getKeys(false).filter { yaml.contains("$it.${spec.id}.best") }.map { Triple(it, yaml.getString("$it.name", "?")!!, yaml.getLong("$it.${spec.id}.best")) }
        return if (record.lowest) all.sortedBy { it.third } else all.sortedByDescending { it.third }
    }

    fun setBest(id: UUID, name: String, spec: GameSpec, value: Long) {
        yaml["$id.name"] = name
        yaml["$id.${spec.id}.best"] = value
        champions.remove(spec.id)
        places.remove(spec.id)
    }

    fun save() = synchronized(file) { yaml.save(file) }

    @Volatile
    private var latest = ""

    /** Serializes here, writes on another thread; always the latest state, in whatever order the writes run. */
    fun saveAsync() {
        latest = yaml.saveToString()
        plugin.server.scheduler.runTaskAsynchronously(plugin, Runnable { synchronized(file) { file.writeText(latest) } })
    }
}
