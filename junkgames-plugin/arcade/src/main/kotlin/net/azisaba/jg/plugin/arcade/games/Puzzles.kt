package net.azisaba.jg.plugin.arcade.games

import net.azisaba.jg.plugin.arcade.Dye
import kotlin.random.Random

// The rules of the puzzle games, free of any server code. Whatever `random` returns can be solved.

/** Three columns of rooms, to be cleared from the bottom up, in any order of columns. */
class TowerPuzzle(val columns: List<List<Room>>, val start: Int) {
    /** An enemy of [n], a doubling, or a trap costing [n]. */
    data class Room(val kind: Kind, val n: Int) {
        enum class Kind { ENEMY, DOUBLE, TRAP }

        /** Strength afterwards, or null when it was too much. */
        fun enter(power: Int): Int? = when (kind) {
            Kind.ENEMY -> if (power > n) power + n else null
            Kind.DOUBLE -> power * 2
            Kind.TRAP -> (power - n).takeIf { it > 0 }
        }

        val label get() = when (kind) {
            Kind.ENEMY -> "$n"
            Kind.DOUBLE -> "×2"
            Kind.TRAP -> "−$n"
        }
    }

    /** An order of columns that clears everything. More strength is never worse, so the best per state is enough. */
    fun solution(): List<Int>? {
        var layer = mapOf(List(columns.size) { 0 } to (start to emptyList<Int>()))
        repeat(columns.sumOf { it.size }) {
            val next = HashMap<List<Int>, Pair<Int, List<Int>>>()
            for ((state, best) in layer) for (c in columns.indices) {
                val power = columns[c].getOrNull(state[c])?.enter(best.first) ?: continue
                val to = state.mapIndexed { i, n -> if (i == c) n + 1 else n }
                if ((next[to]?.first ?: 0) < power) next[to] = power to best.second + c
            }
            layer = next
        }
        return layer.values.firstOrNull()?.second
    }

    private fun luck(): Boolean {
        val at = IntArray(columns.size)
        var power = start
        while (true) {
            val c = columns.indices.filter { at[it] < columns[it].size }.randomOrNull() ?: return true
            power = columns[c][at[c]++].enter(power) ?: return false
        }
    }

    companion object {
        const val ROWS = 4

        fun random(): TowerPuzzle {
            var last: TowerPuzzle? = null
            repeat(300) {
                val start = Random.nextInt(6, 15)
                val columns = List(3) { ArrayList<Room>() }
                var power = start
                // played forwards, so this very order works
                repeat(3 * ROWS) {
                    val room = when (if (power < 8) 2 else Random.nextInt(9)) {
                        0 -> Room(Room.Kind.DOUBLE, 0)
                        1 -> Room(Room.Kind.TRAP, maxOf(1, (power * Random.nextDouble(0.2, 0.6)).toInt()))
                        else -> Room(Room.Kind.ENEMY, maxOf(1, (power * Random.nextDouble(0.5, 0.99)).toInt()).coerceAtMost(power - 1))
                    }
                    columns.filter { it.size < ROWS }.random() += room
                    power = room.enter(power)!!
                }
                val puzzle = TowerPuzzle(columns, start)
                last = puzzle
                if ((1..60).count { puzzle.luck() } < 12) return puzzle
            }
            return last!!
        }
    }
}

/** Tubes of coloured layers, the last being the top. */
class TubePuzzle(val tubes: List<List<Dye>>) {
    fun solution(): List<Pair<Int, Int>>? {
        val seen = HashSet<Set<List<Dye>>>()
        var budget = 30000
        fun search(tubes: List<List<Dye>>, path: List<Pair<Int, Int>>): List<Pair<Int, Int>>? {
            if (solved(tubes)) return path
            if (budget-- <= 0 || path.size > 80 || !seen.add(tubes.toSet())) return null
            for (a in tubes.indices) for (b in tubes.indices) {
                val next = pour(tubes, a, b) ?: continue
                // moving a finished layer into an empty tube leads nowhere
                if (tubes[b].isEmpty() && tubes[a].distinct().size == 1) continue
                search(next, path + (a to b))?.let { return it }
            }
            return null
        }
        return search(tubes, emptyList())
    }

    companion object {
        const val SIZE = 4

        fun solved(tubes: List<List<Dye>>) = tubes.all { it.isEmpty() || it.size == SIZE && it.distinct().size == 1 }

        /** The top layers of one colour go over, as many as fit; null when nothing does. */
        fun pour(tubes: List<List<Dye>>, from: Int, to: Int): List<List<Dye>>? {
            if (from == to) return null
            val color = tubes[from].lastOrNull() ?: return null
            val target = tubes[to]
            if (target.size == SIZE || target.isNotEmpty() && target.last() != color) return null
            val n = minOf(tubes[from].takeLastWhile { it == color }.size, SIZE - target.size)
            return tubes.mapIndexed { i, t ->
                when (i) {
                    from -> t.dropLast(n)
                    to -> t + List(n) { color }
                    else -> t
                }
            }
        }

        fun random(colors: Int): TubePuzzle {
            while (true) {
                val dyes = listOf(Dye.RED, Dye.BLUE, Dye.YELLOW, Dye.LIME, Dye.PURPLE, Dye.ORANGE).shuffled().take(colors)
                val puzzle = TubePuzzle(dyes.flatMap { d -> List(SIZE) { d } }.shuffled().chunked(SIZE) + listOf(emptyList(), emptyList()))
                if (!solved(puzzle.tubes) && puzzle.solution() != null) return puzzle
            }
        }
    }
}

