package net.azisaba.jg.sdk

import org.bukkit.entity.Player
import java.util.UUID

/**
 * A game that can be played in sessions, where the same few people go from match to match and collect
 * points. Implementing this is all it takes: the game is then voted for, proposed and drawn like any other,
 * and its points come from [SessionResult] alone.
 */
interface SessionGame : IJunkGame {
    /** How many can play one match. */
    val sessionPlayers: IntRange

    /**
     * Starts a match for exactly [players], who are in the lobby, and closed to everybody else. Main thread.
     * [finished] has to be called once, on any thread, when the match is over and the players are back.
     *
     * @return false when no match can be started now; [finished] must not be called then
     */
    fun startSession(players: List<Player>, finished: (SessionResult) -> Unit): Boolean
}

/**
 * @property places who came in where, best first; those who share a place are in the same list. Empty when the
 *   match was called off. Players who left are not in it.
 * @property playedMillis how long was really played, without waiting: points are given by time
 */
class SessionResult(val places: List<List<UUID>>, val playedMillis: Long) {
    companion object {
        /** No points for anybody. */
        val CANCELLED = SessionResult(emptyList(), 0)
    }
}
