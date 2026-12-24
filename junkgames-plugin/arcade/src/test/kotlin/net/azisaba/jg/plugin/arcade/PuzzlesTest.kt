package net.azisaba.jg.plugin.arcade

import net.azisaba.jg.plugin.arcade.games.JamPuzzle
import net.azisaba.jg.plugin.arcade.games.MergeBoard
import net.azisaba.jg.plugin.arcade.games.TowerPuzzle
import net.azisaba.jg.plugin.arcade.games.TriplePuzzle
import net.azisaba.jg.plugin.arcade.games.TubePuzzle
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Nobody shall sit in front of a puzzle without a solution: each is played through by the rules. */
class PuzzlesTest {
    @Test
    fun `towers can be cleared`() = repeat(200) {
        val puzzle = TowerPuzzle.random()
        val at = IntArray(3)
        var power = puzzle.start
        for (c in puzzle.solution()!!) power = puzzle.columns[c][at[c]++].enter(power)!!
        assertTrue(at.all { it == TowerPuzzle.ROWS })
    }

    @Test
    fun `tubes can be sorted`() = repeat(60) { i ->
        val puzzle = TubePuzzle.random(3 + i % 4)
        assertFalse(TubePuzzle.solved(puzzle.tubes))
        assertTrue(TubePuzzle.solved(puzzle.solution()!!.fold(puzzle.tubes) { t, (a, b) -> TubePuzzle.pour(t, a, b)!! }))
    }

    @Test
    fun `parking lots empty out`() = repeat(100) { i ->
        val puzzle = JamPuzzle.random(10 + i % 9)
        assertTrue(puzzle.cars.size >= 8, "${puzzle.cars.size}")
        assertEquals(puzzle.cars.sumOf { it.cells.size }, puzzle.cars.flatMap { it.cells }.toSet().size)
        val left = puzzle.cars.toMutableList()
        while (left.isNotEmpty()) assertTrue(left.remove(left.firstOrNull { !puzzle.blocked(it, left) }))
    }

    @Test
    fun `tiles can be matched`() = repeat(60) { i ->
        val puzzle = TriplePuzzle.random(36, 2 + i % 2, 7 + i % 4)
        val left = puzzle.stacks.map { it.toMutableList() }
        val tray = ArrayList<Int>()
        for (s in puzzle.solution()!!) assertTrue(TriplePuzzle.put(tray, left[s].removeLast()))
        assertTrue(tray.isEmpty() && left.all { it.isEmpty() })
    }

    @Test
    fun `2048 merges each tile once`() {
        val b = MergeBoard()
        b.cells.fill(0)
        listOf(1, 1, 1, 1).forEachIndexed { i, n -> b.cells[i] = n }
        assertEquals(8, b.push(-1, 0))
        assertArrayEquals(intArrayOf(2, 2, 0, 0), b.cells.copyOf(4))
        assertEquals(8, b.push(1, 0))
        assertArrayEquals(intArrayOf(0, 0, 0, 3), b.cells.copyOf(4))
        assertEquals(-1, b.push(1, 0))
        assertEquals(0, b.push(0, 1))
        assertEquals(3, b.cells[15])
    }
}
