package net.azisaba.jg.plugin.arcade

import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player

/** `/arcade <list|stats|best|top|start|stop|feedback>` — declared in plugin.yml. */
class ArcadeCommand(private val plugin: Arcade) : TabExecutor {
    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        val player = sender as? Player
        val admin = sender.hasPermission("junkarcade.admin")
        val game = args.getOrNull(1)?.let { id -> plugin.games.firstOrNull { it.spec.id == id } }
        when (args.getOrNull(0) ?: "list") {
            "list" -> plugin.games.groupBy { it.spec.category }.forEach { (category, games) ->
                sender.sendRichMessage(
                    "<gold>$category</gold><gray>: " + games.joinToString(" / ") { "<click:run_command:'/${it.spec.id}'><yellow>${it.spec.title}</yellow></click>" },
                )
            }
            "stats" -> {
                player ?: return true
                val played = plugin.games.filter { plugin.stats.plays(player.uniqueId, it.spec.id) > 0 }
                if (played.isEmpty()) sender.sendRichMessage("<gray>まだ1回も遊んでいません")
                played.forEach {
                    val id = it.spec.id
                    sender.sendRichMessage("<yellow>${it.spec.title}</yellow> <gray>${plugin.stats.wins(player.uniqueId, id)}勝 / ${plugin.stats.plays(player.uniqueId, id)}戦")
                }
            }
            "best" -> {
                val record = game?.spec?.record
                if (game != null && record != null) {
                    sender.sendRichMessage("<gold>${game.spec.title}<gray>の記録ランキング")
                    val all = plugin.stats.ranked(game.spec)
                    if (all.isEmpty()) sender.sendRichMessage("<gray>まだ記録がありません。最初の1人になろう!")
                    all.take(10).forEachIndexed { i, (_, name, value) -> sender.sendRichMessage("<yellow>${i + 1}.</yellow> $name <white>${record.show(value)}") }
                    val mine = player?.let { plugin.stats.best(it.uniqueId, game.spec.id) } ?: return true
                    sender.sendRichMessage("<gray>あなた: <white>${record.show(mine)} <gray>(${all.count { record.better(it.third, mine) } + 1}位)")
                    return true
                }
                player ?: return true
                val mine = plugin.games.mapNotNull { g -> g.spec.record?.let { r -> plugin.stats.best(player.uniqueId, g.spec.id)?.let { Triple(g.spec, r, it) } } }
                if (mine.isEmpty()) sender.sendRichMessage("<gray>まだ自己ベストがありません")
                mine.forEach { (spec, r, value) ->
                    val first = plugin.stats.champion(spec)?.second == value
                    sender.sendRichMessage("<click:run_command:'/arcade best ${spec.id}'><yellow>${spec.title}</yellow> <white>${r.show(value)}</white></click>" + if (first) " <gold>♛" else "")
                }
            }
            "top" -> {
                sender.sendRichMessage("<gold>勝利数ランキング<gray>（${game?.spec?.title ?: "全ゲーム"}）")
                plugin.stats.top(game?.spec?.id).forEachIndexed { i, (name, wins) -> sender.sendRichMessage("<yellow>${i + 1}.</yellow> $name <gray>${wins}勝") }
            }
            "feedback" -> {
                if (!admin) return true.also { sender.sendRichMessage("<red>権限がありません") }
                val rated = plugin.games.map { it.spec to plugin.stats.ratings(it.spec.id) }.filter { (_, r) -> r.first + r.second > 0 }
                sender.sendRichMessage(if (rated.isEmpty()) "<gray>まだ評価がありません" else "<gold>ゲームの評価 <gray>（👍 / 👎）")
                rated.sortedByDescending { (_, r) -> r.first - r.second }.forEach { (spec, r) -> sender.sendRichMessage("<yellow>${spec.title}</yellow> <green>${r.first}</green> <gray>/</gray> <red>${r.second}") }
            }
            "start", "stop" -> {
                if (!admin) return true.also { sender.sendRichMessage("<red>権限がありません") }
                val match = game?.matches?.firstOrNull() ?: player?.let { plugin.matchOf(it) }
                    ?: return true.also { sender.sendRichMessage("<red>対象の試合がありません") }
                if (args[0] == "stop") match.close() else match.forceStart()
            }
            else -> return false
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, label: String, args: Array<String>): List<String> = when (args.size) {
        1 -> listOf("list", "stats", "best", "top") + if (sender.hasPermission("junkarcade.admin")) listOf("start", "stop", "feedback") else emptyList()
        2 -> if (args[0] == "best") plugin.games.filter { it.spec.record != null }.map { it.spec.id } else if (args[0] in setOf("top", "start", "stop")) plugin.games.map { it.spec.id } else emptyList()
        else -> emptyList()
    }.filter { it.startsWith(args.last(), true) }
}
