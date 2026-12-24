package net.azisaba.jg.plugin.parkour

import org.bukkit.Bukkit
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.logging.Level

/** What the status board shows. */
enum class BoardLine(val key: String, val ja: String, val en: String, val default: Boolean) {
    SCOREBOARD("Scoreboard", "スコアボード", "Scoreboard", true),
    TRACEUR("Traceur", "トレイサー", "Traceur", false),
    UPDATE_RANK("Update rank", "Updateランク", "Update Rank", true),
    EXTEND_RANK("Extend rank", "Extendランク", "Extend Rank", true),
    JUMPS("Jumps", "ジャンプ数", "Jumps", true),
    COINS("Coins", "所持コイン数", "Coins", false),
    TIME_PLAYED("Time played", "総プレイ時間", "Time Played", false),
    ONLINE_PLAYERS("Online players", "接続プレイヤー数", "Online Players", false),
    PING("Ping", "遅延", "Ping", false),
    SERVER_ADDRESS("Server address", "サーバーアドレス", "Server Address", true),
}

/**
 * Data of one player, saved in `Users/<uuid>.yml`.
 */
class User(val uuid: UUID) {
    var updateRank = 0
    var extendRank = 0
    var coins = 0
        private set
    val cleared: MutableSet<String> = HashSet()
    var hideMode = false
    val hats: MutableSet<Int> = HashSet()
    val board: MutableMap<BoardLine, Boolean> = BoardLine.entries.associateWith { it.default }.toMutableMap()

    /** Checkpoints by course name and major check area number. */
    val checkpoints: MutableMap<String, MutableMap<Int, Pos>> = HashMap()

    /** The major number of the checkpoint set last, by course name. */
    val latestCheckpoint: MutableMap<String, Int> = HashMap()

    /** The course the player is at (its borders are shown to them). */
    var currentCourse: Course? = null

    /** The course the player is challenging (passed its start line). */
    var playingCourse: Course? = null

    /** The check area the player stands in. */
    var currentCheckArea: CourseRegion? = null

    /** Time attack start (ms), 0 when not measuring. */
    var startTime = 0L

    /** Time attack time elapsed at logout (ms), to resume it. */
    var timeElapsed = 0L

    /** Contents of the player's inventory from before entering the parkour worlds (restored on leaving). */
    var savedInventory: List<ItemStack?>? = null

    /** Called when coins change (updates the status board). */
    var onCoinsChanged: (() -> Unit)? = null

    val player: Player? get() = Bukkit.getPlayer(uuid)

    val isPlaying: Boolean get() = playingCourse != null

    fun deposit(amount: Int) {
        coins += amount
        onCoinsChanged?.invoke()
    }

    fun withdraw(amount: Int) {
        coins = maxOf(coins - amount, 0)
        onCoinsChanged?.invoke()
    }

    fun rank(category: CourseCategory): Int = when (category) {
        CourseCategory.UPDATE -> updateRank
        CourseCategory.EXTEND -> extendRank
        else -> 0
    }

    fun setCheckpoint(course: Course, major: Int, pos: Pos) {
        checkpoints.getOrPut(course.name) { HashMap() }[major] = pos
        latestCheckpoint[course.name] = major
    }

    fun clearCheckpoints(course: Course) {
        checkpoints.remove(course.name)
        latestCheckpoint.remove(course.name)
    }

    fun checkpointsOf(course: Course): List<Pair<Int, Pos>> =
        checkpoints[course.name].orEmpty().entries.sortedBy { it.key }.map { it.key to it.value }

    /** The checkpoint with the highest number ("最終"). */
    fun lastCheckpoint(course: Course): Pair<Int, Pos>? = checkpointsOf(course).lastOrNull()

    /** The checkpoint set most recently ("最新"). */
    fun latestCheckpoint(course: Course): Pair<Int, Pos>? {
        val major = latestCheckpoint[course.name] ?: return null
        return checkpoints[course.name]?.get(major)?.let { major to it }
    }

