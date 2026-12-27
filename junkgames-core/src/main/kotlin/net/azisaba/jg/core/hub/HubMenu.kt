package net.azisaba.jg.core.hub

import io.papermc.paper.connection.PlayerGameConnection
import io.papermc.paper.dialog.Dialog
import io.papermc.paper.event.player.PlayerCustomClickEvent
import io.papermc.paper.registry.data.dialog.ActionButton
import io.papermc.paper.registry.data.dialog.DialogBase
import io.papermc.paper.registry.data.dialog.DialogBase.DialogAfterAction
import io.papermc.paper.registry.data.dialog.action.DialogAction
import io.papermc.paper.registry.data.dialog.body.DialogBody
import io.papermc.paper.registry.data.dialog.input.DialogInput
import io.papermc.paper.registry.data.dialog.type.DialogType
import net.azisaba.jg.core.command.msg
import net.kyori.adventure.key.Key
import net.kyori.adventure.nbt.api.BinaryTagHolder
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.`object`.ObjectContents
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.Sound
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import java.text.Normalizer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The menu of the server, made of dialogs: games by category with search and details, parties and
 * rankings. Every button is a custom click `junkgames:menu` with an action `a` and a value `v`, so
 * nothing has to be remembered between pages, and the quick actions key (G) and the pause menu, whose
 * dialogs are fixed at startup by the QuickMenu plugin, can send the same clicks.
 */
class HubMenu(private val hub: Hub) : Listener {
    private val mm = MiniMessage.miniMessage()

    // ---------------------------------------------------------------- clicks

    @EventHandler
    fun onClick(e: PlayerCustomClickEvent) {
        if (e.identifier != KEY) return
        val p = (e.commonConnection as? PlayerGameConnection)?.player ?: return
        val view = e.dialogResponseView ?: return
        val action = view.getText("a") ?: return
        val value = view.getText("v").orEmpty()
        val query = view.getText("q").orEmpty()
        p.scheduler.run(hub.core.plugin, { hub.global { click(p, action, value, query) } }, null)
    }

    private fun click(p: Player, action: String, value: String, query: String) {
        if (action != "guide") reading -= p.uniqueId
        if (action.startsWith("s-")) return hub.sessions.click(p, action.substring(2), value, query)
        hub.sessions.of(p)?.viewing?.remove(p.uniqueId)
        when (action) {
            "home" -> home(p)
            "category" -> category(p, value)
            "search" -> search(p, query)
            "game" -> hub.entries().firstOrNull { it.id == value }?.let { game(p, it) } ?: home(p)
            "join" -> close(p) { hub.entries().firstOrNull { it.id == value }?.connect?.invoke(p) }
            "guide" -> {
                val entry = hub.entries().firstOrNull { it.id == value.substringBefore(':') } ?: return
                p.playSound(p.location, Sound.ITEM_BOOK_PAGE_TURN, 0.8f, 1.1f)
                guide(p, entry, value.substringAfter(':').toIntOrNull() ?: 0)
            }
            "done" -> close(p) { p.playSound(p.location, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.4f) }
            "random" -> close(p) {
                // where somebody is already waiting, if possible
                val free = hub.entries().filterNot { it.isPlaying(p) }
                (free.filter { it.waiting() > 0 }.ifEmpty { free }).randomOrNull()?.connect?.invoke(p)
            }
            "leave" -> close(p) { p.performCommand("leave") }
            "party" -> party(p)
            "invite" -> {
                Bukkit.getPlayer(UUID.fromString(value))?.let { hub.parties.invite(p, it) } ?: p.msg("<red>もうオンラインではありません")
                party(p)
            }
            "accept", "decline" -> close(p) { hub.parties.answer(p, runCatching { Bukkit.getPlayer(UUID.fromString(value)) }.getOrNull(), action == "accept") }
            "partyleave" -> close(p) { hub.parties.leave(p, "が抜けました") }
            "rankings" -> rankings(p)
            "ranking" -> ranking(p, value)
            "chest" -> close(p) { JunkGamesMenu(hub, p) }
        }
    }

    private fun close(p: Player, then: () -> Unit) {
        p.closeDialog()
        then()
    }

    // ---------------------------------------------------------------- pages

