package net.azisaba.jg.plugin.arcade

import net.azisaba.jg.plugin.arcade.games.GateOp
import net.azisaba.jg.plugin.arcade.games.GateOp.Kind
import net.azisaba.jg.plugin.arcade.games.PinPuzzle
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GamesTest {
    /** Ids become commands, world names and config keys. */
    @Test
    fun `ids are unique and usable as commands`() {
        assertEquals(GAMES.size, GAMES.map { it.id }.toSet().size)
        GAMES.forEach { assertTrue(it.id.matches(Regex("[a-z][a-z0-9]*")), it.id) }
    }

    @Test
    fun `player counts and time limits make sense`() {
        GAMES.forEach {
            assertTrue(it.min in 1..it.max, it.id)
            assertTrue(it.seconds >= 10, it.id)
            assertTrue(it.rules.isNotEmpty(), it.id)
        }
    }

    @Test
    fun `weighted never leaves the list`() {
        val list = listOf(1 to "a", 0 to "never", 3 to "b")
        val seen = (1..500).map { list.weighted() }.toSet()
        assertEquals(setOf("a", "b"), seen)
    }

    @Test
    fun `gates change a crowd as they say`() {
        assertEquals(20, GateOp(Kind.TIMES, 2).apply(10))
        assertEquals(5, GateOp(Kind.DIVIDE, 2).apply(11))
        assertEquals(0, GateOp(Kind.ADD, -30).apply(10))
        assertEquals(GateOp.MAX, GateOp(Kind.TIMES, 3).apply(9000))
        // shooting turns a loss into a gain, but does not touch factors
        assertEquals("+1", GateOp(Kind.ADD, -4).shot(5).label)
        assertEquals(GateOp(Kind.DIVIDE, 2), GateOp(Kind.DIVIDE, 2).shot(5))
    }

    /** Every puzzle handed out can be solved, by following its own solution. */
    @Test
    fun `pin puzzles are solvable`() {
        repeat(200) { i ->
            val puzzle = PinPuzzle.random(3 + i % 5)
            val pulled = IntArray(3)
            var water = 0
            val dropped = puzzle.solution()!!.map { c -> puzzle.columns[c][pulled[c]++] }
            for (thing in dropped.dropLast(1)) {
                water += if (thing == PinPuzzle.Thing.WATER) 1 else -1
                assertTrue(water >= 0)
            }
            assertEquals(PinPuzzle.Thing.GOLD, dropped.last())
            assertTrue(dropped.size >= 3)
        }
    }

    @Test
    fun `records know what is better`() {
        assertTrue(Record.points("点").better(5, 4))
        assertTrue(Record.time().better(900, 1000))
        assertTrue(!Record.time().better(1000, 1000))
        assertEquals("9.05秒", Record.duration(9050))
        assertEquals("1分05.50秒", Record.duration(65_500))
    }

    /** Every game explains itself in four pages or more, short enough for the three lines of a page. */
    @Test
    fun `every game has a guide`() {
        val plain = PlainTextComponentSerializer.plainText()
        GAMES.forEach { game ->
            val pages = Guides.of(game.id)
            assertTrue(pages.size in 4..6, "${game.id}: ${pages.size}")
            pages.forEach {
                assertTrue(plain.serialize(it.heading).length in 2..20, "${game.id}: ${plain.serialize(it.heading)}")
                val text = plain.serialize(it.text)
                assertTrue(text.length in 5..96, "${game.id}: $text")
                assertTrue('<' !in text, "${game.id}: broken tag in $text")
            }
        }
    }
}
