package net.azisaba.jg.plugin.arcade

import io.papermc.paper.event.player.AsyncChatEvent
import io.papermc.paper.scoreboard.numbers.NumberFormat
import net.azisaba.jg.sdk.JunkGamesSdk
import net.azisaba.jg.sdk.SessionResult
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.title.Title
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.FireworkEffect
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.block.Block
import org.bukkit.entity.Entity
import org.bukkit.entity.Firework
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.entity.ProjectileHitEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.player.PlayerFishEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType
import org.bukkit.scoreboard.Criteria
import org.bukkit.scoreboard.DisplaySlot
import org.bukkit.scoreboard.Scoreboard
import org.bukkit.scoreboard.Team as BoardTeam
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.logging.Level

enum class MatchState { WAITING, PLAYING, ENDED }

/** A participant. Stays in the match when eliminated (as a spectator), goes away when leaving. */
class Gamer(val id: UUID, val name: String) {
    var alive = true
    var score = 0
    var kills = 0
    var deaths = 0
    var team: Side? = null

    /** Out for a few seconds, waiting to respawn. */
    var respawning = false
    /** When the gamer was eliminated, in ticks. */
    var outAt = 0
    var lastHitBy: UUID? = null
    var lastHitTick = 0
    val player: Player get() = Bukkit.getPlayer(id)!!
}

/** A team. */
class Side(val dye: Dye) {
    var score = 0
    val label get() = "<${dye.tag}>${dye.label}チーム</${dye.tag}>"
}

/**
 * One running match in its own world. The framework does waiting, countdown, saving and restoring
 * players, spectating, scoreboard, death handling and results; a game builds its arena and
 * overrides the hooks it needs. Everything runs on the main thread.
 *
 * Nobody really dies: lethal damage is cancelled and becomes [onDeath], which eliminates by default.
 */
abstract class Match(private val context: MatchContext) {
    val plugin: Arcade get() = context.plugin
    val world get() = context.world
    val spec get() = context.entry.spec
    val gamers = LinkedHashMap<UUID, Gamer>()
    var state = MatchState.WAITING
        private set
    val build = Builder(context.world)

    // ---------------------------------------------------------------- rules, set by games

    protected var mode = GameMode.ADVENTURE
    var pvp = false
    var fallDamage = false
    var hunger = false
    var dropItems = false
    var pickUp = false
    /** Chests, doors, crafting tables … can be opened. */
    var useBlocks = false
    var moveItems = false
    var friendlyFire = false
    var naturalRegen = true
    /** Falling below this height counts as a death. */
    var voidY = 40.0
    /** Seconds players are held at their spawn after the start. */
    protected var freeze = 0
    /** Cooperative games go on with a single survivor. */
    protected var coop = false
    /** Players come back after a death ([onDeath] calls [respawn]). Only changes texts. */
    protected var respawns = false
    /** Teams players are dealt into; empty for free-for-all. */
    protected var sides: List<Side> = emptyList()
    protected open val spectate: Location get() = at(0.5, 80.0, 0.5)

    // ---------------------------------------------------------------- hooks

    /** Builds the arena, when the match is created. */
    protected abstract fun build()
    /** Where players start; index is their position in [alive]. */
    protected abstract fun spawn(g: Gamer, index: Int, total: Int): Location
    protected open fun kit(p: Player, g: Gamer) {}
    protected open fun onStart() {}
    /** Every tick / second of play; [ticks] and [left] are current. */
    protected open fun onTick() {}
    protected open fun onSecond() {}
    /** Time is up: the best score wins, or the survivors when nobody scored. */
    protected open fun onTimeUp() = finishByScore()
    protected open fun onDeath(g: Gamer, killer: Gamer?) = eliminate(g)
    /** Below [voidY]. A death, unless the game just puts players back. */
    protected open fun onFall(g: Gamer) = kill(g)
    protected open fun onLeave(g: Gamer) {}
    protected open fun sidebar(g: Gamer): List<String> = emptyList()

    /** What counts as [g]'s personal best attempt right now, or null when there is nothing to count. */
    protected open fun recordOf(g: Gamer): Long? = when (spec.record?.source) {
        Record.Source.SCORE -> g.score.toLong().takeIf { it > 0 }
        Record.Source.SURVIVAL -> playedMillis.takeIf { it > 0 }
        else -> null
    }