    fun home(p: Player) {
        val entries = hub.entries()
        val waiting = entries.filter { it.waiting() > 0 }.sortedByDescending { it.waiting() }.take(4)
        val buttons = ArrayList<ActionButton>()
        val people = hub.sessions.open.sumOf { it.members.size }
        buttons += button(mm.deserialize("<gold><bold>セッション</bold>" + if (hub.sessions.of(p) != null) " <green>参加中" else if (people > 0) " <yellow>${people}人が参加中" else ""), "s-open", tip = Component.text("最大${hub.sessions.size}人で続けて遊び、ポイントを競います"))
        waiting.forEach { buttons += button(mm.deserialize("<yellow>▶ 募集中 ").append(it.name).append(mm.deserialize(" <white>${it.waiting()}人")), "join", it.id, tip = Component.text("クリックですぐ参加")) }
        hub.entriesByCategory().forEach { (category, list) ->
            val playing = list.sumOf { it.playerCount() }
            buttons += button(mm.deserialize("<aqua>${esc(category)} <gray>${list.size}" + if (playing > 0) " <green>● $playing" else ""), "category", category)
        }
        buttons += button(mm.deserialize("<light_purple>おまかせで参加"), "random", tip = Component.text("誰かが待っているゲームを優先します"))
        val party = hub.parties.of(p)
        buttons += button(mm.deserialize("<green>パーティー" + if (party == null) "" else " <gray>${party.members.size}人"), "party")
        if (hub.leaderboards.isNotEmpty()) buttons += button(mm.deserialize("<gold>ランキング"), "rankings")
        if (hub.isBusy(p)) buttons += button(mm.deserialize("<red>今のゲームから抜ける"), "leave")
        buttons += button(mm.deserialize("<white>検索する"), "search", tip = Component.text("上の欄に入れた文字で探します"))
        val text = "<white>オンライン <green>${Bukkit.getOnlinePlayers().size}人</green>　プレイ中 <green>${entries.sumOf { it.playerCount() }}人"
        show(p, "JunkGames", listOf(DialogBody.plainMessage(mm.deserialize(text), WIDTH)), buttons, search = true)
    }

    fun category(p: Player, category: String) =
        list(p, category, hub.entriesByCategory()[category].orEmpty(), "このカテゴリーのゲームは今はありません")

    private fun search(p: Player, query: String) {
        if (plain(query).isEmpty()) return home(p)
        list(p, "「$query」の検索結果", hub.entries().filter { matches(it, query, p) }, "見つかりませんでした")
    }

    fun matches(e: Hub.Entry, query: String, p: Player): Boolean = plain(query).let { wanted -> wanted in plain(text(e.name)) || wanted in e.id || e.about(p).any { wanted in plain(text(it)) } }

