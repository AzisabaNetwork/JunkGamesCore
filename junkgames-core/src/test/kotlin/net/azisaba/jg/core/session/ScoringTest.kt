package net.azisaba.jg.core.session

import net.azisaba.jg.sdk.SessionResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class ScoringTest {
    private val scoring = Scoring()
    private val ids = List(8) { UUID(0, it.toLong()) }

    private fun ranked(n: Int, minutes: Int) = scoring.points(SessionResult(ids.take(n).map { listOf(it) }, minutes * 60_000L))

    @Test
    fun `the pot grows with time and nothing else`() {
        for (n in 1..8) for (minutes in listOf(1, 3, 20, 40)) assertEquals(100.0 * minutes * n, ranked(n, minutes).values.sum().toDouble(), n.toDouble(), "$n players, $minutes min")
    }

    @Test
    fun `two short games are worth one long game`() {
        val short = ranked(8, 20)
        ranked(8, 40).forEach { (id, points) -> assertEquals(points.toDouble(), short.getValue(id) * 2.0, 1.0) }
    }

    @Test
    fun `a better place always gets more and nobody goes empty`() {
        for (n in 2..8) {
            val points = ranked(n, 5).values.toList()
            assertTrue(points.zipWithNext().all { (a, b) -> a > b }, "$points")
            assertTrue(points.last() > 0)
        }
    }

    @Test
    fun `ties get the same out of the same pot`() {
        val points = scoring.points(SessionResult(listOf(ids.subList(0, 4), ids.subList(4, 8)), 10 * 60_000L))
        assertEquals(1, ids.take(4).map { points[it] }.toSet().size)
        assertTrue(points.getValue(ids[0]) > points.getValue(ids[7]))
        assertEquals(8000.0, points.values.sum().toDouble(), 8.0)
    }

    @Test
    fun `a cancelled match gives nothing`() = assertTrue(scoring.points(SessionResult.CANCELLED).isEmpty())
}