    open fun onMove(g: Gamer, from: Location, to: Location) {}
    open fun onBreak(g: Gamer, b: Block, e: BlockBreakEvent): Boolean = false
    open fun onPlace(g: Gamer, b: Block, e: BlockPlaceEvent): Boolean = false
    /** Right click with the main hand (also when [item] is null). */
    open fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {}
    open fun onSwing(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {}
    open fun onUseEntity(g: Gamer, target: Entity, e: PlayerInteractEntityEvent) {}
    /** Damage from a participant to another one, already allowed by [pvp] and teams. */
    open fun onHit(attacker: Gamer, victim: Gamer, e: EntityDamageByEntityEvent) {}
    /** Damage to anything that is not a participant. */
    open fun onEntityDamage(target: Entity, attacker: Gamer?, e: EntityDamageEvent) {}
    open fun onEntityDeath(target: Entity, killer: Gamer?, e: EntityDeathEvent) {}
    open fun onProjectile(shooter: Gamer, projectile: Projectile, e: ProjectileHitEvent) {}
    /** Damage to a participant, before the framework looks whether it is lethal. */
    open fun onDamage(g: Gamer, e: EntityDamageEvent) {}
    open fun onSneak(g: Gamer) {}
    open fun onFish(g: Gamer, e: PlayerFishEvent) {}
    open fun onPickup(g: Gamer, item: Item): Boolean = pickUp
    open fun onClick(g: Gamer, e: InventoryClickEvent) {}
    open fun onExplode(e: EntityExplodeEvent) = e.blockList().clear()
    open fun onBlockChange(e: EntityChangeBlockEvent) {}
    /** On the chat thread. Cancel the event to swallow the message. */
    open fun onChat(p: Player, text: String, e: AsyncChatEvent) {}

    /** Something was sent with the [AnswerDialog] of [question]. */
    open fun onAnswer(g: Gamer, question: Int, text: String) {}

    // ---------------------------------------------------------------- answers

    private val answered = ConcurrentLinkedQueue<Triple<UUID, Int, String?>>()
    private val asked = HashSet<UUID>()

    protected fun askFor(g: Gamer, question: Int, title: String, body: Component, typed: String = "") {
        asked += g.id
        AnswerDialog.show(g.player, question, title, body, typed)
    }

    protected fun closeAnswer(g: Gamer) = closeAnswer(g.id)

    private fun closeAnswer(id: UUID) {
        if (asked.remove(id)) Bukkit.getPlayer(id)?.closeDialog()
    }

    /** From any thread, in the order of arrival. Null [text] just closes. */
    internal fun answer(p: Player, question: Int, text: String?) {
        answered += Triple(p.uniqueId, question, text)
    }

    private fun takeAnswers() {
        while (true) {
            val (id, question, text) = answered.poll() ?: return
            val g = gamers[id] ?: continue
            if (text == null) closeAnswer(id)
            else if (state == MatchState.PLAYING && g.alive) onAnswer(g, question, text)
        }
    }

    // ---------------------------------------------------------------- state for games

    /** Ticks since the start of play. */
    var ticks = 0
        private set
    /** Seconds left. */
    var left = 0
        protected set
    /** Time since the players were let go. */
    protected val playedMillis: Long get() = maxOf(0, ticks - freeze * 20) * 50L
    val alive: List<Gamer> get() = gamers.values.filter { it.alive }
    /** Alive and not waiting to respawn. */
    val active: List<Gamer> get() = gamers.values.filter { it.alive && !it.respawning }
    val frozen: Boolean get() = state == MatchState.PLAYING && ticks < freeze * 20
    /** Players at the start. */
    var started = 0
        private set
    private var countdown = -1

    /** Seconds the start is still put off for players who read the guide. */
    private var patience = 30
    private val tasks = ArrayList<Task>()
    private var age = 0
    private var endAge = 0
    private val boards = HashMap<UUID, Scoreboard>()

    private class Task(var at: Int, val every: Int, val run: () -> Unit)

    fun gamer(p: Player): Gamer? = gamers[p.uniqueId]
    fun at(x: Double, y: Double, z: Double, yaw: Float = 0f, pitch: Float = 0f) = Location(world, x, y, z, yaw, pitch)

    /** Whether [p] sees models of the resource pack. */
    protected fun dressed(p: Player): Boolean = JunkGamesSdk.get().hasResourcePack(p)

    /** Everyone who sees models. */
    protected fun dressed(): List<Player> = gamers.values.map { it.player }.filter { dressed(it) }

    /**
     * For things players hit or shoot at: the client only lets them hit what it shows, so the plain creature has to be
     * there, invisible, for all or for none.
     */
    protected fun allDressed(): Boolean = gamers.values.all { dressed(it.player) }

    /** A place for models, seen by those who can. */
    protected fun stage(origin: Location, viewers: Collection<Player> = dressed(), range: Float = 2f) = Stage(plugin, origin, viewers, range)

    /** Runs once after [delay] ticks, unless the match is closed before. */
    protected fun later(delay: Int, run: () -> Unit) {
        tasks += Task(age + maxOf(1, delay), 0, run)
    }

    // ---------------------------------------------------------------- waiting

    /** Set when the match belongs to a session: closed to others, and told how it ended when everyone is back. */
    internal var session: ((SessionResult) -> Unit)? = null
    private var result = SessionResult.CANCELLED

    internal fun prepare() {
        build()
        // the waiting room, high above the arena
        build.fill(-9, LOBBY_Y - 1, -9, 9, LOBBY_Y - 1, 9) { x, _, z -> if ((x + z) % 2 == 0) Material.LIGHT_BLUE_STAINED_GLASS else Material.WHITE_STAINED_GLASS }
        build.walls(-10, LOBBY_Y - 1, -10, 10, LOBBY_Y + 4, 10, Material.GLASS)
        build.fill(-10, LOBBY_Y + 5, -10, 10, LOBBY_Y + 5, 10, Material.BARRIER)
        left = spec.seconds
    }

    internal fun join(p: Player) {
        // moving straight from another match: the first snapshot is the one that counts
        plugin.snapshots.save(p)
        gamers[p.uniqueId] = Gamer(p.uniqueId, p.name)
        Snapshots.reset(p, GameMode.ADVENTURE)
        p.teleport(at(0.5, LOBBY_Y.toDouble(), 0.5))
        p.inventory.setItem(0, item(Material.KNOWLEDGE_BOOK, GUIDE_ITEM))
        p.inventory.setItem(8, item(Material.RED_BED, LEAVE_ITEM))
        p.sendMessage(mm("<gold><bold>${spec.title}"))
        spec.rules.forEach { p.sendMessage(mm("<gray>・$it")) }
        spec.record?.let { r -> plugin.stats.best(p.uniqueId, spec.id)?.let { p.sendMessage(mm("<gold>自己ベスト: <white>${r.show(it)}")) } }
        tell("<yellow>${p.name}</yellow> <gray>が参加しました (${gamers.size}/${spec.max})")
        if (session != null) {
            countdown = plugin.config.getInt("session-countdown-seconds", 8)
            return
        }
        if (gamers.size == spec.min) countdown = plugin.config.getInt("countdown-seconds", 20)
        if (gamers.size == spec.max) countdown = minOf(countdown, plugin.config.getInt("full-countdown-seconds", 5))
    }

    internal fun openGuide(p: Player) = JunkGamesSdk.get().openGuide(p, context.entry)

    /** `/leave`, the bed item, disconnecting or leaving the world by other means. */
    fun leave(p: Player, toLobby: Boolean = true) {
        val g = gamers.remove(p.uniqueId) ?: return
        release(p)
        if (toLobby) p.teleport(JunkGamesSdk.get().getSpawn())
        when (state) {
            MatchState.WAITING -> {
                tell("<yellow>${g.name}</yellow> <gray>が退出しました (${gamers.size}/${spec.max})")
                if (gamers.size < spec.min) {
                    countdown = -1
                    // nobody else will come
                    if (session != null) return close()
                }
            }
            MatchState.PLAYING -> {
                tell("<yellow>${g.name}</yellow> <gray>が退出しました")
                // what was reached stays reached
                if (spec.record?.live == true) guard { recordOf(g)?.let { submit(g, it, p) } }
                guard { onLeave(g) }
                g.alive = false
                checkEnd()
            }
            MatchState.ENDED -> {}
        }
        if (gamers.isEmpty()) close()
    }

    private fun release(p: Player) {
        closeAnswer(p.uniqueId)
        p.hideBossBar(clock)
        p.hideBossBar(phaseClock)
        boards.remove(p.uniqueId)
        p.scoreboard = Bukkit.getScoreboardManager().mainScoreboard
        gamers.values.forEach { other -> Bukkit.getPlayer(other.id)?.let { it.showPlayer(plugin, p); p.showPlayer(plugin, it) } }
        p.clearTitle()
        if (!plugin.snapshots.restore(p)) Snapshots.reset(p, Bukkit.getDefaultGameMode())
    }

    /** `/arcade start` */
    fun forceStart() {
        if (state == MatchState.WAITING && gamers.isNotEmpty()) {
            countdown = 0
            patience = 0
        }
    }

    // ---------------------------------------------------------------- playing

    internal fun heartbeat() {
        age++
        when (state) {
            MatchState.WAITING -> if (age % 20 == 0) waitingSecond()
            MatchState.PLAYING -> guard { playingTick() }
            MatchState.ENDED -> if (age >= endAge) return close()
        }
        if (tasks.isNotEmpty()) {
            val due = tasks.filter { it.at <= age }
            tasks.removeAll(due)
            due.forEach { guard(it.run) }
        }
        if (age % 20 == 10) drawBoards()
        if (state != MatchState.WAITING && age % 4 == 0) drawClock()
    }

    private fun waitingSecond() {
        gamers.values.forEach { if (it.player.y < LOBBY_Y - 5) it.player.teleport(at(0.5, LOBBY_Y.toDouble(), 0.5)) }
        if (countdown < 0) {
            countdownSpan = 0
            return waitingBar("<yellow>参加者を待っています <white>${gamers.size}/${spec.min}人", gamers.size.toFloat() / spec.min, BossBar.Color.YELLOW)
        }
        countdownSpan = maxOf(countdownSpan, countdown)
        if (countdown <= 5 && patience > 0 && gamers.values.any { JunkGamesSdk.get().isReadingGuide(it.player) }) {
            patience--
            return waitingBar("<aqua>遊び方を読んでいる人を待っています…", 1f, BossBar.Color.BLUE)
        }
        if (countdown == 0) return start()
        if (countdown <= 5 || countdown % 10 == 0) {
            title("<yellow>$countdown", "", 0, 21)
            sound(Sound.BLOCK_NOTE_BLOCK_HAT, 1f)
        }
        waitingBar("<white>開始まで <green><bold>${countdown}秒", countdown.toFloat() / countdownSpan, BossBar.Color.GREEN)
        countdown--
    }

    private fun start() {
        state = MatchState.PLAYING
        started = gamers.size
        ticks = 0
        val list = gamers.values.shuffled()
        if (sides.isNotEmpty()) list.forEachIndexed { i, g -> g.team = sides[i % sides.size] }
        list.forEachIndexed { i, g ->
            val p = g.player
            JunkGamesSdk.get().closeGuide(p)
            Snapshots.reset(p, mode)
            p.teleport(spawn(g, i, list.size))
            guard { kit(p, g) }
        }
        title("<gold>${spec.title}", spec.rules.firstOrNull()?.let { "<white>$it" } ?: "", 5, 50)
        sound(Sound.ENTITY_ENDER_DRAGON_GROWL, 1.6f, 0.4f)
        guard { onStart() }
    }

    private fun playingTick() {
        ticks++
        if (frozen) {
            if (ticks % 20 == 1) {
                title("<yellow>${freeze - ticks / 20}", "", 0, 21)
                sound(Sound.BLOCK_NOTE_BLOCK_HAT, 1f)
            }
            return
        }
        if (freeze > 0 && ticks == freeze * 20) {
            title("<green><bold>スタート!", "", 0, 20)
            sound(Sound.BLOCK_NOTE_BLOCK_PLING, 2f)
        }
        for (g in active) if (g.player.y < voidY) onFall(g)
        if (state != MatchState.PLAYING) return
        takeAnswers()
        onTick()
        if (state != MatchState.PLAYING || ticks % 20 != 0) return
        cheerRecords()
        left--
        if (left <= 0) return onTimeUp()
        if (left <= 5 || left == 10 || left == 30) {
            tell("<red>残り${left}秒")
            sound(Sound.BLOCK_NOTE_BLOCK_HAT, 1.5f)
        }
        onSecond()
    }

    private var errors = 0

    /** An error in one game must not stop the others; the match is closed after too many. */
    internal fun guard(run: () -> Unit) {
        try {
            run()
        } catch (e: Exception) {
            plugin.logger.log(Level.SEVERE, "${spec.id} でエラーが発生しました", e)
            if (++errors == 20) {
                tell("<red>エラーが続いたため試合を中止しました")
                state = MatchState.ENDED
                endAge = age + 40
            }
        }
    }

    // ---------------------------------------------------------------- death

    /** Lethal damage, falling out or a game rule. Credits whoever hit [g] last. */
    fun kill(g: Gamer, by: Gamer? = null, silent: Boolean = false) {
        if (state != MatchState.PLAYING || !g.alive || g.respawning) return
        val killer = (by ?: gamers[g.lastHitBy].takeIf { ticks - g.lastHitTick < 200 })?.takeIf { it !== g }
        g.deaths++
        killer?.let { it.kills++ }
        g.lastHitBy = null
        val p = g.player
        world.spawnParticle(Particle.CLOUD, p.location.add(0.0, 1.0, 0.0), 20, 0.3, 0.5, 0.3, 0.05)
        world.playSound(p.location, Sound.ENTITY_PLAYER_HURT, 1f, 0.8f)
        if (!silent) {
            tell(
                if (killer != null) "<red>${g.name}</red> <gray>は</gray> <yellow>${killer.name}</yellow> <gray>に倒された"
                else "<red>${g.name}</red> <gray>は${if (respawns) "やられた" else "脱落した"}",
            )
            killer?.player?.let { it.playSound(it.location, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f) }
        }
        guard { onDeath(g, killer) }
    }

    /** Out for good: spectates until the end. */
    fun eliminate(g: Gamer) {
        if (!g.alive) return
        g.alive = false
        g.outAt = ticks
        g.respawning = false
        val p = g.player
        if (spec.record?.source == Record.Source.SURVIVAL) recordOf(g)?.let { submit(g, it) }
        toSpectator(p)
        p.showTitle(titleOf("<red><bold>脱落!", "<gray>残り${alive.size}人", 0, 40))
        checkEnd()
    }

    private fun toSpectator(p: Player) {
        val here = p.location
        Snapshots.reset(p, GameMode.SPECTATOR)
        if (here.y < voidY + 1) p.teleport(spectate)
    }

    /** Back at [to] with a fresh kit after [seconds]. */
    fun respawn(g: Gamer, seconds: Int, to: () -> Location) {
        fun back() {
            if (g.id !in gamers || !g.alive || state != MatchState.PLAYING) return
            g.respawning = false
            val p = g.player
            Snapshots.reset(p, mode)
            p.teleport(to())
            p.velocity = org.bukkit.util.Vector()
            p.noDamageTicks = 40
            kit(p, g)
        }
        if (seconds <= 0) return back()
        g.respawning = true
        toSpectator(g.player)
        g.player.showTitle(titleOf("<red>やられた!", "<gray>${seconds}秒後に復活", 0, 40))
        later(seconds * 20) { guard { back() } }
    }

    /** Ends the match when one side is left. */
    protected open fun checkEnd() {
        if (state != MatchState.PLAYING) return
        val rest = alive
        when {
            rest.isEmpty() -> finish(emptyList())
            coop || started == 1 -> {}
            sides.isNotEmpty() -> rest.mapNotNull { it.team }.distinct().singleOrNull()?.let { finish(it) }
            rest.size == 1 -> finish(rest)
        }
    }

    // ---------------------------------------------------------------- end

    fun finish(side: Side) = finish(gamers.values.filter { it.team === side }, "${side.label}の勝利!")

    /** Best score wins; ties share the win. Without any score, the survivors win. */
    fun finishByScore() {
        if (sides.isNotEmpty()) {
            val best = sides.maxOf { it.score }
            val top = sides.filter { it.score == best }
            return if (top.size == 1) finish(top[0]) else finish(emptyList(), "引き分け!")
        }
        val best = gamers.values.maxOfOrNull { it.score } ?: 0
        finish(if (best > 0) gamers.values.filter { it.score == best } else alive)
    }

    fun finish(winners: Collection<Gamer>, headline: String? = null) {
        if (state != MatchState.PLAYING) return
        state = MatchState.ENDED
        asked.toList().forEach { closeAnswer(it) }
        endAge = age + plugin.config.getInt("result-seconds", 8).coerceAtLeast(1) * 20
        tasks.clear()
        result = SessionResult(places(winners), maxOf(0, ticks - freeze * 20) * 50L)
        val text = headline ?: when {
            winners.isEmpty() -> "勝者なし!"
            winners.size <= 3 -> winners.joinToString("、") { it.name } + " の勝利!"
            else -> "${winners.size}人の勝利!"
        }
        gamers.values.forEach { g ->
            val won = g in winners
            g.player.showTitle(titleOf(if (won) "<gold><bold>勝利!" else "<gray>試合終了", "<yellow>$text", 5, 80))
            plugin.stats.record(g.id, g.name, spec.id, won)
        }
        plugin.stats.saveAsync()
        tell("<gold><bold>$text")
        if (spec.record != null) gamers.values.forEach { g -> guard { recordOf(g)?.let { submit(g, it) } } }
        gamers.values.sortedByDescending { it.score }.filter { it.score > 0 }.take(3).forEachIndexed { i, g -> tell("<yellow>${i + 1}位</yellow> ${g.name} <gray>${g.score}点") }
        if (session == null) tell("<click:run_command:'/${spec.id}'><green>[もう一度遊ぶ]</green></click>  <click:run_command:'/jg'><aqua>[ほかのゲーム]</aqua></click>" + if (spec.record == null) "" else "  <click:run_command:'/arcade best ${spec.id}'><gold>[記録ランキング]</gold></click>")
        askForRating()
        sound(Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f)
        repeat(4) { i -> later(i * 20 + 1) { winners.forEach { g -> if (g.id in gamers) firework(g.player.location, Color.YELLOW) } } }
    }

    // ---------------------------------------------------------------- personal bests

    private val submitted = HashSet<UUID>()
    private val cheered = HashSet<UUID>()

    /** Counts [value] as [g]'s result of this match, once. Tells them how it compares to their best. */
    protected fun submit(g: Gamer, value: Long, p: Player = g.player) {
        val record = spec.record ?: return
        if (!submitted.add(g.id)) return
        val old = plugin.stats.best(g.id, spec.id)
        val top = plugin.stats.champion(spec)
        if (old != null && !record.better(value, old)) {
            val gap = kotlin.math.abs(value - old)
            p.sendMessage(mm("<gray>今回 <white>${record.show(value)}</white> ／ 自己ベスト <white>${record.show(old)}</white>" + if (gap == 0L) " <yellow>タイ記録!" else " <red>あと${record.show(gap)}!"))
            return
        }
        plugin.stats.setBest(g.id, g.name, spec, value)
        plugin.stats.saveAsync()
        p.sendMessage(mm(if (old == null) "<gold><bold>★ 初記録!</bold> <white>${record.show(value)}" else "<gold><bold>★ 自己ベスト更新!</bold> <gray>${record.show(old)} → <yellow><bold>${record.show(value)}"))
        p.playSound(p.location, Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f)
        if (top == null || record.better(value, top.second)) {
            tell("<gradient:gold:yellow><bold>♛ サーバー新記録!</bold></gradient> <yellow>${g.name}</yellow> <white>${record.show(value)}" + if (top == null) "" else " <gray>(これまで: ${top.first} ${record.show(top.second)})")
        }
    }

    /** During the match: the moment somebody passes their best. */
    private fun cheerRecords() {
        val record = spec.record?.takeIf { it.live && it.source != Record.Source.GAME } ?: return
        for (g in active) {
            if (g.id in cheered) continue
            val best = plugin.stats.best(g.id, spec.id) ?: continue
            if (recordOf(g)?.let { record.better(it, best) } != true) continue
            cheered += g.id
            g.player.showTitle(titleOf("", "<gold><bold>★ 自己ベスト更新中! ★", 0, 30))
            g.player.playSound(g.player.location, Sound.BLOCK_NOTE_BLOCK_BELL, 1f, 1.6f)
        }
    }

    /** One click at the end tells which games are worth keeping; see `/arcade feedback`. */
    /** What decides between those who neither won nor were eliminated. */
    protected open fun standing(g: Gamer): Double = g.score.toDouble()

    /** Winners, then whoever stayed in longer, then [standing]. Teams, and everybody in cooperative games, share a place. */
    private fun places(winners: Collection<Gamer>): List<List<UUID>> {
        val all = gamers.values.toList()
        if (coop) return listOf(all.map { it.id })
        val order = compareByDescending<Gamer> { it in winners }.let { won ->
            if (sides.isNotEmpty()) won.thenByDescending { it.team?.score ?: 0 }
            else won.thenByDescending { if (it.alive) Int.MAX_VALUE else it.outAt }.thenByDescending { standing(it) }
        }
        val places = ArrayList<MutableList<Gamer>>()
        for (g in all.sortedWith(order)) {
            if (places.lastOrNull()?.let { order.compare(it[0], g) == 0 } == true) places.last() += g else places += mutableListOf(g)
        }
        return places.map { place -> place.map { it.id } }
    }

    private fun askForRating() {
        fun vote(face: String, value: Int) = mm(face).clickEvent(
            ClickEvent.callback { audience ->
                val p = audience as? Player ?: return@callback
                plugin.stats.rate(p.uniqueId, spec.id, value)
                plugin.stats.saveAsync()
                p.sendMessage(mm("<gray>ありがとうございます! 「${spec.title}」の評価を受け取りました"))
            },
        )
        val question = mm("<gray>このゲームはどうでしたか？ ").append(vote("<green>[👍 おもしろい]", 1)).append(mm(" ")).append(vote("<red>[👎 いまいち]", -1))
        world.players.forEach { it.sendMessage(question) }
    }

    fun close() {
        state = MatchState.ENDED
        context.entry.matches -= this
        val spawn = JunkGamesSdk.get().getSpawn()
        gamers.values.map { it.player }.toList().forEach { p ->
            gamers.remove(p.uniqueId)
            release(p)
            p.teleport(spawn)
        }
        plugin.discard(world)
        session?.let { told ->
            session = null
            told(result)
        }
    }

    // ---------------------------------------------------------------- helpers

    fun tell(text: String) = mm(text).let { c -> world.players.forEach { it.sendMessage(c) } }
    fun bar(text: String) = mm(text).let { c -> world.players.forEach { it.sendActionBar(c) } }
    fun sound(sound: Sound, pitch: Float = 1f, volume: Float = 1f) = world.players.forEach { it.playSound(it.location, sound, volume, pitch) }
    fun title(main: String, sub: String = "", fadeIn: Int = 0, stay: Int = 30) = titleOf(main, sub, fadeIn, stay).let { t -> world.players.forEach { it.showTitle(t) } }

    fun titleOf(main: String, sub: String, fadeIn: Int, stay: Int): Title =
        Title.title(mm(main), mm(sub), Title.Times.times(Duration.ofMillis(fadeIn * 50L), Duration.ofMillis(stay * 50L), Duration.ofMillis(250)))

    fun Player.effect(type: PotionEffectType, seconds: Int, level: Int = 1) =
        addPotionEffect(PotionEffect(type, if (seconds < 0) PotionEffect.INFINITE_DURATION else seconds * 20, level - 1, true, false, true))

    fun firework(l: Location, color: Color) {
        world.spawn(l, Firework::class.java) { f ->
            f.fireworkMeta = f.fireworkMeta.apply {
                power = 0
                addEffect(FireworkEffect.builder().withColor(color).withFade(Color.WHITE).with(FireworkEffect.Type.BALL).build())
            }
        }
    }

    /** Adds points and shows it to the player. */
    fun Gamer.point(n: Int = 1, why: String = "") {
        score += n
        player.sendActionBar(mm(if (n >= 0) "<green>+$n $why" else "<red>$n $why"))
        player.playSound(player.location, if (n >= 0) Sound.ENTITY_EXPERIENCE_ORB_PICKUP else Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 1f)
    }

    /** The usual sidebar lines of score games. */
    protected fun ranking(unit: String = "点", count: Int = 8): List<String> =
        gamers.values.sortedByDescending { it.score }.take(count).map { "<white>${it.name}</white> <yellow>${it.score}$unit" }

    protected fun sideScores(): List<String> = sides.map { "${it.label} <white>${it.score}" }

    // ---------------------------------------------------------------- scoreboard

    /** Name tags can be hidden from everyone by setting this before the start. */
    protected var hideNames = false

    /** A part of the match with a time limit of its own: a question, a vote, a fuse. [rest] in ticks; the bar is full when it starts. */
    protected class Phase(val label: String, val rest: Int)

    /** Asked for all the time, shown in a boss bar. */
    protected open fun phase(): Phase? = null
    /** False when the match ends by its rounds, so that only the last seconds of its time limit matter. */
    protected open val showsTotal: Boolean get() = true
    protected open val clockName: String get() = "残り時間"

    private val phaseClock = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.GREEN, BossBar.Overlay.PROGRESS)
    private var phaseSpan = 0
    private var phaseRest = 0
    private var phaseLabel = ""
    private var countdownSpan = 0

