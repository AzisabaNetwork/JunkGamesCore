package net.azisaba.jg.plugin.parkour

import io.papermc.paper.scoreboard.numbers.NumberFormat
import org.bukkit.Bukkit
import org.bukkit.Statistic
import org.bukkit.entity.Player
import org.bukkit.scoreboard.Criteria
import org.bukkit.scoreboard.DisplaySlot
import org.bukkit.scoreboard.Scoreboard
import org.bukkit.scoreboard.Team

/**
 * The sidebar of a player in the parkour worlds. Each player gets their own
 * scoreboard, which also holds a team that turns off collisions.
 */
class StatusBoard(private val plugin: ParkourGame, private val player: Player, private val user: User) {
    private val scoreboard: Scoreboard = Bukkit.getScoreboardManager().newScoreboard
    private val objective = scoreboard.registerNewObjective("parkour", Criteria.DUMMY, legacy("§9§lA§r§bzisaba §9§lN§r§betwork")).apply {
        numberFormat(NumberFormat.blank())
    }

    private data class Line(val setting: BoardLine?, val score: Int, val ja: String, val en: String, val value: (Player, User) -> Any)

    private val lines = listOf(
        Line(null, 10, " ", " ") { _, _ -> "" },
        Line(BoardLine.TRACEUR, 9, "§bトレイサー§7: §f\$value", "§bTraceur§7: §f\$value") { p, _ -> p.name },
        Line(BoardLine.UPDATE_RANK, 8, "§bUpdateランク§7: §f\$value", "§bUpdate Rank§7: §f\$value") { _, u -> u.updateRank },
        Line(BoardLine.EXTEND_RANK, 7, "§bExtendランク§7: §f\$value", "§bExtend Rank§7: §f\$value") { _, u -> u.extendRank },
        Line(BoardLine.JUMPS, 6, "§bジャンプ数§7: §f\$value", "§bJumps§7: §f\$value") { p, _ -> p.getStatistic(Statistic.JUMP) },
        Line(BoardLine.COINS, 5, "§b所持コイン数§7: §f\$value", "§bCoins§7: §f\$value") { _, u -> u.coins },
        Line(BoardLine.TIME_PLAYED, 4, "§b総プレイ時間§7: §f\$valueh", "§bTime Played§7: §f\$valueh") { p, _ -> p.getStatistic(Statistic.PLAY_ONE_MINUTE) / 72000 },
        Line(BoardLine.ONLINE_PLAYERS, 3, "§b接続プレイヤー数§7: §f\$value", "§bOnline Players§7: §f\$value") { _, _ -> Bukkit.getOnlinePlayers().size },
        Line(BoardLine.PING, 2, "§b遅延§7: §f\$valuems", "§bPing§7: §f\$valuems") { p, _ -> p.ping },
        Line(null, 1, "", "") { _, _ -> "" },
    )

    /** Text of each shown line by score (to center the address). */
    private val texts = HashMap<Int, String>()

    init {
        scoreboard.registerNewTeam("nocollision").apply {
            setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER)
            addEntry(player.name)
        }
        player.scoreboard = scoreboard
        reload()
    }

    /** Rebuilds the sidebar from the settings. */
    fun reload() {
        scoreboard.entries.filter { it.startsWith("line") }.forEach { scoreboard.resetScores(it) }
        if (user.board[BoardLine.SCOREBOARD] != true) {
            objective.displaySlot = null
            return
        }
        lines.forEach { render(it) }
        renderAddress()
        objective.displaySlot = DisplaySlot.SIDEBAR
    }

    fun update(setting: BoardLine) {
        if (user.board[BoardLine.SCOREBOARD] != true) return
        lines.firstOrNull { it.setting == setting }?.let { render(it) }
        renderAddress()
    }

    fun updateAll() = reload()

    /** Restores the server's main scoreboard. */
    fun remove() {
        objective.displaySlot = null
        if (player.scoreboard === scoreboard) player.scoreboard = Bukkit.getScoreboardManager().mainScoreboard
    }

    private fun render(line: Line) {
        val entry = "line${line.score}"
        if (line.setting != null && user.board[line.setting] != true) {
            scoreboard.resetScores(entry)
            texts.remove(line.score)
            return
        }
        val text = player.tr(line.ja, line.en).replace("\$value", line.value(player, user).toString())
        texts[line.score] = text
        objective.getScore(entry).apply {
            score = line.score
            customName(legacy(text))
        }
    }

    /** The server address, centered under the other lines. */
    private fun renderAddress() {
        val address = plugin.config.getString("server-address", "azisaba.net").orEmpty()
        if (user.board[BoardLine.SERVER_ADDRESS] != true || address.isEmpty()) {
            scoreboard.resetScores("line0")
            return
        }
        val width = (2..9).mapNotNull { texts[it] }.maxOfOrNull { text ->
            stripCodes(text).sumOf { c -> if (c.code > 0xFF && c !in '｡'..'ﾟ') 2.5 else 1.0 }.toInt()
        } ?: 0
        val spaces = " ".repeat(maxOf(width - address.length, 0) / 2)
        objective.getScore("line0").apply {
            score = 0
            customName(legacy("$spaces§b$address"))
        }
    }
}
