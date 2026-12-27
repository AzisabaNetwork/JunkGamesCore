package net.azisaba.jg.core.session

import net.azisaba.jg.core.command.msg
import net.azisaba.jg.core.hub.Hub
import net.azisaba.jg.core.server.DataFile
import net.azisaba.jg.sdk.Leaderboard
import net.azisaba.jg.sdk.SessionResult
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.title.Title
import org.bukkit.Bukkit
import org.bukkit.Sound
import org.bukkit.entity.Player
import java.io.File
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.logging.Level

/**
 * Sessions: up to [size] people who go from match to match together and collect points. Between two matches they
 * decide what comes next, by [Mode]. Whoever comes later joins a session with room and plays from the next match on.
 *
 * Everything changes on the global thread only; [of] may be asked from any thread.
 */
class Sessions(private val hub: Hub) {
    enum class Mode(val label: String, val text: String) {
        VOTE("投票で選ぶ", "3つの候補から投票。ほかのゲームも提案できる"),
        ROLL("おまかせルーレット", "次のゲームは毎回ランダム"),
    }

    enum class Phase { GATHERING, DECIDED, PLAYING, RESULT, AGAIN, VOTE }

    class Member(val id: UUID, val name: String) {
        var points = 0
    }

    /** @property yes who agrees, the one who proposed it included */
    class Proposal(val game: Hub.Entry, val by: Member) {
        val yes = linkedSetOf(by.id)
    }

    class Session(val mode: Mode) {
        val members = LinkedHashMap<UUID, Member>()
        var phase = Phase.GATHERING
        /** Left of [phase]; negative when it does not end by time. */
        var seconds = -1
        var span = 1
        val ready = HashSet<UUID>()
        /** What is played, or was played last. */
        var game: Hub.Entry? = null
        val playing = HashSet<UUID>()
        val again = HashMap<UUID, Boolean>()
        var options: List<Hub.Entry> = emptyList()
        val votes = HashMap<UUID, String>()
        val proposals = LinkedHashMap<String, Proposal>()
        val recent = ArrayDeque<String>()
        /** Members who have the page of the session on the screen; it follows what happens. */
        val viewing: MutableSet<UUID> = HashSet()
        var match = 0
        var failures = 0
        /** Decisions in a row nobody took part in. */
        var idle = 0
        var acted = false
        val bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS)

