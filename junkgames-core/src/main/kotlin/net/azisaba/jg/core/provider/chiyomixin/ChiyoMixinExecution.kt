package net.azisaba.jg.core.provider.chiyomixin

import net.azisaba.jg.platform.ExecutionProvider
import net.azisaba.jg.platform.Feature
import net.azisaba.jg.platform.HealthStatus
import net.azisaba.jg.platform.ThreadingModel
import net.azisaba.jg.platform.TickHandle
import org.bukkit.Bukkit
import org.bukkit.World
import org.bukkit.plugin.Plugin
import java.lang.invoke.MethodHandle
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.util.concurrent.CompletableFuture

/**
 * The native provider of ChiyoMixin (spec §12.8): every match ticks on the thread of its own world,
 * in parallel with the others. Built on `world.chiyomixin.thread.WorldTickScheduler`, which is looked
 * up at runtime so that the plugin needs nothing of ChiyoMixin on other servers.
 *
 * Has to be created on the main thread.
 */
class ChiyoMixinExecutionProvider : ExecutionProvider {
    private class Api(val registerHook: MethodHandle, val cancelHook: MethodHandle, val handoff: MethodHandle, val beforeTick: Any)

    private val main = Thread.currentThread()
    private var problem = "ChiyoMixin ではありません"
    private val api: Api? = connect()

    override val name = "native"
    override val priority = 0
    override val features = setOf(Feature.HANDOFF)
    override val threading = ThreadingModel.PER_WORLD_PARALLEL

    override fun health() = if (api != null) HealthStatus.ok() else HealthStatus.unhealthy(problem)

    private fun connect(): Api? {
        val scheduler = runCatching { Class.forName("$PACKAGE.WorldTickScheduler") }.getOrNull() ?: return null
        return try {
            if (scheduler.getMethod("isSupported").invoke(null) != true) {
                problem = "WorldTickScheduler が使えません"
                return null
            }
            val lookup = MethodHandles.publicLookup()
            val phase = Class.forName("$PACKAGE.TickPhase")
            val hook = Class.forName("$PACKAGE.WorldTickHook")
            Api(
                lookup.findStatic(scheduler, "registerTickHook", MethodType.methodType(hook, Plugin::class.java, World::class.java, phase, Runnable::class.java)),
                lookup.findVirtual(hook, "cancel", MethodType.methodType(Void.TYPE)),
                lookup.findStatic(scheduler, "handoff", MethodType.methodType(CompletableFuture::class.java, Plugin::class.java, World::class.java, Runnable::class.java)),
                phase.enumConstants.first { (it as Enum<*>).name == "PRE" },
            )
        } catch (e: ReflectiveOperationException) {
            problem = "この版の ChiyoMixin には対応していません: $e"
            null
        }
    }

    override fun scheduleWorldTick(plugin: Plugin, world: World, tick: Runnable): TickHandle {
        val api = api!!
        val hook = api.registerHook.invokeWithArguments(plugin, world, api.beforeTick, tick)
        return TickHandle { api.cancelHook.invokeWithArguments(hook) }
    }

    override fun handoff(plugin: Plugin, world: World, task: Runnable) {
        api!!.handoff.invokeWithArguments(plugin, world, task)
    }

    /** `Bukkit.isPrimaryThread()` is true on world threads as well, so the main thread is remembered instead. */
    override fun runGlobal(plugin: Plugin, task: Runnable) {
        if (Thread.currentThread() === main) task.run() else Bukkit.getScheduler().runTask(plugin, task)
    }

    private companion object {
        const val PACKAGE = "world.chiyomixin.thread"
    }
}
