package net.azisaba.jg.plugin.arcade

/** What a personal best means in a game. Values are plain numbers; times are milliseconds. */
class Record(
    val source: Source,
    /** The smaller, the better. */
    val lowest: Boolean = false,
    /** Whether players may see during the match that they are ahead of their best; also counts when leaving early. */
    val live: Boolean = true,
    val show: (Long) -> String,
) {
    enum class Source {
        /** The score at the end. */
        SCORE,

        /** How long somebody stayed in. */
        SURVIVAL,

        /** The game tells, by [Match.recordOf] or [Match.submit]. */
        GAME,
    }

    fun better(new: Long, old: Long) = if (lowest) new < old else new > old

    companion object {
        fun points(unit: String, live: Boolean = true) = Record(Source.SCORE, live = live) { "$it$unit" }
        fun time() = Record(Source.GAME, lowest = true, show = ::duration)
        fun survival() = Record(Source.SURVIVAL, show = ::duration)

        fun duration(millis: Long): String = if (millis < 60_000) "%.2f秒".format(millis / 1000.0) else "%d分%05.2f秒".format(millis / 60_000, millis % 60_000 / 1000.0)
    }
}
