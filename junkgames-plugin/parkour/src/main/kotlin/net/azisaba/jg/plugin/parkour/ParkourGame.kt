package net.azisaba.jg.plugin.parkour

import net.azisaba.jg.sdk.GuidePage
import net.azisaba.jg.sdk.JunkGame
import net.azisaba.jg.ui.InventoryUI
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.World
import org.bukkit.entity.Player
import java.io.File
import java.util.UUID
import java.util.concurrent.ThreadLocalRandom

/**
 * Parkour: courses with start/finish lines and check areas, checkpoints, time attacks with records,
 * Update/Extend ranks, coins and hats.
 *
 * A JunkGames SDK game: the worlds in `parkour-worlds` belong to it, and every rule of the game
 * (hotbar items, no hunger, no damage, the status board, hidden players …) applies only there.
 */
class ParkourGame : JunkGame() {
    override val displayName: Component = Component.text("Parkour", NamedTextColor.GREEN)
    override val favicon: Material = Material.HEART_OF_THE_SEA
    override val category: String = "アスレチック"
    override val lore: List<Component> = listOf(
        Component.text("コースをクリアしてコインを集めよう", NamedTextColor.GRAY),
        Component.text("Update / Extend のランクアップやタイムアタックも", NamedTextColor.GRAY),
    )
    override val priority: Int = 90
    override val guide: List<GuidePage> = listOf(
        GuidePage(Material.HEART_OF_THE_SEA, Component.text("コースを選ぼう"), Component.text("5番のアイテム「アスレ一覧」を右クリックすると、コースを選べます。はじめての人は Normal の Beginner がおすすめです。")),
        GuidePage(Material.REDSTONE_BLOCK, Component.text("赤い線がスタート"), Component.text("赤い線を越えるとタイム計測が始まります。金色の床に着けばゴールです。")),
        GuidePage(Material.EMERALD_BLOCK, Component.text("緑のブロックは中間地点"), Component.text("緑のブロックがある足場に乗ると、自動で中間地点になります。落ちてもそこから再開できます。")),
        GuidePage(Material.GOLD_INGOT, Component.text("ランクとコイン"), Component.text("Update と Extend のコースをクリアするとランクが上がります。コインは帽子に使えます。")),
        GuidePage(Material.CLOCK, Component.text("毎日新しいコース"), Component.text("名前に Daily と付くコースは毎日変わります。自己ベストを縮めるなら、いつものコースで。")),
    )

    lateinit var courses: Courses
        private set
    lateinit var users: Users
        private set
    lateinit var generated: GeneratedCourses
        private set
    lateinit var hotbar: Hotbar
        private set
    lateinit var hats: List<Hat>
        private set
    lateinit var selections: Selections
        private set
    lateinit var hideMode: HideMode
        private set
    lateinit var session: SessionListener
        private set
    val boards = HashMap<UUID, StatusBoard>()
    val hatKey by lazy { NamespacedKey(this, "hat") }

    /** Connect: back to the course the player was at, or to the lobby. */
    override fun onJunkGameCommand(player: Player) {
        val user = users[player]
        val target = user.currentCourse?.let { user.latestCheckpoint(it)?.second?.toLocation() ?: it.spawn.toLocation() } ?: lobby()
        if (target == null) return player.sendRichMessage("<red>Parkour のワールドが読み込まれていません")
        player.teleportAsync(target)
    }

    override fun onEnable() {
        saveDefaultConfig()
        config.getStringList("parkour-worlds").forEach { addWorld(it) }
        courses = Courses(this).also { it.load() }
        users = Users(this)
        generated = GeneratedCourses(this).also { it.setup() }
        hotbar = Hotbar(this)
        hats = Hat.loadAll(this)
        selections = Selections(this)
        hideMode = HideMode(this)

        server.pluginManager.registerEvents(CourseListener(this), this)
        server.pluginManager.registerEvents(RuleListener(this), this)
        server.pluginManager.registerEvents(selections, this)
        session = SessionListener(this)
        addListener(session)
        Commands(this).register()

        // border particles and the time attack timer
        server.scheduler.runTaskTimer(this, Runnable { tick() }, 1, 1)
        // values on the status board that change by themselves
        server.scheduler.runTaskTimer(this, Runnable {
            players.forEach { p ->
                boards[p.uniqueId]?.apply {
                    update(BoardLine.PING)
                    update(BoardLine.TIME_PLAYED)
                    update(BoardLine.ONLINE_PLAYERS)
                }
            }
        }, 600, 600)
        val interval = config.getLong("autosave-interval-ticks", 6000).coerceAtLeast(200)
        server.scheduler.runTaskTimer(this, Runnable { saveAsync() }, interval, interval)

        // players already in the parkour worlds (reload)
        players.forEach { session.enter(it) }
    }

