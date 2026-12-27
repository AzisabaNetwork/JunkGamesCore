package net.azisaba.jg.core.session

import net.azisaba.jg.sdk.SessionResult
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Points of a match. Every minute puts [perMinute] points per player into the pot, whatever is played, so an hour
 * of short games is worth as much as an hour of long ones; the places only decide how the pot is shared.
 *
 * @property first what the winner gets, as a multiple of the average. The last one gets as much less, and the
 *   places between lie on a line.
 */
class Scoring(private val perMinute: Double = 100.0, first: Double = 1.6) {
    private val first = first.coerceIn(1.0, 2.0)

    fun points(result: SessionResult): Map<UUID, Int> {
        val n = result.places.sumOf { it.size }
        val average = perMinute * result.playedMillis / 60_000.0
        val points = LinkedHashMap<UUID, Int>()
        var place = 0
        for (tied in result.places) {
            // those who share a place share what their places are worth together
            val middle = place + (tied.size - 1) / 2.0
            val share = if (n == 1) 1.0 else first - 2 * (first - 1) * middle / (n - 1)
            tied.forEach { points[it] = (average * share).roundToInt() }
            place += tied.size
        }
        return points
    }
}