    private fun waitingBar(text: String, part: Float, color: BossBar.Color) {
        phaseClock.name(mm(text)).progress(part.coerceIn(0f, 1f)).color(color)
        gamers.values.forEach { it.player.showBossBar(phaseClock) }
    }

    private fun drawPhase() {
        val now = if (state == MatchState.PLAYING) phase()?.takeIf { it.rest > 0 } else null
        if (now == null) {
            phaseLabel = ""
            return gamers.values.forEach { it.player.hideBossBar(phaseClock) }
        }
        if (now.label != phaseLabel || now.rest > phaseRest) phaseSpan = now.rest
        phaseLabel = now.label
        phaseRest = now.rest
        val seconds = (now.rest + 19) / 20
        val part = now.rest.toFloat() / phaseSpan
        phaseClock.name(mm("<white>${now.label}</white> ${if (seconds <= 5) "<red>" else "<yellow>"}<bold>${if (seconds < 60) "${seconds}秒" else time(seconds)}"))
        phaseClock.progress(part.coerceIn(0f, 1f))
        phaseClock.color(if (seconds <= 5) BossBar.Color.RED else if (part <= 0.5f) BossBar.Color.YELLOW else BossBar.Color.GREEN)
        gamers.values.forEach { it.player.showBossBar(phaseClock) }
    }