    override fun onDisable() {
        players.forEach { p ->
            if (InventoryUI.getInstance(p) is ParkourMenu) p.closeInventory()
            if (::session.isInitialized) session.leave(p)
        }
        if (::courses.isInitialized) courses.saveAll()
        if (::users.isInitialized) users.saveAll()
    }

    /** The lobby of the parkour worlds ("ロビーにテレポートする"). */
    fun lobby(): Location? {
        Pos.parse(config.getString("lobby"))?.toLocation()?.let { return it }
        return config.getStringList("parkour-worlds").firstNotNullOfOrNull { Bukkit.getWorld(it) }?.spawnLocation ?: generated.lobby
    }

    fun inParkourWorld(world: World): Boolean = contains(world)

    /** Enters [course]: its borders are shown to the player, and the previous course is left. */
    fun enter(user: User, course: Course) {
        if (user.currentCourse !== course) {
            user.playingCourse = null
            user.startTime = 0
            user.currentCheckArea = null
        }
        user.currentCourse = course
    }

    fun exitCourse(user: User) {
        user.currentCourse = null
        user.playingCourse = null
        user.currentCheckArea = null
        user.startTime = 0
        user.player?.let { hotbar.update(it, HotbarItem.CHECKPOINT_TELEPORTER) }
    }

    private var ticks = 0L

    private fun tick() {
        ticks++
        val viewDistance = config.getDouble("particle-view-distance", 96.0)
        val viewers = HashMap<Course, MutableList<Player>>()
        for (p in players) {
            val user = users[p]
            user.currentCourse?.let { if (it.enabled) viewers.getOrPut(it) { ArrayList() } += p }
            if (ticks % 4 == 0L) drawClock(p, user)
        }
        // two points running around each border, opposite each other
        for ((course, list) in viewers) {
            for (r in course.regions) {
                val border = r.border
                if (border.isEmpty()) continue
                if (r.position >= border.size) r.position = 0
                val a = border[r.position]
                val b = border[(r.position + border.size / 2) % border.size]
                r.position++
                for (p in list) {
                    val l = p.location
                    if (l.world.name != r.region.world) continue
                    if (kotlin.math.abs(l.x - a[0]) > viewDistance || kotlin.math.abs(l.z - a[2]) > viewDistance) continue
                    dust(p, course.borderColor, a)
                    dust(p, course.borderColor, b)
                }
            }
        }
    }

    private val clocks = HashMap<UUID, BossBar>()

    /** The time of a time attack in a boss bar, which runs down to the personal best. */
    private fun drawClock(p: Player, user: User) {
        val course = user.playingCourse?.takeIf { it.timeAttack && user.startTime > 0 } ?: return hideClock(p)
        val time = System.currentTimeMillis() - user.startTime
        val best = course.records[user.uuid]
        val rest = if (best == null) 1f else (1f - time.toFloat() / best).coerceIn(0f, 1f)
        val bar = clocks.getOrPut(p.uniqueId) { BossBar.bossBar(Component.empty(), 1f, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS) }
        bar.name(legacy(course.prefixColor + "§l" + formatTime(time) + if (best == null) "" else p.tr(" §7自己ベスト ", " §7Best ") + "§b" + formatTime(best)))
        bar.progress(rest)
        bar.color(if (best == null) BossBar.Color.BLUE else if (rest > 0f) BossBar.Color.GREEN else BossBar.Color.RED)
        p.showBossBar(bar)
    }

    fun hideClock(p: Player) {
        clocks.remove(p.uniqueId)?.let { p.hideBossBar(it) }
    }

    private fun dust(p: Player, color: Rgb, at: DoubleArray) {
        val r = ThreadLocalRandom.current()
        fun jitter(v: Int) = (v + r.nextInt(30) - 14).coerceIn(0, 255)
        val options = Particle.DustOptions(org.bukkit.Color.fromRGB(jitter(color.red), jitter(color.green), jitter(color.blue)), 1f)
        p.spawnParticle(Particle.DUST, at[0], at[1] + 0.15, at[2], 1, 0.0, 0.0, 0.0, 0.0, options)
    }

    /** Serializes on the main thread, writes files asynchronously. */
    fun saveAsync() {
        val files: List<Pair<File, String>> = courses.snapshot() + users.snapshot()
        users.unloadOffline()
        server.scheduler.runTaskAsynchronously(this, Runnable {
            files.forEach { (file, text) ->
                runCatching {
                    file.parentFile.mkdirs()
                    file.writeText(text, Charsets.UTF_8)
                }.onFailure { logger.warning("${file.name} を保存できませんでした: ${it.message}") }
            }
        })
    }
}
