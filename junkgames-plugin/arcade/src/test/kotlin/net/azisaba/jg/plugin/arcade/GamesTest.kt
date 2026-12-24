package net.azisaba.jg.plugin.arcade

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GamesTest {
    /** Ids become commands, world names and config keys. */
    @Test
    fun `ids are unique and usable as commands`() {
        assertEquals(GAMES.size, GAMES.map { it.id }.toSet().size)
        GAMES.forEach { assertTrue(it.id.matches(Regex("[a-z]+")), it.id) }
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
}