    private fun list(p: Player, title: String, entries: List<Hub.Entry>, none: String) {
        val buttons = entries.map { e ->
            val state = if (e.waiting() > 0) " <yellow>募集中 ${e.waiting()}人" else if (e.playerCount() > 0) " <green>● ${e.playerCount()}" else ""
            button(e.name.append(mm.deserialize(state)), "game", e.id, tip = Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), e.about(p)))
        }
        show(p, title, if (entries.isEmpty()) listOf(DialogBody.plainMessage(Component.text(none))) else emptyList(), buttons, back = "home", search = true, searchButton = true)
    }

    fun game(p: Player, e: Hub.Entry) {
        val lines = Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), e.about(p))
        val icon = DialogBody.item(org.bukkit.inventory.ItemStack(e.favicon)).description(DialogBody.plainMessage(lines, WIDTH - 40)).showTooltip(false).build()
        val waiting = if (e.waiting() > 0) "<yellow>${e.waiting()}人が参加者を待っています" else "<gray>今は待っている人がいません。最初の1人になれます"
        val party = hub.parties.of(p)
        val buttons = arrayListOf(
            if (e.isPlaying(p)) button(mm.deserialize("<gray>参加中です"), "home")
            else button(mm.deserialize("<green><bold>参加する" + if (party != null && party.leader == p.uniqueId) " <gray>(パーティー ${party.members.size}人で)" else ""), "join", e.id),
        )
        if (e.guide.isNotEmpty()) buttons += button(mm.deserialize("<yellow>遊び方を見る"), "guide", "${e.id}:0")
        hub.leaderboards.firstOrNull { it.id == e.id }?.let { buttons += button(mm.deserialize("<gold>記録ランキング"), "ranking", it.id) }
        show(p, text(e.name), listOf(icon, DialogBody.plainMessage(mm.deserialize(waiting), WIDTH)), buttons, back = "category" to e.categories.first(), columns = 1)
    }

    // ---------------------------------------------------------------- guide

    /** Players with a guide on the screen. */
    private val reading: MutableSet<UUID> = ConcurrentHashMap.newKeySet()

    fun isReading(p: Player) = p.uniqueId in reading

    fun forget(p: Player) {
        reading -= p.uniqueId
    }

    fun dismiss(p: Player) {
        forget(p)
        p.closeDialog()
    }

    /**
     * One page of a game's guide, like the first start of an app: a picture, a heading, a sentence, and
     * dots for where one is. The buttons stay in the same place on every page, so that one can click through.
     */
    fun guide(p: Player, e: Hub.Entry, number: Int) {
        val pages = e.guide.ifEmpty { return }
        val i = number.coerceIn(pages.indices)
        val page = pages[i]
        val dots = pages.indices.joinToString(" ") { if (it == i) "<green>●</green>" else "<dark_gray>●</dark_gray>" }
        // always the same number of lines, or the buttons would jump
        val lines = (text(page.text).length + LINE - 1) / LINE
        val body = Component.text().append(page.text).append(Component.text("\n".repeat(maxOf(0, 3 - lines)))).build()
        val last = i == pages.lastIndex
        if (last) hub.markSeen(p, e.id)
        val inside = e.isPlaying(p)
        val buttons = listOf(
            // on the first page it is only there to keep the other one in its place
            if (i == 0) button(mm.deserialize("<dark_gray>← 前へ"), "guide", "${e.id}:0", width = HALF) else button(mm.deserialize("<white>← 前へ"), "guide", "${e.id}:${i - 1}", width = HALF),
            when {
                !last -> button(mm.deserialize("<green>次へ →"), "guide", "${e.id}:${i + 1}", width = HALF)
                inside -> button(mm.deserialize("<green><bold>はじめる!"), "done", width = HALF)
                else -> button(mm.deserialize("<green><bold>参加する!"), "join", e.id, width = HALF)
            },
        )
        val base = base("${text(e.name)}の遊び方").body(
            listOf(
                DialogBody.item(org.bukkit.inventory.ItemStack(page.icon)).showDecorations(false).showTooltip(false).build(),
                DialogBody.plainMessage(Component.text().append(page.heading).decorate(TextDecoration.BOLD).color(NamedTextColor.YELLOW).build(), WIDTH),
                DialogBody.plainMessage(body, WIDTH),
                DialogBody.plainMessage(mm.deserialize(dots), WIDTH),
            ),
        ).build()
        // Escape does the same as this button
        val exit = if (inside) button(Component.text(if (last) "閉じる" else "スキップ"), "done") else button(Component.text("戻る"), "game", e.id)
        reading += p.uniqueId
        p.showDialog(Dialog.create { it.empty().base(base).type(DialogType.multiAction(buttons, exit, 2)) })
    }

    fun party(p: Player) {
        val party = hub.parties.of(p)
        val leader = party == null || party.leader == p.uniqueId
        val body = if (party == null) "<gray>友だちを招待すると、あなたがゲームに入ったときに一緒に移動します"
        else party.online.joinToString("\n", "<green>メンバー\n") { "<white>${it.name}" + if (it.uniqueId == party.leader) " <gold>♛" else "" }
        val buttons = ArrayList<ActionButton>()
        if (leader) Bukkit.getOnlinePlayers().filter { it != p && it.uniqueId !in party?.members.orEmpty() }.sortedBy { it.name }.take(40).forEach {
            val asked = it.uniqueId in party?.invited.orEmpty()
            buttons += button(head(it.uniqueId, it.name).append(Component.text(" ${it.name}", if (asked) NamedTextColor.GRAY else NamedTextColor.WHITE)), "invite", it.uniqueId.toString(), tip = Component.text(if (asked) "返事を待っています" else "クリックで招待"))
        }
        if (party != null) buttons += button(mm.deserialize("<red>パーティーを抜ける"), "partyleave")
        show(p, "パーティー", listOf(DialogBody.plainMessage(mm.deserialize(body), WIDTH)), buttons, back = "home")
    }

    /** On screen when [to] is free, and always in the chat. */
    fun invitation(from: Player, to: Player) {
        val id = from.uniqueId.toString()
        to.sendMessage(
            mm.deserialize("<yellow>${from.name}</yellow> からパーティーに誘われました ")
                .append(mm.deserialize("<green>[参加する]").clickEvent(ClickEvent.custom(KEY, payload("accept", id))))
                .append(Component.space())
                .append(mm.deserialize("<red>[断る]").clickEvent(ClickEvent.custom(KEY, payload("decline", id)))),
        )
        if (hub.isBusy(to)) return
        val base = base("パーティーの招待").body(listOf(DialogBody.plainMessage(head(from.uniqueId, from.name).append(mm.deserialize(" <yellow>${from.name}</yellow> と一緒に遊びますか？")), WIDTH))).build()
        to.showDialog(Dialog.create { it.empty().base(base).type(DialogType.confirmation(button(mm.deserialize("<green>参加する"), "accept", id), button(mm.deserialize("<red>断る"), "decline", id))) })
    }

    private fun rankings(p: Player) = show(
        p, "ランキング", emptyList(),
        hub.leaderboards.map { b -> button(b.title, "ranking", b.id, tip = b.top().firstOrNull()?.let { Component.text("1位 ${it.name} ").append(it.value) } ?: Component.text("まだ記録がありません")) },
        back = "home",
    )

    private fun ranking(p: Player, id: String) {
        val board = hub.leaderboards.firstOrNull { it.id == id } ?: return rankings(p)
        val top = board.top().take(10)
        var body: Component = if (top.isEmpty()) mm.deserialize("<gray>まだ記録がありません。最初の1人になろう!") else Component.empty()
        top.forEachIndexed { i, place ->
            if (i > 0) body = body.appendNewline()
            val color = listOf("gold", "gray", "#cd7f32").getOrElse(i) { "white" }
            body = body.append(mm.deserialize("<$color>${i + 1}位 ")).append(head(place.id, place.name)).append(mm.deserialize(if (place.id == p.uniqueId) " <green>" else " <white>").append(Component.text(place.name))).append(Component.text("  ")).append(place.value)
        }
        val play = hub.entries().firstOrNull { it.id == id }?.let { listOf(button(mm.deserialize("<green>このゲームで遊ぶ"), "game", id)) }.orEmpty()
        show(p, text(board.title), listOf(DialogBody.plainMessage(body, WIDTH)), play, back = "rankings", columns = 1)
    }

    // ---------------------------------------------------------------- parts

    /** The page stays until the server answers; [close] or the next page replaces it. */
    private fun base(title: String) = DialogBase.builder(Component.text(title)).canCloseWithEscape(true).pause(false).afterAction(DialogAfterAction.NONE)

    private fun show(p: Player, title: String, body: List<DialogBody>, buttons: List<ActionButton>, back: Any? = null, columns: Int = 2, search: Boolean = false, searchButton: Boolean = false) {
        val base = base(title).body(body)
        if (search) base.inputs(listOf(DialogInput.text("q", Component.text("ゲームを探す")).width(WIDTH).labelVisible(true).maxLength(30).build()))
        val all = if (searchButton) buttons + button(mm.deserialize("<white>検索する"), "search") else buttons
        val exit = when (back) {
            null -> ActionButton.builder(Component.text("閉じる")).width(BUTTON).build()
            is Pair<*, *> -> button(Component.text("戻る"), back.first as String, back.second as String)
            else -> button(Component.text("戻る"), back as String)
        }
        open(p, base, all, exit, columns)
    }

    /** A page of another part of the hub, in the same looks. */
    fun show(p: Player, title: String, body: List<Component>, buttons: List<ActionButton>, exit: ActionButton, columns: Int, search: Boolean = false) {
        val base = base(title).body(body.map { DialogBody.plainMessage(it, WIDTH) })
        if (search) base.inputs(listOf(DialogInput.text("q", Component.text("ゲームを探す")).width(WIDTH).labelVisible(true).maxLength(30).build()))
        open(p, base, buttons, exit, columns)
    }

    private fun open(p: Player, base: DialogBase.Builder, buttons: List<ActionButton>, exit: ActionButton, columns: Int) {
        val type = if (buttons.isEmpty()) DialogType.notice(exit) else DialogType.multiAction(buttons, exit, columns)
        p.showDialog(Dialog.create { it.empty().base(base.build()).type(type) })
    }

    /** The same as a [button], for the chat. */
    fun link(text: Component, action: String): Component = text.clickEvent(ClickEvent.custom(KEY, payload(action, "")))

    fun button(label: Component, action: String, value: String = "", tip: Component? = null, width: Int = BUTTON): ActionButton =
        ActionButton.create(label, tip, width, DialogAction.customClick(KEY, payload(action, value)))

    private fun payload(action: String, value: String) = BinaryTagHolder.binaryTagHolder("{a:${quote(action)},v:${quote(value)}}")
    private fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /** The face of a player inside of a text. */
    private fun head(id: UUID, name: String): Component = Component.`object`(ObjectContents.playerHead(hub.skins.of(id, name))).color(NamedTextColor.WHITE)

    private fun esc(s: String) = mm.escapeTags(s)
    fun text(c: Component) = PlainTextComponentSerializer.plainText().serialize(c)

    /** For searching: width, case, and hiragana or katakana do not matter. */
    private fun plain(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC).trim().lowercase().map { if (it in 'ァ'..'ヶ') it - 0x60 else it }.joinToString("")

    companion object {
        val KEY = Key.key("junkgames", "menu")
        private const val WIDTH = 300
        private const val BUTTON = 160
        private const val HALF = 120

        /** Japanese letters in a line of [WIDTH]. */
        private const val LINE = 32
    }
}
