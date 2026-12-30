package net.azisaba.jg.plugin.arcade

import org.bukkit.Location
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * What a creature is made of. Bones are models named `<rig>_<bone>`, drawn where they belong in the whole creature,
 * which stands on the ground in the middle of its field and looks north.
 *
 * @property joints in pixels, where each bone is attached; the body comes first and carries head and arms
 */
class Rig(val name: String, val joints: Map<String, Vector3f>) {
    companion object {
        private fun giant(name: String) = Rig(
            name,
            linkedMapOf(
                "body" to Vector3f(8f, 9f, 8f), "head" to Vector3f(8f, 22f, 7f), "arm_l" to Vector3f(18.5f, 22f, 8f), "arm_r" to Vector3f(-2.5f, 22f, 8f),
                "leg_l" to Vector3f(12f, 9f, 8f), "leg_r" to Vector3f(4f, 9f, 8f),
            ),
        )

        val OGRE = giant("ogre")
        val LICH = giant("lich")
        val KING = Rig("king", linkedMapOf("body" to Vector3f(8f, 0f, 8f), "head" to Vector3f(8f, 13f, 8f), "arm_l" to Vector3f(13.6f, 12f, 8f), "arm_r" to Vector3f(2.4f, 12f, 8f)))
    }
}

/** A creature of several [Prop]s. The game says where it is and what it does; joints are turned accordingly. */
class Puppet(private val stage: Stage, private val rig: Rig, private val size: Float) {
    private val bones = rig.joints.keys.associateWith { stage.prop("${rig.name}_$it") }
    private var last: Location? = null
    private var stride = 0f
    private var pace = 0f
    private var action: Action? = null
    private var since = 0

    /** [ticks] is how long it takes. */
    enum class Action(val ticks: Int) { STRIKE(12), SMASH(20), CHEER(60), HURT(16) }

    fun act(what: Action) {
        action = what
        since = 0
    }

    /** Call every [every] ticks with where the creature is; it looks along the yaw of [at]. */
    fun update(at: Location, every: Int) {
        val moved = last?.takeIf { it.world == at.world }?.let { Math.hypot(it.x - at.x, it.z - at.z).toFloat() } ?: 0f
        last = at.clone()
        // steps are as long as the legs allow
        stride += moved / size * 3.2f
        pace += ((moved / every / size * 6f).coerceAtMost(1f) - pace) * 0.4f
        since += every
        val doing = action?.takeIf { since <= it.ticks }.also { if (it == null) action = null }
        val t = if (doing == null) 0f else since.toFloat() / doing.ticks
        val breath = sin(at.world.gameTime / 9f) * 0.04f
        val swing = sin(stride) * 0.75f * pace

        var lean = 0.05f + breath + pace * 0.1f
        var hop = abs(cos(stride)) * 0.08f * pace
        val head = Vector3f(at.pitch / 180f * PI.toFloat() * 0.6f, 0f, 0f)
        val left = Vector3f(-swing, 0f, 0.08f + breath)
        val right = Vector3f(swing, 0f, -0.08f - breath)
        when (doing) {
            Action.STRIKE -> right.x = if (t < 0.35f) -2.6f * smooth(t / 0.35f) else -2.6f + 3.3f * smooth((t - 0.35f) / 0.3f)
            Action.SMASH -> {
                val up = if (t < 0.45f) smooth(t / 0.45f) else 1 - smooth((t - 0.45f) / 0.18f)
                right.x = 0.6f - 3.4f * up
                left.x = right.x
                lean = 0.45f - 0.75f * up
                hop = 0.25f * up
            }
            Action.CHEER -> {
                val wave = sin(since * 0.5f)
                left.set(-0.2f, 0f, 2.6f + wave * 0.25f)
                right.set(-0.2f, 0f, -2.6f + wave * 0.25f)
                hop = abs(sin(since * 0.35f)) * 0.3f
            }
            Action.HURT -> {
                lean = -0.5f * (1 - t)
                head.z = sin(since * 1.6f) * 0.3f * (1 - t)
            }
            null -> {}
        }
        // north is where the models look, a yaw of 180
        val root = Matrix4f().rotateY(((180f - at.yaw) / 180f * PI).toFloat()).scale(size).translate(0f, hop, 0f)
        val body = turn(root, "body", Vector3f(-lean, 0f, 0f))
        for ((name, prop) in bones) {
            prop.move(at, every)
            val m = when (name) {
                "body" -> body
                "head" -> turn(body, name, Vector3f(-head.x + lean, 0f, head.z))
                "arm_l" -> turn(body, name, left.negate(Vector3f()).apply { z = left.z })
                "arm_r" -> turn(body, name, right.negate(Vector3f()).apply { z = right.z })
                "leg_l" -> turn(root, name, Vector3f(-swing, 0f, 0f))
                else -> turn(root, name, Vector3f(swing, 0f, 0f))
            }
            // models have their middle at zero, the creature its feet
            prop.pose(Matrix4f(m).translate(0f, 0.5f, 0f), every)
        }
    }

    private fun turn(parent: Matrix4f, bone: String, by: Vector3f): Matrix4f {
        val j = rig.joints.getValue(bone)
        val x = (j.x - 8) / 16
        val y = j.y / 16
        val z = (j.z - 8) / 16
        return Matrix4f(parent).translate(x, y, z).rotateZ(by.z).rotateX(by.x).translate(-x, -y, -z)
    }

    private fun smooth(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    fun remove() = bones.values.forEach { stage.drop(it) }
}