/** Cars on a grid; each only drives forwards. */
class JamPuzzle(val cars: List<Car>) {
    /** [cells] start at the front. */
    data class Car(val cells: List<Pair<Int, Int>>, val dx: Int, val dy: Int, val color: Int) {
        /** What has to be free to drive off. */
        fun road(): List<Pair<Int, Int>> = generateSequence(cells[0].first + dx to cells[0].second + dy) { (x, y) -> x + dx to y + dy }
            .takeWhile { (x, y) -> x in 0 until SIZE && y in 0 until SIZE }.toList()
    }

    fun blocked(car: Car, there: Collection<Car>) = car.road().any { r -> there.any { it !== car && r in it.cells } }

    companion object {
        const val SIZE = 9

        /** Every car could drive off over those parked before it, so leaving in reverse order works. */
        fun random(count: Int): JamPuzzle {
            val cars = ArrayList<Car>()
            val taken = HashSet<Pair<Int, Int>>()
            repeat(4000) {
                if (cars.size == count) return@repeat
                val (dx, dy) = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1).random()
                val x = Random.nextInt(SIZE)
                val y = Random.nextInt(SIZE)
                val cells = List(Random.nextInt(2, 4)) { x - dx * it to y - dy * it }
                if (cells.any { (a, b) -> a !in 0 until SIZE || b !in 0 until SIZE || a to b in taken }) return@repeat
                val car = Car(cells, dx, dy, cars.size)
                val road = car.road()
                if (road.any { it in taken }) return@repeat
                // late cars facing the border are too easy; the early ones get buried anyway
                if (road.size < 2 && Random.nextInt(3) != 0) return@repeat
                cars += car
                taken += cells
            }
            return JamPuzzle(cars)
        }
    }
}

/** Stacks of tiles; three of a kind in the tray vanish, a full tray loses. */
class TriplePuzzle(val stacks: List<List<Int>>) {
    /** One try at always helping the tray along. Returns the stacks picked. */
    private fun attempt(): List<Int>? {
        val left = stacks.map { it.toMutableList() }
        val tray = ArrayList<Int>()
        val path = ArrayList<Int>()
        while (left.any { it.isNotEmpty() }) {
            val open = left.indices.filter { left[it].isNotEmpty() }.shuffled()
            val pick = open.maxBy { i -> tray.count { it == left[i].last() } * 10 + open.count { left[it].last() == left[i].last() } }
            path += pick
            if (!put(tray, left[pick].removeLast())) return null
        }
        return path
    }

    fun solution(): List<Int>? = (1..300).firstNotNullOfOrNull { attempt() }

    companion object {
        const val TRAY = 7

        /** False when the tray is full. */
        fun put(tray: MutableList<Int>, tile: Int): Boolean {
            tray += tile
            if (tray.count { it == tile } == 3) tray.removeIf { it == tile }
            return tray.size < TRAY
        }

        fun random(places: Int, depth: Int, kinds: Int): TriplePuzzle {
            while (true) {
                val tiles = List(places * depth / 3) { it % kinds }.flatMap { listOf(it, it, it) }.shuffled()
                val puzzle = TriplePuzzle(tiles.chunked(depth))
                if (puzzle.solution() != null) return puzzle
            }
        }
    }
}

/** The 4×4 board of 2048. Cells hold exponents, 0 is empty. */
class MergeBoard {
    val cells = IntArray(16)

    init {
        add()
        add()
    }

    fun add() {
        val i = cells.indices.filter { cells[it] == 0 }.randomOrNull() ?: return
        cells[i] = if (Random.nextInt(10) == 0) 2 else 1
    }

    /** A tile on its way; [merges] when it becomes one with another at [to]. */
    class Move(val from: Int, val to: Int, val merges: Boolean)

    /** What [push] is going to do with every tile. */
    fun moves(dx: Int, dy: Int): List<Move> {
        val moves = ArrayList<Move>()
        for (line in 0..3) {
            val index = (0..3).map { i ->
                val k = if (dx + dy > 0) 3 - i else i
                if (dx != 0) line * 4 + k else k * 4 + line
            }
            val from = index.filter { cells[it] > 0 }
            var i = 0
            var to = 0
            while (i < from.size) {
                val pair = i + 1 < from.size && cells[from[i]] == cells[from[i + 1]]
                moves += Move(from[i], index[to], pair)
                if (pair) moves += Move(from[++i], index[to], true)
                i++
                to++
            }
        }
        return moves
    }

    /** Pushes everything towards ([dx], [dy]); the points made, or -1 when nothing moved. */
    fun push(dx: Int, dy: Int): Int {
        var points = 0
        val before = cells.copyOf()
        for (line in 0..3) {
            val index = (0..3).map { i ->
                val k = if (dx + dy > 0) 3 - i else i
                if (dx != 0) line * 4 + k else k * 4 + line
            }
            val tiles = index.map { cells[it] }.filter { it > 0 }.toMutableList()
            var i = 0
            while (i < tiles.size - 1) {
                if (tiles[i] == tiles[i + 1]) {
                    tiles[i]++
                    tiles.removeAt(i + 1)
                    points += 1 shl tiles[i]
                }
                i++
            }
            index.forEachIndexed { k, at -> cells[at] = tiles.getOrElse(k) { 0 } }
        }
        return if (before.contentEquals(cells)) -1 else points
    }

    val stuck: Boolean get() = cells.none { it == 0 } && cells.indices.none { i -> i % 4 < 3 && cells[i] == cells[i + 1] || i < 12 && cells[i] == cells[i + 4] }
}
