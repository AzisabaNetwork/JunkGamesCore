package net.azisaba.jg.plugin.parkour

import org.bukkit.Bukkit
import org.bukkit.Location
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * A position with rotation, stored as `world,x,y,z,yaw,pitch`.
 * The world is kept by name so that data of an unloaded world survives a save.
 */
data class Pos(val world: String, val x: Double, val y: Double, val z: Double, val yaw: Float = 0f, val pitch: Float = 0f) {
    operator fun plus(o: Pos) = Pos(world, x + o.x, y + o.y, z + o.z, yaw + o.yaw, pitch + o.pitch)

    /** This position relative to [origin] (`absolute = origin + relative`). */
    fun relativeTo(origin: Pos) = Pos(world, x - origin.x, y - origin.y, z - origin.z, yaw - origin.yaw, pitch - origin.pitch)

    fun toLocation(): Location? = Bukkit.getWorld(world)?.let { Location(it, x, y, z, yaw, pitch) }

    fun serialize(): String = "$world,$x,$y,$z,$yaw,$pitch"

    companion object {
        fun of(l: Location) = Pos(l.world.name, l.x, l.y, l.z, l.yaw, l.pitch)

        fun parse(text: String?): Pos? {
            val p = text?.split(',')?.map { it.trim() } ?: return null
            if (p.size < 4) return null
            return runCatching {
                Pos(p[0], p[1].toDouble(), p[2].toDouble(), p[3].toDouble(), p.getOrNull(4)?.toFloat() ?: 0f, p.getOrNull(5)?.toFloat() ?: 0f)
            }.getOrNull()
        }
    }
}

/**
 * A box of blocks, both corners included, stored as `world,x1,y1,z1,x2,y2,z2`.
 */
data class BlockRegion(val world: String, val minX: Int, val minY: Int, val minZ: Int, val maxX: Int, val maxY: Int, val maxZ: Int) {
    /** The lesser corner: the origin of a course's relative coordinates. */
    val origin: Pos get() = Pos(world, minX.toDouble(), minY.toDouble(), minZ.toDouble())

    operator fun contains(l: Location): Boolean =
        l.world.name == world && l.blockX in minX..maxX && l.blockY in minY..maxY && l.blockZ in minZ..maxZ

    fun offset(o: Pos) = shift(floor(o.x).toInt(), floor(o.y).toInt(), floor(o.z).toInt(), o.world)

    fun relativeTo(o: Pos) = shift(-floor(o.x).toInt(), -floor(o.y).toInt(), -floor(o.z).toInt(), world)

    private fun shift(dx: Int, dy: Int, dz: Int, world: String) =
        BlockRegion(world, minX + dx, minY + dy, minZ + dz, maxX + dx, maxY + dy, maxZ + dz)

    /** Chunk keys (`x << 32 | z`) this region touches. */
    fun chunkKeys(): List<Long> = buildList {
        for (cx in (minX shr 4)..(maxX shr 4)) for (cz in (minZ shr 4)..(maxZ shr 4)) add(chunkKey(cx, cz))
    }

    /**
     * Points on the outline of the region's floor, in order around it, [perBlock] - 1 steps per block.
     */
    fun borderPoints(perBlock: Int = 4): List<DoubleArray> {
        val step = 1.0 / (perBlock - 1)
        val x0 = minX.toDouble()
        val z0 = minZ.toDouble()
        val x1 = maxX + 1.0
        val z1 = maxZ + 1.0
        val y = minY.toDouble()
        val points = ArrayList<DoubleArray>()
        fun edge(ax: Double, az: Double, bx: Double, bz: Double) {
            val n = (max(kotlin.math.abs(bx - ax), kotlin.math.abs(bz - az)) / step).toInt()
            for (i in 0 until n) {
                val t = i.toDouble() / n
                points += doubleArrayOf(ax + (bx - ax) * t, y, az + (bz - az) * t)
            }
        }
        edge(x0, z0, x1, z0)
        edge(x1, z0, x1, z1)
        edge(x1, z1, x0, z1)
        edge(x0, z1, x0, z0)
        return points
    }

    fun serialize(): String = "$world,$minX,$minY,$minZ,$maxX,$maxY,$maxZ"

    /** For messages: `world 1,2,3 ~ 4,5,6`. */
    fun describe(): String = "$world $minX,$minY,$minZ ~ $maxX,$maxY,$maxZ"

    companion object {
        fun chunkKey(cx: Int, cz: Int): Long = (cx.toLong() shl 32) or (cz.toLong() and 0xFFFFFFFFL)

        fun chunkKey(l: Location): Long = chunkKey(l.blockX shr 4, l.blockZ shr 4)

        fun of(world: String, x1: Int, y1: Int, z1: Int, x2: Int, y2: Int, z2: Int) =
            BlockRegion(world, min(x1, x2), min(y1, y2), min(z1, z2), max(x1, x2), max(y1, y2), max(z1, z2))

        fun parse(text: String?): BlockRegion? {
            val p = text?.split(',')?.map { it.trim() } ?: return null
            if (p.size < 7) return null
            return runCatching {
                val v = p.subList(1, 7).map { floor(it.toDouble()).toInt() }
                of(p[0], v[0], v[1], v[2], v[3], v[4], v[5])
            }.getOrNull()
        }
    }
}

/** Border color of a course (`R,G,B`). */
data class Rgb(val red: Int, val green: Int, val blue: Int) {
    fun serialize() = "$red,$green,$blue"

    companion object {
        fun parse(text: String?): Rgb? {
            val p = text?.split(',')?.map { it.trim().toIntOrNull() } ?: return null
            if (p.size != 3 || p.any { it == null || it !in 0..255 }) return null
            return Rgb(p[0]!!, p[1]!!, p[2]!!)
        }
    }
}
