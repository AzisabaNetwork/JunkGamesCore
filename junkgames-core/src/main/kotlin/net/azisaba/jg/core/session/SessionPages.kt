package net.azisaba.jg.core.session

import io.papermc.paper.registry.data.dialog.ActionButton
import net.azisaba.jg.core.hub.Hub
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.entity.Player
import java.util.UUID

/** The dialogs of a session. One page that follows its phase, and the search for a game to propose. */
class SessionPages(private val hub: Hub, private val sessions: Sessions) {
    private val mm = MiniMessage.miniMessage()
    private val menu get() = hub.menu
    private val choosing = HashSet<UUID>()

    /** Looking for a game to propose: not to be interrupted by votes of the others. */
    fun choosing(p: Player) = p.uniqueId in choosing

    fun forget(p: Player) = forget(p.uniqueId)
    fun forget(id: UUID) {
        choosing -= id
    }

    fun link(text: String): Component = menu.link(mm.deserialize(text), "s-open")

    private fun button(text: String, action: String, value: String = "", tip: Component? = null) = menu.button(mm.deserialize(text), "s-$action", value, tip)
    private fun button(text: Component, action: String, value: String, tip: Component?) = menu.button(text, "s-$action", value, tip)

    fun show(p: Player) {
        choosing -= p.uniqueId
        val s = sessions.of(p) ?: return entrance(p)
        val buttons = ArrayList<ActionButton>()
        var columns = 1
        val text = when (s.phase) {
            Sessions.Phase.GATHERING -> {
                buttons += button(if (p.uniqueId in s.ready) "<gray>準備OK! <white>(取り消す)" else "<green><bold>今すぐ始めたい", "ready")
                "<white>${sessions.size}人そろうか、2人以上で少し待つと始まります\n<gray>全員が「今すぐ始めたい」を押せば、すぐに始まります <white>(${s.ready.size}/${s.members.size})"
            }
            Sessions.Phase.AGAIN -> {
                val mine = s.again[p.uniqueId]
                buttons += button((if (mine == true) "<green>✔ " else "<green>") + "もう一度やる", "yes")
                buttons += button((if (mine == false) "<yellow>✔ " else "<yellow>") + "ほかのゲームにする", "no")
                columns = 2
                "<white>もう一度 <green>${name(s.game)}</green> をしますか?\n<gray>全員が賛成したときだけ続けます <white>(賛成 ${s.again.values.count { it }}/${s.members.size})"
            }
            Sessions.Phase.VOTE -> {
                for (o in s.options) {
                    val mine = s.votes[p.uniqueId] == o.id
                    val label = mm.deserialize(if (mine) "<green>✔ " else "").append(o.name).append(mm.deserialize(" <white>${s.votes.values.count { it == o.id }}票"))
                    buttons += button(label, "vote", o.id, lines(o, p))
                }
                for (proposal in s.proposals.values) {
                    val mine = p.uniqueId in proposal.yes
                    val label = mm.deserialize(if (mine) "<green>✔ " else "<light_purple>提案 ").append(proposal.game.name).append(mm.deserialize(" <white>賛成 ${proposal.yes.size}/${sessions.needed(s)}"))
                    buttons += button(label, "approve", proposal.game.id, mm.deserialize("<yellow>${proposal.by.name} の提案").appendNewline().append(lines(proposal.game, p)))
                }
                buttons += button("<aqua>ほかのゲームを提案する", "propose", tip = Component.text("賛成が${sessions.needed(s)}人になれば、そのゲームに決まります"))
                "<white>次のゲームを選んでください\n<gray>ボタンに触れると、どんなゲームか見られます"
            }
            Sessions.Phase.PLAYING -> "<white>今は <green>${name(s.game)}</green> の試合中です\n<gray>終わったら、次のゲームから参加できます"
            else -> "<white>まもなく次に進みます"
        }
        buttons += button("<red>セッションを抜ける", "leave")
        s.viewing += p.uniqueId
        val ranks = s.standings.withIndex().joinToString("\n") { (i, m) -> "<gold>${i + 1}. " + (if (m.id == p.uniqueId) "<green>" else "<white>") + "${m.name} <aqua>${m.points}pt" }
        menu.show(p, "セッション ・ ${s.mode.label}", listOf(mm.deserialize(text), mm.deserialize(ranks)), buttons, menu.button(Component.text("閉じる"), "s-close"), columns)
    }

    private fun name(game: Hub.Entry?) = game?.let { menu.text(it.name) }?.let { mm.escapeTags(it) } ?: "ゲーム"
    private fun lines(e: Hub.Entry, p: Player) = Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), e.about(p))

    /** For those who are in no session yet. */
    private fun entrance(p: Player) {
        val party = hub.parties.of(p)?.takeIf { it.leader == p.uniqueId }?.members?.size
        val buttons = Sessions.Mode.entries.map { mode ->
            val people = sessions.open.filter { it.mode == mode }.sumOf { it.members.size }
            button("<green>${mode.label}" + if (people > 0) " <yellow>${people}人が参加中" else "", "join", mode.name, Component.text(mode.text))
        }
        val body = "<white>最大${sessions.size}人で、いろいろなゲームを続けて遊びます\n<gray>長く遊ぶほど、順位が高いほどポイントが増えます\n<gray>途中からでも、1人でも参加できます" +
            if (party != null) "\n<yellow>パーティーの ${party}人で参加します" else ""
        menu.show(p, "セッション", listOf(mm.deserialize(body)), buttons, menu.button(Component.text("戻る"), "home"), 1)
    }

    fun propose(p: Player, s: Sessions.Session) {
        val categories = sessions.playable(s).flatMap { e -> e.categories.map { it to e } }.groupBy({ it.first }, { it.second })
        val buttons = categories.map { (c, list) -> button("<aqua>${mm.escapeTags(c)} <gray>${list.size}", "category", c) } + button("<white>検索する", "find")
        away(p, s)
        menu.show(p, "ゲームを提案", listOf(mm.deserialize("<white>${s.members.size}人で遊べるゲームから選べます")), buttons, back(), 2, search = true)
    }

    fun choose(p: Player, s: Sessions.Session, title: String, games: List<Hub.Entry>) {
        away(p, s)
        menu.show(
            p, title, if (games.isEmpty()) listOf(mm.deserialize("<gray>今の人数で遊べるゲームは見つかりませんでした")) else emptyList(),
            games.map { button(it.name, "suggest", it.id, lines(it, p)) }, menu.button(Component.text("戻る"), "s-propose"), 2,
        )
    }

    private fun away(p: Player, s: Sessions.Session) {
        s.viewing -= p.uniqueId
        choosing += p.uniqueId
    }

    private fun back() = menu.button(Component.text("戻る"), "s-open")
}