        val online: List<Player> get() = members.keys.mapNotNull { Bukkit.getPlayer(it) }
        val standings: List<Member> get() = members.values.sortedByDescending { it.points }
    }

    private class Total(val name: String, val points: Long, val matches: Int)

    private val plugin get() = hub.core.plugin
    private val config get() = plugin.config
    private val mm = MiniMessage.miniMessage()
    private val pages = SessionPages(hub, this)
    private val sessions = ArrayList<Session>()
    private val byPlayer = ConcurrentHashMap<UUID, Session>()
    private val totals = ConcurrentHashMap<UUID, Total>()
    private lateinit var file: DataFile
    private lateinit var scoring: Scoring

    val size: Int get() = config.getInt("session.size", 8).coerceIn(1, 100)
    val open: List<Session> get() = sessions.filter { it.members.size < size }

    /** How many have to agree to a proposal. */
    fun needed(s: Session): Int = if (config.getString("session.proposal-needs", "majority") == "all") s.members.size else s.members.size / 2 + 1

    fun start(io: java.util.concurrent.Executor) {
        file = DataFile(File(plugin.dataFolder, "sessions.yml"), io)
        val yml = file.load()
        for (key in yml.getKeys(false)) {
            val id = runCatching { UUID.fromString(key) }.getOrNull() ?: continue
            totals[id] = Total(yml.getString("$key.name") ?: "?", yml.getLong("$key.points"), yml.getInt("$key.matches"))
        }
        scoring = Scoring(config.getDouble("session.points-per-minute", 100.0), config.getDouble("session.first-place", 1.6))
        hub.addLeaderboard(
            Leaderboard(plugin, "session_points", mm.deserialize("<yellow>セッション総合ポイント")) {
                totals.entries.sortedByDescending { it.value.points }.take(10).map { (id, t) -> Leaderboard.Place(id, t.name, mm.deserialize("<aqua>${t.points}pt")) }
            },
        )
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { hub.global { sessions.toList().forEach { s -> guard(s) { tick(s) } } } }, 20, 20)
    }

    fun of(p: Player): Session? = byPlayer[p.uniqueId]

    /** One broken session must not stop the others. */
    private fun guard(s: Session, run: () -> Unit) = try {
        run()
    } catch (e: Exception) {
        plugin.logger.log(Level.SEVERE, "セッションでエラーが発生しました", e)
        s.members.keys.toList().forEach { id -> remove(s, id) }
    }

    // ---------------------------------------------------------------- coming and going

    /** With the party, when [p] leads one that fits in. */
    fun join(p: Player, mode: Mode) {
        if (of(p) != null) return pages.show(p)
        if (hub.isBusy(p)) return p.msg("<red>今のゲームを抜けてから参加してください")
        val party = hub.parties.of(p)?.takeIf { it.leader == p.uniqueId }?.online.orEmpty().filter { it != p && !hub.isBusy(it) }
        val group = (listOf(p) + party).take(size)
        val s = sessions.filter { it.mode == mode && it.members.size + group.size <= size }
            .maxWithOrNull(compareBy({ it.phase == Phase.GATHERING }, { it.members.size }))
            ?: Session(mode).also { sessions += it }
        for (m in group) {
            s.members[m.uniqueId] = Member(m.uniqueId, m.name)
            byPlayer[m.uniqueId] = s
            tell(s, "<yellow>${m.name}</yellow> <gray>がセッションに入りました (${s.members.size}/$size)")
        }
        if (s.phase == Phase.GATHERING) {
            if (s.members.size >= size) phase(s, Phase.GATHERING, 3)
            else if (s.members.size > 1) phase(s, Phase.GATHERING, config.getInt("session.gather-seconds", 30))
        } else group.forEach { it.msg(if (s.phase == Phase.PLAYING) "<gray>今の試合が終わったら、次のゲームから参加できます" else "<gray>次のゲームから参加できます") }
        group.forEach { pages.show(it) }
        refresh(s)
    }

    /** Whether there was a session to leave. The match is not touched. */
    fun leave(p: Player): Boolean {
        val s = of(p) ?: return false
        remove(s, p.uniqueId)
        return true
    }

    private fun remove(s: Session, id: UUID) {
        val m = s.members.remove(id) ?: return
        byPlayer.remove(id, s)
        listOf(s.ready, s.playing, s.viewing).forEach { it -= id }
        pages.forget(id)
        s.votes -= id
        s.again -= id
        s.proposals.values.forEach { it.yes -= id }
        s.proposals.values.removeIf { it.by.id == id }
        Bukkit.getPlayer(id)?.let {
            it.hideBossBar(s.bar)
            it.msg("<gray>セッションを抜けました <white>(${m.points}pt)")
        }
        tell(s, "<yellow>${m.name}</yellow> <gray>がセッションを抜けました (${s.members.size}/$size)")
        when {
            s.members.isEmpty() -> sessions -= s
            s.phase == Phase.GATHERING && s.members.size == 1 -> phase(s, Phase.GATHERING, -1)
            // the match goes on without a session to tell: its players are gone
            s.phase == Phase.PLAYING && s.playing.isEmpty() -> {
                s.match++
                next(s)
            }
        }
        refresh(s)
    }

    // ---------------------------------------------------------------- the course of a session

    private fun phase(s: Session, phase: Phase, seconds: Int) {
        s.phase = phase
        s.seconds = seconds
        s.span = maxOf(1, seconds)
    }

    private fun tick(s: Session) {
        s.members.keys.filter { Bukkit.getPlayer(it) == null }.forEach { remove(s, it) }
        // whoever went somewhere else is not with us any more
        for (p in s.online) {
            val inside = s.phase == Phase.PLAYING && p.uniqueId in s.playing
            val gone = if (inside) s.game?.session?.inside?.invoke(p) == false else hub.isInGame(p)
            if (gone) remove(s, p.uniqueId)
        }
        if (s.members.isEmpty()) return
        drawBar(s)
        when (s.phase) {
            Phase.GATHERING -> if (s.ready.size == s.members.size) return next(s)
            Phase.AGAIN -> if (s.again.size == s.members.size || false in s.again.values) return answered(s)
            // votes for a proposal do not end the vote: it is waiting for the others
            Phase.VOTE -> if (s.votes.size == s.members.size) return count(s)
            Phase.PLAYING -> return
            else -> {}
        }
        if (s.seconds < 0 || s.seconds-- > 0) return
        when (s.phase) {
            Phase.GATHERING -> next(s)
            Phase.DECIDED -> play(s)
            Phase.RESULT -> askAgain(s)
            Phase.AGAIN -> answered(s)
            Phase.VOTE -> count(s)
            Phase.PLAYING -> {}
        }
    }

    /** Games that work with as many players as there are now. */
    fun playable(s: Session): List<Hub.Entry> {
        val excluded = config.getStringList("session.excluded-games")
        return hub.entries().filter { it.id !in excluded && it.session?.players?.contains(s.members.size) == true }
    }

    /** [count] games not played lately, from different categories as far as possible. */
    private fun draw(s: Session, count: Int): List<Hub.Entry> {
        val all = playable(s).shuffled()
        val fresh = all.filter { it.id !in s.recent }.ifEmpty { all }
        val picked = fresh.distinctBy { it.categories.first() }.take(count)
        return (picked + fresh.filter { it !in picked } + all.filter { it !in fresh }).take(count)
    }

    private fun next(s: Session) {
        if (s.members.isEmpty()) return
        s.playing.clear()
        s.again.clear()
        s.votes.clear()
        s.proposals.clear()
        s.acted = false
        s.options = draw(s, if (s.mode == Mode.VOTE) 3 else 1)
        if (s.options.isEmpty()) {
            tell(s, "<red>この人数で遊べるゲームがありません")
            return phase(s, Phase.RESULT, 15)
        }
        if (s.mode == Mode.ROLL) return decide(s, s.options.first(), "ルーレットの結果")
        phase(s, Phase.VOTE, config.getInt("session.vote-seconds", 30))
        prompt(s, "<yellow>次のゲームを決めよう! ", "[投票する]")
    }

    /** Puts the page on every screen, and into the chat for those who close it. */
    private fun prompt(s: Session, text: String, link: String) {
        for (p in s.online) {
            p.sendMessage(mm.deserialize(text).append(pages.link("<green>$link")))
            p.playSound(p.location, Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 1.2f)
            pages.show(p)
        }
    }

    private fun decide(s: Session, game: Hub.Entry, why: String) {
        s.game = game
        phase(s, Phase.DECIDED, 3)
        val title = Title.title(game.name, mm.deserialize("<gray>$why"), Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofMillis(200)))
        for (p in s.online) {
            // whoever still looks at the death screen could not be moved
            if (p.isDead) p.spigot().respawn()
            p.closeDialog()
            pages.forget(p)
            p.showTitle(title)
            p.playSound(p.location, Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.4f)
        }
        s.viewing.clear()
        s.online.forEach { it.sendMessage(mm.deserialize("<gold>次のゲーム: ").append(game.name)) }
    }

    private fun play(s: Session) {
        val game = s.game ?: return next(s)
        val start = game.session
        // somebody may have left since
        if (start == null || s.members.size !in start.players) return next(s)
        val players = s.online
        val match = ++s.match
        s.playing += players.map { it.uniqueId }
        phase(s, Phase.PLAYING, -1)
        s.recent.remove(game.id)
        s.recent.addLast(game.id)
        while (s.recent.size > RECENT) s.recent.removeFirst()
        players.forEach { it.hideBossBar(s.bar) }
        val started = try {
            start.start(players) { result -> hub.global { if (s.match == match && s in sessions) guard(s) { finished(s, game, result) } } }
        } catch (e: Exception) {
            plugin.logger.log(Level.SEVERE, "${game.id} をセッションで始められませんでした", e)
            false
        }
        if (started) {
            s.failures = 0
            return players.forEach { hub.introduce(it, game) }
        }
        s.match++
        s.playing.clear()
        s.game = null
        tell(s, "<red>ゲームを始められませんでした。別のゲームを選びます")
        phase(s, Phase.RESULT, if (++s.failures < 3) 3 else 20)
    }

    private fun finished(s: Session, game: Hub.Entry, result: SessionResult) {
        s.playing.clear()
        val points = scoring.points(result)
        phase(s, Phase.RESULT, 4)
        if (points.isEmpty()) {
            tell(s, "<yellow>試合が中止になったため、ポイントはありません")
            s.game = null
            return
        }
        val minutes = result.playedMillis / 1000
        tell(s, "<gold><bold>セッションの結果</bold> <gray>(プレイ時間 ${minutes / 60}分${minutes % 60}秒)")
        var place = 1
        for (tied in result.places) {
            for (id in tied) {
                val m = s.members[id] ?: continue
                val won = points.getValue(id)
                m.points += won
                totals.compute(id) { _, old -> Total(m.name, (old?.points ?: 0) + won, (old?.matches ?: 0) + 1) }
                tell(s, "<yellow>${place}位</yellow> <white>${m.name} <green>+${won}pt</green> <gray>(合計 ${m.points}pt)")
            }
            place += tied.size
        }
        file.save(totals.entries.associate { (id, t) -> id.toString() to mapOf("name" to t.name, "points" to t.points, "matches" to t.matches) })
    }

    /** The same game goes on only if everybody wants it. */
    private fun askAgain(s: Session) {
        val game = s.game
        if (game == null || game.session?.players?.contains(s.members.size) != true) return next(s)
        s.again.clear()
        s.acted = false
        phase(s, Phase.AGAIN, config.getInt("session.again-seconds", 12))
        prompt(s, "<yellow>もう一度同じゲームをする? <gray>全員が賛成したときだけ続けます ", "[答える]")
    }

    private fun answered(s: Session) {
        val game = s.game
        if (idle(s)) return
        if (game != null && s.again.size == s.members.size && s.again.values.all { it }) return decide(s, game, "全員一致でもう一度!")
        next(s)
    }

    private fun count(s: Session) {
        if (idle(s)) return
        // the approval of the last second
        s.proposals.values.firstOrNull { it.yes.size >= needed(s) }?.let { return decide(s, it.game, "${it.by.name} さんの提案") }
        val counts = s.votes.values.groupingBy { it }.eachCount()
        val best = counts.values.maxOrNull() ?: 0
        // the number of players may have changed since
        val game = s.options.filter { (counts[it.id] ?: 0) == best && s.members.size in it.session!!.players }.randomOrNull() ?: return next(s)
        decide(s, game, if (best == 0) "投票がなかったのでランダム" else "${best}票で決定")
    }

    /** A session of people who are away ends. */
    private fun idle(s: Session): Boolean {
        s.idle = if (s.acted) 0 else s.idle + 1
        if (s.idle < IDLE) return false
        tell(s, "<yellow>誰も選ばなかったので、セッションを終了しました")
        s.members.keys.toList().forEach { remove(s, it) }
        return true
    }

    // ---------------------------------------------------------------- clicks

    /** Buttons of [SessionPages]; global thread. */
    fun click(p: Player, action: String, value: String, query: String) {
        val s = of(p)
        when (action) {
            "open" -> return pages.show(p)
            "join" -> return Mode.entries.firstOrNull { it.name == value }?.let { join(p, it) } ?: pages.show(p)
        }
        if (s == null) return p.closeDialog()
        when (action) {
            "close" -> {
                s.viewing -= p.uniqueId
                p.closeDialog()
            }
            "leave" -> {
                p.closeDialog()
                leave(p)
            }
            "ready" -> if (s.phase == Phase.GATHERING) {
                if (!s.ready.add(p.uniqueId)) s.ready -= p.uniqueId
                refresh(s)
            }
            "yes", "no" -> if (s.phase == Phase.AGAIN) {
                s.acted = true
                s.again[p.uniqueId] = action == "yes"
                refresh(s)
            }
            "vote" -> if (s.phase == Phase.VOTE && s.options.any { it.id == value }) {
                s.acted = true
                s.votes[p.uniqueId] = value
                refresh(s)
            }
            "propose" -> if (s.phase == Phase.VOTE) pages.propose(p, s)
            "category" -> if (s.phase == Phase.VOTE) pages.choose(p, s, value, playable(s).filter { value in it.categories })
            "find" -> if (s.phase == Phase.VOTE) pages.choose(p, s, "「$query」の検索結果", playable(s).filter { hub.menu.matches(it, query, p) })
            "suggest" -> if (s.phase == Phase.VOTE) suggest(p, s, value)
            "approve" -> if (s.phase == Phase.VOTE) s.proposals[value]?.let { proposal ->
                s.acted = true
                if (!proposal.yes.add(p.uniqueId)) proposal.yes -= p.uniqueId
                approved(s, proposal)
            }
        }
        // too late for that, or done: what is on now
        if (action in setOf("ready", "yes", "no", "vote", "approve", "suggest", "propose", "category", "find") && p.uniqueId !in s.viewing && s.phase != Phase.DECIDED && s.phase != Phase.PLAYING && (s.phase != Phase.VOTE || !pages.choosing(p))) pages.show(p)
    }

    private fun suggest(p: Player, s: Session, id: String) {
        val game = playable(s).firstOrNull { it.id == id } ?: return p.msg("<red>今の人数ではそのゲームを遊べません")
        s.acted = true
        val same = s.proposals[id]
        if (same == null) {
            if (s.options.any { it.id == id }) {
                s.votes[p.uniqueId] = id
                p.msg("<gray>候補にあるゲームなので、投票しました")
                pages.show(p)
                return refresh(s)
            }
            // one at a time: the last idea counts
            s.proposals.values.removeIf { it.by.id == p.uniqueId }
            s.proposals[id] = Proposal(game, s.members.getValue(p.uniqueId))
            for (o in s.online) {
                o.sendMessage(mm.deserialize("<yellow>${p.name}</yellow> <gray>の提案: ").append(game.name).append(Component.space()).append(pages.link("<green>[賛成する]")))
                o.playSound(o.location, Sound.BLOCK_NOTE_BLOCK_BELL, 1f, 1.4f)
            }
        } else same.yes += p.uniqueId
        pages.show(p)
        approved(s, s.proposals.getValue(id))
    }

    private fun approved(s: Session, proposal: Proposal) {
        if (proposal.yes.size >= needed(s)) decide(s, proposal.game, "${proposal.by.name} さんの提案") else refresh(s)
    }

    // ---------------------------------------------------------------- showing

    /** Draws the page again for everyone who has it open. */
    private fun refresh(s: Session) = s.online.filter { it.uniqueId in s.viewing }.forEach { pages.show(it) }

    fun tell(s: Session, text: String) = mm.deserialize(text).let { c -> s.online.forEach { it.sendMessage(c) } }

    private fun drawBar(s: Session) {
        val left = maxOf(0, s.seconds)
        val text = when (s.phase) {
            Phase.GATHERING -> "<light_purple>セッション参加者を募集中 <white>${s.members.size}/${size}人" + if (s.seconds >= 0) " <yellow>開始まで ${left}秒" else ""
            Phase.DECIDED -> "<light_purple>まもなく始まります"
            Phase.RESULT -> "<light_purple>結果発表"
            Phase.AGAIN -> "<light_purple>もう一度同じゲームをする? <yellow>あと ${left}秒"
            Phase.VOTE -> "<light_purple>次のゲームに投票 <white>${s.votes.size}/${s.members.size}人 <yellow>あと ${left}秒"
            Phase.PLAYING -> "<light_purple>試合が終わるのを待っています"
        }
        s.bar.name(mm.deserialize(text))
        s.bar.progress(if (s.seconds < 0) 1f else (left.toFloat() / s.span).coerceIn(0f, 1f))
        for (p in s.online) if (s.phase == Phase.PLAYING && p.uniqueId in s.playing) p.hideBossBar(s.bar) else p.showBossBar(s.bar)
    }

    private companion object {
        /** So many games are not offered again right away. */
        const val RECENT = 10
        const val IDLE = 4
    }
}
