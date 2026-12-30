package net.azisaba.jg.plugin.arcade.games

import net.azisaba.jg.plugin.arcade.Dye
import net.azisaba.jg.plugin.arcade.Prop
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.joml.Matrix4f
import kotlin.math.PI
import kotlin.math.sign
import kotlin.math.sin

/**
 * 水の色分け with real tubes: they are lifted, tilted and poured. This only shows what the game has decided already;
 * a new move while the last one is still on its way just ends that one early.
 *
 * @param origin the middle of the wall at the bottom, on its surface; tubes stand along x, the player is at -z
 * @param place where the tube of an index stands, in blocks from the middle
 * @param later runs something after some ticks
 */
class TubeRack(
    private val plugin: Plugin,
    private val origin: Location,
    private val viewers: Collection<Player>,
    private val width: Int,
    private val height: Int,
    private val place: (Int) -> Float,
    private val later: (Int, () -> Unit) -> Unit,
) {
    private inner class Tube(val x: Float) {
        val glass = prop("tube")
        val layers = ArrayList<Pair<Dye, Prop>>()
        var cork: Prop? = null

        /** Filled up to here, in layers. */
        var level = 0f
        var dx = 0f
        var dy = 0f
        var dz = 0f
        var tilt = 0f

        /** Where the tube is, with its foot at zero. It tilts around the middle of its mouth. */
        fun frame(): Matrix4f = Matrix4f().translate(x + dx, FOOT + dy, dz).translate(0f, MOUTH, 0f).rotateZ(tilt).translate(0f, -MOUTH, 0f)

        fun draw(over: Int) {
            val frame = frame()
            glass.pose(Matrix4f(frame).translate(0f, SCALE * 1.5f, 0f).scale(SCALE), over)
            layers.forEachIndexed { i, (_, p) ->
                val h = (level - i).coerceIn(0f, 1f) * LAYER
                p.pose(if (h < 0.01f) Matrix4f(frame).translate(0f, BOTTOM + i * LAYER, 0f).scale(0.001f) else Matrix4f(frame).translate(0f, BOTTOM + i * LAYER + h / 2, 0f).scale(SCALE, h, SCALE), over)
            }
            cork?.pose(Matrix4f(frame).translate(0f, MOUTH + 0.12f, 0f).scale(SCALE), over)
        }

        fun fill(colors: List<Dye>) {
            while (layers.size > colors.size) layers.removeLast().second.remove()
            colors.forEachIndexed { i, dye ->
                if (layers.getOrNull(i)?.first == dye) return@forEachIndexed
                layers.getOrNull(i)?.second?.remove()
                val p = dye to prop("liquid", SHADES[dye] ?: dye.color)
                if (i < layers.size) layers[i] = p else layers += p
            }
        }

        fun rest() {
            dx = 0f
            dy = 0f
            dz = 0f
            tilt = 0f
        }
    }

    private val furniture = ArrayList<Prop>()
    private val tubes = ArrayList<Tube>()
    private var stream: Prop? = null
    private var contents: List<List<Dye>> = emptyList()

    /** Counts moves, so that the rest of an interrupted one does nothing. */
    private var move = 0

    init {
        furniture += prop("backdrop").also { it.pose(Matrix4f().translate(0f, (height + 2) / 2f, 0.35f).scale(width / 3f, height + 2f, 1f)) }
        furniture += prop("shelf").also { it.pose(Matrix4f().translate(0f, 0.02f, -0.35f).scale(width / 3f, 0.5f, 1.5f)) }
    }

    private fun prop(model: String, color: Color? = null) = Prop(plugin, origin, model, viewers, color)

    /** A new puzzle. */
    fun lay(colors: List<List<Dye>>) {
        move++
        clear()
        contents = colors
        colors.indices.forEach { tubes += Tube(place(it)) }
        colors.forEachIndexed { i, c ->
            val t = tubes[i]
            t.fill(c)
            t.level = c.size.toFloat()
            // they come down one after the other
            t.dy = 3f
            t.draw(0)
            val now = move
            later(2 + i) {
                if (now != move) return@later
                t.dy = 0f
                t.draw(8)
            }
        }
    }

    private fun settle() {
        move++
        stream?.remove()
        stream = null
        tubes.forEachIndexed { i, t ->
            t.fill(contents[i])
            t.level = contents[i].size.toFloat()
            t.rest()
            t.draw(3)
        }
    }

    /** Lifts the tube that was picked; -1 puts it back. */
    fun choose(i: Int) {
        settle()
        val t = tubes.getOrNull(i) ?: return
        t.dy = 0.55f
        t.dz = -0.35f
        t.draw(3)
    }

    /** [from] was emptied into [to], which led to [after]. */
    fun pour(from: Int, to: Int, after: List<List<Dye>>) {
        val before = contents
        settle()
        contents = after
        val a = tubes[from]
        val b = tubes[to]
        val n = before[from].size - after[from].size
        val color = before[from].last()
        b.fill(after[to])
        val way = sign(b.x - a.x)
        a.dy = 0.55f
        a.dz = -0.35f
        val now = move
        fun step(at: Int, run: () -> Unit) = later(at) { if (now == move) run() }

        for (t in 1..MOVE step STEP) step(t) {
            val s = smooth((t + STEP - 1f) / MOVE)
            a.dx = (b.x - a.x - way * 0.42f) * s
            a.dy = 0.55f + 0.35f * s + sin(s * PI).toFloat() * 0.3f
            a.dz = -0.35f - 0.75f * s
            a.tilt = -way * TILT * s
            a.draw(STEP)
        }
        val time = 4 + n * 2
        step(MOVE + 1) {
            stream = prop("liquid", SHADES[color] ?: color.color)
            origin.world.playSound(origin, Sound.ITEM_BUCKET_EMPTY, 0.5f, 1.5f)
        }
        for (t in 1..time step STEP) step(MOVE + 1 + t) {
            val s = minOf(1f, (t + STEP - 1f) / time)
            a.level = before[from].size - n * s
            b.level = before[to].size + n * s
            a.draw(STEP)
            b.draw(STEP)
            val top = FOOT + MOUTH + a.dy - 0.1f
            val surface = FOOT + BOTTOM + b.level * LAYER
            stream?.pose(Matrix4f().translate(b.x - way * 0.25f, (top + surface) / 2, a.dz / 2).rotateX(-a.dz / (top - surface)).scale(0.28f, top - surface, 0.28f), if (t == 1) 0 else STEP)
        }
        step(MOVE + time + 2) {
            stream?.remove()
            stream = null
        }
        for (t in 1..MOVE step STEP) step(MOVE + time + 2 + t) {
            val s = 1 - smooth((t + STEP - 1f) / MOVE)
            a.dx = (b.x - a.x - way * 0.42f) * s
            a.dy = 0.9f * s
            a.dz = -1.1f * s
            a.tilt = -way * TILT * s
            a.draw(STEP)
        }
        if (after[to].size == TubePuzzle.SIZE && after[to].distinct().size == 1) cork(b, MOVE + time + 2)
    }

    /** Full, and of one colour. */
    private fun cork(t: Tube, delay: Int) {
        val cork = prop("cork")
        t.cork = cork
        // hidden until the pouring is over, unless it is cut short
        cork.pose(Matrix4f(t.frame()).translate(0f, MOUTH + 1.6f, 0f).scale(0.001f))
        val now = move
        later(delay) { if (now == move) cork.pose(Matrix4f(t.frame()).translate(0f, MOUTH + 1.6f, 0f).scale(SCALE)) }
        later(delay + 1) { if (now == move) t.draw(4) }
        later(delay + 5) {
            if (t !in tubes) return@later
            val at = origin.clone().add(t.x.toDouble(), (FOOT + MOUTH).toDouble(), -0.6)
            viewers.forEach { it.spawnParticle(Particle.FIREWORK, at, 14, 0.3, 0.2, 0.2, 0.06) }
            origin.world.playSound(origin, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.4f)
        }
    }

    private fun clear() {
        stream?.remove()
        stream = null
        tubes.forEach { t ->
            t.glass.remove()
            t.layers.forEach { it.second.remove() }
            t.cork?.remove()
        }
        tubes.clear()
    }

    fun remove() {
        move++
        clear()
        furniture.forEach { it.remove() }
        furniture.clear()
    }

    private fun smooth(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    private companion object {
        /** From pixels of the model to blocks: tubes are three blocks high in it. */
        const val SCALE = 1.7f

        /** Heights: of the foot above the origin, and of the mouth, the liquid and one layer of it above the foot. */
        const val FOOT = 0.27f
        const val MOUTH = 5.1f
        const val BOTTOM = 0.12f
        const val LAYER = 1.1f
        const val TILT = 1.25f

        const val MOVE = 8
        const val STEP = 2

        /** Clearer than the colours of teams. */
        val SHADES = mapOf(
            Dye.RED to Color.fromRGB(0xFF3B4E), Dye.BLUE to Color.fromRGB(0x2F7BFF), Dye.YELLOW to Color.fromRGB(0xFFD93B), Dye.LIME to Color.fromRGB(0x4BE36B),
            Dye.PURPLE to Color.fromRGB(0xB25CFF), Dye.ORANGE to Color.fromRGB(0xFF9130),
        )
    }
}