    fun toYaml(courses: Courses): YamlConfiguration = YamlConfiguration().also { y ->
        y.set("Update rank", updateRank)
        y.set("Extend rank", extendRank)
        y.set("Coins", coins)
        y.set("Last parkour", currentCourse?.name)
        y.set("Last played parkour", playingCourse?.name)
        y.set("Time elapsed", timeElapsed.takeIf { it > 0 })
        y.set("Cleared parkour names", cleared.sorted())
        y.set("Hide mode", hideMode)
        y.set("Purchased hat ids", hats.sorted())
        BoardLine.entries.forEach { y.set("Values displayed on scoreboard.${it.key}", board[it]) }
        for ((name, points) in checkpoints) {
            // checkpoints are stored relative to the course origin
            val origin = courses[name]?.region?.origin ?: continue
            points.forEach { (major, pos) -> y.set("Check points.$name.$major", pos.relativeTo(origin).serialize()) }
            latestCheckpoint[name]?.let { y.set("Check points.$name.Latest", it) }
        }
        savedInventory?.let { y.set("Saved inventory", Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(it.map { s -> s ?: ItemStack.empty() }))) }
    }

    companion object {
        fun load(uuid: UUID, y: YamlConfiguration, courses: Courses): User = User(uuid).apply {
            updateRank = y.getInt("Update rank", y.getInt("Rank"))
            extendRank = y.getInt("Extend rank")
            coins = y.getInt("Coins")
            currentCourse = y.getString("Last parkour")?.let { courses[it] }
            playingCourse = y.getString("Last played parkour")?.let { courses[it] }
            timeElapsed = y.getLong("Time elapsed")
            cleared += y.getStringList("Cleared parkour names")
            hideMode = y.getBoolean("Hide mode")
            hats += y.getIntegerList("Purchased hat ids")
            BoardLine.entries.forEach { board[it] = y.getBoolean("Values displayed on scoreboard.${it.key}", it.default) }
            y.getConfigurationSection("Check points")?.let { section ->
                for (name in section.getKeys(false)) {
                    val course = courses[name] ?: continue
                    val origin = course.region.origin
                    val cs = section.getConfigurationSection(name) ?: continue
                    for (key in cs.getKeys(false)) {
                        if (key == "Latest") continue
                        val major = key.toIntOrNull() ?: continue
                        val pos = Pos.parse(cs.getString(key)) ?: continue
                        checkpoints.getOrPut(name) { HashMap() }[major] = origin + pos
                    }
                    if (cs.isInt("Latest")) latestCheckpoint[name] = cs.getInt("Latest")
                }
            }
            y.getString("Saved inventory")?.let { data ->
                savedInventory = runCatching { ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(data)).map { it as ItemStack? } }.getOrNull()
            }
        }
    }
}

/** Player data, loaded on first use (offline players too, for `/coin`). */
class Users(private val plugin: ParkourGame) {
    val folder = File(plugin.dataFolder, "Users")
    private val users = HashMap<UUID, User>()

    val loaded: Collection<User> get() = users.values

    operator fun get(player: Player): User = get(player.uniqueId)

    operator fun get(uuid: UUID): User = users.getOrPut(uuid) {
        val file = file(uuid)
        if (!file.exists()) User(uuid)
        else try {
            User.load(uuid, YamlConfiguration.loadConfiguration(file), plugin.courses)
        } catch (e: Exception) {
            plugin.logger.log(Level.WARNING, "プレイヤーデータ $uuid を読み込めませんでした", e)
            User(uuid)
        }
    }

    fun exists(uuid: UUID): Boolean = uuid in users || file(uuid).exists()

    fun file(uuid: UUID) = File(folder, "$uuid.yml")

    fun save(user: User) {
        folder.mkdirs()
        user.toYaml(plugin.courses).save(file(user.uuid))
    }

    fun snapshot(): List<Pair<File, String>> = users.values.map { file(it.uuid) to it.toYaml(plugin.courses).saveToString() }

    fun saveAll() = users.values.forEach { runCatching { save(it) }.onFailure { e -> plugin.logger.log(Level.WARNING, "プレイヤーデータ ${it.uuid} を保存できませんでした", e) } }

    /** Forgets offline players after saving (they are reloaded on demand). */
    fun unloadOffline() {
        users.values.removeIf { it.player == null }
    }
}
