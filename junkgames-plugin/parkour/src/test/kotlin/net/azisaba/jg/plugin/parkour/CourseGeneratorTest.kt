package net.azisaba.jg.plugin.parkour

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.math.abs

class CourseGeneratorTest {
    private fun check(spec: CourseSpec) {
        val plan = CourseGenerator.plan(spec)
        assertEquals(spec.jumps + 1, plan.stands.size, spec.name)
        plan.stands.zipWithNext().forEachIndexed { i, (a, b) ->
            assertTrue(CourseGenerator.possible(a, b), "${spec.name} jump $i: $a -> $b")
            // two blocks of air to stand in, and one more to jump
            for (y in 1..3) assertTrue(plan.blocks[Cell(b.x, b.y + y, b.z)] == null, "${spec.name} jump $i has no room at $b")
        }
        assertTrue(plan.checks.isNotEmpty() || spec.jumps <= 12, spec.name)
        // stays in its lane
        assertTrue(plan.blocks.keys.all { abs(it.x) < 28 }, spec.name)
        assertEquals(plan.stands, CourseGenerator.plan(spec).stands, "${spec.name} is not reproducible")
    }

    @Test
    fun `every standard course can be finished`() = CourseGenerator.standard().forEach { check(it) }

    @Test
    fun `so can the daily ones of the next two years`() = repeat(730) { d -> CourseGenerator.daily(LocalDate.of(2026, 12, 25).plusDays(d.toLong())).forEach { check(it) } }

    @Test
    fun `names are unique and safe as file names`() {
        val names = CourseGenerator.standard().map { it.name } + CourseGenerator.daily(LocalDate.of(2026, 1, 2)).map { it.name }
        assertEquals(names.size, names.toSet().size)
        names.forEach { assertTrue(it.matches(Regex("§[0-9a-f][A-Za-z0-9-]+")), it) }
    }

    /** Higher ranks really ask for wider jumps. */
    @Test
    fun `levels get harder`() {
        fun effort(name: String) = CourseGenerator.plan(CourseGenerator.standard().first { it.name.endsWith(name) }).stands.zipWithNext()
            .map { (a, b) -> a.gapTo(b) / CourseGenerator.limit(b.surface - a.surface)!! }.average()
        assertTrue(effort("Update1") + 0.1 < effort("Update7") && effort("Update7") < effort("Update13"))
    }
}