    private val clock = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.GREEN, BossBar.Overlay.PROGRESS)
    private var span = 0
    private var lastLeft = 0

    /** The time left, on top of the screen. Games may set [left] to something else for another phase, or far away for none. */
    private fun drawClock() {
        if (left !in lastLeft - 1..lastLeft) span = left
        lastLeft = left
        guard { drawPhase() }
        if (state != MatchState.PLAYING || left > 3600 || !showsTotal && left > 30) return gamers.values.forEach { it.player.hideBossBar(clock) }
        val seconds = maxOf(0, left)
        val part = (seconds.toFloat() / maxOf(1, span)).coerceIn(0f, 1f)
        clock.name(mm("<white>$clockName ${if (seconds <= 10) "<red>" else "<yellow>"}<bold>${time(seconds)}"))
        clock.progress(part)
        clock.color(if (seconds <= 10) BossBar.Color.RED else if (part <= 0.5f) BossBar.Color.YELLOW else BossBar.Color.GREEN)
        gamers.values.forEach { it.player.showBossBar(clock) }
    }

    private fun drawBoards() {
        for (g in gamers.values) {
            val board = boards.getOrPut(g.id) {
                Bukkit.getScoreboardManager().newScoreboard.also { b ->
                    b.registerNewObjective("arcade", Criteria.DUMMY, mm("<gold><bold>${spec.title}")).apply {
                        displaySlot = DisplaySlot.SIDEBAR
                        numberFormat(NumberFormat.blank())
                    }
                    g.player.scoreboard = b
                }
            }
            val lines = ArrayList<String>()
            if (state == MatchState.WAITING) {
                lines += "<gray>参加者 <white>${gamers.size}/${spec.max}"
            } else {
                if (!respawns) lines += "<gray>生存者 <white>${alive.size}人"
                guard { lines += sidebar(g) }
            }
            spec.record?.let { r ->
                plugin.stats.best(g.id, spec.id)?.let { lines.add(if (state == MatchState.WAITING) minOf(1, lines.size) else 0, "<gray>自己ベスト ${if (g.id in cheered) "<gold>更新中!" else "<white>${r.show(it)}"}") }
            }
            val objective = board.getObjective("arcade")!!
            for (i in 0 until 15) {
                val line = lines.getOrNull(i)
                if (line == null) board.resetScores("line$i")
                else objective.getScore("line$i").apply {
                    score = 15 - i
                    customName(mm(line))
                }
            }
            if (state != MatchState.WAITING) drawTeams(board)
        }
    }

    private fun drawTeams(board: Scoreboard) {
        for (g in gamers.values) {
            val name = g.team?.dye?.name ?: "FFA"
            val team = board.getTeam(name) ?: board.registerNewTeam(name).apply {
                g.team?.let { color(it.dye.text) }
                setAllowFriendlyFire(true)
                if (hideNames) setOption(BoardTeam.Option.NAME_TAG_VISIBILITY, BoardTeam.OptionStatus.NEVER)
            }
            if (!team.hasEntry(g.name)) team.addEntry(g.name)
        }
    }

    companion object {
        const val LOBBY_Y = 200
        const val GUIDE_ITEM = "<yellow>遊び方を見る <gray>(右クリック)"
        const val LEAVE_ITEM = "<red>退出する <gray>(右クリック)"
    }
}
