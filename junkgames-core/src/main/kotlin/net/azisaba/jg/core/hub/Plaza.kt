package net.azisaba.jg.core.hub

import io.papermc.paper.datacomponent.item.ResolvableProfile
import net.azisaba.jg.sdk.Leaderboard
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Color
import org.bukkit.GameMode
import org.bukkit.GameRules
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Display
import org.bukkit.entity.Entity
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Mannequin
import org.bukkit.entity.Player
import org.bukkit.entity.TextDisplay
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.scheduler.BukkitTask
import org.joml.Matrix4f
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The lobby the plugin builds in an empty lobby world: a guide for every category of games (click
 * for its menu, found through the locator bar), and a podium where the best players stand in person.
 * Blocks stay in the world; guides and texts are put up again at every start. Who has the resource pack
 * also sees stalls, signs and trophies; the signs turn on the client, a quarter every [TURN] ticks.
 */
class Plaza private constructor(private val hub: Hub, private val spawn: Location) : Listener {
    private class Guide(val category: String, val body: Mannequin, val sign: TextDisplay)

    private val world: World = spawn.world
    private val x = spawn.blockX
    private val y = spawn.blockY - 1
    private val z = spawn.blockZ
    private val mm = MiniMessage.miniMessage()
    private val guides = ArrayList<Guide>()
    private val models = ArrayList<ItemDisplay>()
    private val signs = ArrayList<ItemDisplay>()
    private var quarter = 0
    private val winners = ArrayList<Pair<Mannequin, TextDisplay>>()
    private var boardSign: TextDisplay? = null
    private var board = -1
    private var standing: List<Leaderboard.Place> = emptyList()
    private var task: BukkitTask? = null
    private var ticks = 0
    private val lastTalk = ConcurrentHashMap<UUID, Int>()

    // ---------------------------------------------------------------- blocks

    private fun set(dx: Int, dy: Int, dz: Int, m: Material) = world.getBlockAt(x + dx, y + dy, z + dz).setType(m, false)

    private fun build() {
        for (dx in -RADIUS..RADIUS) for (dz in -RADIUS..RADIUS) {
            val d = hypot(dx.toDouble(), dz.toDouble())
            if (d > RADIUS + 0.4) continue
            set(
                dx, 0, dz,
                when {
                    d > RADIUS - 1 -> Material.POLISHED_DEEPSLATE
                    d in 14.5..15.6 -> Material.SEA_LANTERN
                    d < 3.4 -> Material.POLISHED_DIORITE
                    d < 4.4 -> Material.SEA_LANTERN
                    abs(dx) < 2 || abs(dz) < 2 -> Material.SMOOTH_QUARTZ
                    d < 14.5 -> Material.STONE_BRICKS
                    else -> Material.GRASS_BLOCK
                },
            )
            for (depth in 1..3) if (d < RADIUS - depth * 2.5) set(dx, -depth, dz, if (depth == 1) Material.DIRT else Material.STONE)
        }
        // a rail, so nobody walks off
        for (i in 0 until 720) {
            val a = PI * 2 * i / 720
            set((cos(a) * (RADIUS - 0.4)).toInt(), 1, (sin(a) * (RADIUS - 0.4)).toInt(), Material.DEEPSLATE_TILE_WALL)
        }
        for (i in 0 until 8) {
            val a = PI * 2 * (i + 0.5) / 8
            tree((cos(a) * 19).toInt(), (sin(a) * 19).toInt())
        }
        // the podium: second, first, third
        for ((dx, height) in listOf(-3 to 2, 0 to 3, 3 to 1)) for (ox in -1..1) for (oz in -1..1) for (h in 1..height) {
            set(dx + ox, h, PODIUM + oz, if (h == height) listOf(Material.COPPER_BLOCK, Material.IRON_BLOCK, Material.GOLD_BLOCK)[height - 1] else Material.SMOOTH_QUARTZ)
        }
    }

    private fun tree(dx: Int, dz: Int) {
        // keep the podium in view
        if (abs(dx) < 9 && dz > 0) return
        val leaves = Material.CHERRY_LEAVES.createBlockData().also { (it as org.bukkit.block.data.type.Leaves).isPersistent = true }
        for (h in 1..4) set(dx, h, dz, Material.CHERRY_LOG)
        for (ox in -2..2) for (oz in -2..2) for (h in 4..6) {
            if (abs(ox) + abs(oz) + (h - 4) > 3 || h < 5 && ox == 0 && oz == 0) continue
            world.getBlockAt(x + dx + ox, y + h, z + dz + oz).setBlockData(leaves, false)
        }
    }

    // ---------------------------------------------------------------- guides and winners

    /** After every game has been registered. */
    fun open() {
        world.setGameRule(GameRules.LOCATOR_BAR, true)
        // guides are not saved, so they must not be unloaded either
        chunks().forEach { (cx, cz) -> world.addPluginChunkTicket(cx, cz, hub.core.plugin) }
        val categories = hub.entriesByCategory().mapValues { it.value.first().favicon }.toList()
        categories.forEachIndexed { i, (category, icon) ->
            // an arc in front of the arriving, open towards the podium
            val a = PI / 2 + (if (i % 2 == 0) 1 else -1) * (0.5 + i / 2 * 0.42)
            val at = Location(world, x + 0.5 + cos(a) * 11, y + 1.0, z + 0.5 + sin(a) * 11)
            at.direction = spawn.toVector().subtract(at.toVector()).setY(0)
            val color = COLORS[i % COLORS.size]
            val body = stand(at) {
                it.profile = SKINS[i % SKINS.size].let { skin -> ResolvableProfile.resolvableProfile().skinPatch { p -> p.body(Key.key("minecraft", "entity/player/wide/$skin")) }.build() }
                it.equipment.setItemInMainHand(ItemStack(icon))
                it.setWaypointColor(color)
                it.getAttribute(Attribute.WAYPOINT_TRANSMIT_RANGE)?.baseValue = 200.0
            }
            guides += Guide(category, body, text(at.clone().add(0.0, 2.35, 0.0), 1.1f))
            // the models look north, a yaw of 180; their floor is a block and a half below their middle
            val turn = ((180f - at.yaw) / 180f * PI).toFloat()
            model(at, "booth", Matrix4f().rotateY(turn).scale(BOOTH).translate(0f, 1.5f, 0f), color)
            signs += model(at.clone().add(0.0, 3 * BOOTH + 0.75, 0.0), "sign_" + (SIGNS[category] ?: "other"), spin(0))
        }
        for ((dx, height, scale) in listOf(Triple(0, 3, 1.3), Triple(-3, 2, 1.1), Triple(3, 1, 1.0))) {
            val at = Location(world, x + dx + 0.5, y + height + 1.0, z + PODIUM + 0.5, 180f, 0f)
            winners += stand(at) { it.getAttribute(Attribute.SCALE)?.baseValue = scale } to text(at.clone().add(0.0, 2.1 * scale + 0.2, 0.0), 1f)
        }
        for (side in listOf(-5.6, 5.6)) model(Location(world, x + 0.5 + side, y + 1.0, z + PODIUM + 0.5), "trophy", Matrix4f().scale(1.6f).translate(0f, 1.5f, 0f))
        boardSign = text(Location(world, x + 0.5, y + 8.2, z + PODIUM + 0.5), 2f)
        task = hub.core.plugin.server.scheduler.runTaskTimer(hub.core.plugin, Runnable { tick() }, 1, 4)
    }

    private fun stand(at: Location, change: (Mannequin) -> Unit) = world.spawn(at, Mannequin::class.java) {
        it.isPersistent = false
        it.isImmovable = true
        it.isInvulnerable = true
        it.isSilent = true
        it.isCollidable = false
        it.description = null
        it.getAttribute(Attribute.WAYPOINT_TRANSMIT_RANGE)?.baseValue = 0.0
        change(it)
    }

    private fun text(at: Location, size: Float) = world.spawn(at, TextDisplay::class.java) {
        it.isPersistent = false
        it.billboard = Display.Billboard.VERTICAL
        it.backgroundColor = Color.fromARGB(70, 0, 0, 0)
        it.transformation = it.transformation.apply { scale.set(size) }
    }

    private fun model(at: Location, name: String, pose: Matrix4f, color: Color? = null) = world.spawn(at.clone().apply { yaw = 0f; pitch = 0f }, ItemDisplay::class.java) {
        it.isPersistent = false
        it.isVisibleByDefault = false
        it.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.NONE
        it.brightness = Display.Brightness(15, 15)
        it.setItemStack(ItemStack(Material.PAPER).apply {
            editMeta { meta ->
                meta.itemModel = NamespacedKey("junkgames", name)
                if (color != null) meta.setCustomModelDataComponent(meta.customModelDataComponent.apply { colors = listOf(color) })
            }
        })
        // items are drawn turned around in displays
        it.setTransformationMatrix(Matrix4f(pose).rotateY(PI.toFloat()))
    }.also { models += it }

    private fun spin(quarter: Int) = Matrix4f().rotateY((quarter * PI / 2).toFloat())

    /** Without the pack a model would be a purple block. */
    private fun reveal(p: Player) {
        val dressed = hub.hasResourcePack(p)
        for (m in models) if (p.canSee(m) != dressed) if (dressed) p.showEntity(hub.core.plugin, m) else p.hideEntity(hub.core.plugin, m)
    }

    private fun tick() {
        val players = world.players
        ticks++
        if (players.isEmpty()) return
        if (ticks % 5 == 0) players.forEach(::reveal)
        if (ticks % (TURN / 4) == 0) {
            quarter = (quarter + 1) % 4
            for (s in signs) {
                s.interpolationDelay = 0
                s.interpolationDuration = TURN
                s.setTransformationMatrix(spin(quarter))
            }
        }
        for (g in guides) {
            // look at whoever is close
            val near = players.minBy { it.location.distanceSquared(g.body.location) }
            val to = near.eyeLocation.toVector().subtract(g.body.eyeLocation.toVector())
            if (to.lengthSquared() !in 0.1..64.0) continue
            val look = g.body.location.setDirection(to)
            g.body.setRotation(look.yaw, look.pitch)
        }
        if (ticks % 10 == 1) {
            val entries = hub.entriesByCategory()
            for (g in guides) {
                val list = entries[g.category].orEmpty()
                val waiting = list.sumOf { it.waiting() }
                g.sign.text(mm.deserialize("<yellow><bold>${mm.escapeTags(g.category)}</bold>\n<white>${list.size}種類 <green>● ${list.sumOf { it.playerCount() }}人" + (if (waiting > 0) "\n<gold>参加者募集中!" else "") + "\n<gray>クリックで選ぶ"))
            }
        }
        if (ticks % 60 == 1) nextBoard() else if (ticks % 5 == 0) dress()
    }

    /** The figures wear the skins of the players, as soon as those are known. */
    private fun dress() = winners.zip(standing).forEach { (figure, place) ->
        val profile = ResolvableProfile.resolvableProfile(hub.skins.of(place.id, place.name))
        if (figure.first.profile != profile) figure.first.profile = profile
    }

    /** The next leaderboard somebody is on; empty places wait for somebody. */
    private fun nextBoard() {
        val boards = hub.leaderboards
        var shown: Leaderboard? = null
        var top: List<Leaderboard.Place> = emptyList()
        for (i in boards.indices) {
            board = (board + 1) % boards.size
            shown = boards[board]
            top = shown.top()
            if (top.isNotEmpty()) break
        }
        boardSign?.text(mm.deserialize("<gold><bold>♛ </bold>").append(shown?.title ?: Component.text("ランキング")).append(mm.deserialize("<gold><bold> ♛")))
        winners.forEachIndexed { i, (body, sign) ->
            val place = top.getOrNull(i)
            body.isInvisible = place == null
            val medal = listOf("<gold>1位", "<gray>2位", "<#cd7f32>3位")[i]
            sign.text(if (place == null) mm.deserialize("$medal\n<dark_gray>空席") else mm.deserialize("$medal\n").append(Component.text(place.name, NamedTextColor.WHITE)).appendNewline().append(place.value))
        }
        standing = top
        dress()
        if (top.isNotEmpty()) world.spawnParticle(Particle.HAPPY_VILLAGER, x + 0.5, y + 5.0, z + PODIUM + 0.5, 20, 3.0, 1.0, 0.5)
    }

    private fun chunks() = (((x - RADIUS) shr 4)..((x + RADIUS) shr 4)).flatMap { cx -> (((z - RADIUS) shr 4)..((z + RADIUS) shr 4)).map { cx to it } }

    fun close() {
        task?.cancel()
        chunks().forEach { (cx, cz) -> world.removePluginChunkTicket(cx, cz, hub.core.plugin) }
        (guides.flatMap { listOf(it.body, it.sign) } + winners.flatMap { listOf(it.first, it.second) } + models + listOfNotNull(boardSign)).forEach { it.remove() }
    }

    // ---------------------------------------------------------------- behaviour

    private fun talk(p: Player, e: Entity): Boolean {
        val now = p.server.currentTick
        // one click can arrive as several events
        fun once() = (lastTalk.put(p.uniqueId, now) ?: -99).let { now - it > 5 }
        guides.firstOrNull { it.body == e }?.let { g ->
            if (once()) {
                p.playSound(e.location, Sound.ENTITY_VILLAGER_YES, 0.7f, 1.2f)
                g.body.swingMainHand()
                hub.menu.category(p, g.category)
            }
            return true
        }
        return winners.any { it.first == e }
    }

    @EventHandler
    fun onUse(e: PlayerInteractEntityEvent) {
        if (e.player.world == world && talk(e.player, e.rightClicked)) e.isCancelled = true
    }

    @EventHandler
    fun onUseAt(e: PlayerInteractAtEntityEvent) = onUse(e)

    @EventHandler(priority = EventPriority.LOW)
    fun onHit(e: EntityDamageByEntityEvent) {
        val p = e.damager as? Player ?: return
        if (p.world == world && talk(p, e.entity)) e.isCancelled = true
    }

    /** Nothing happens to anybody here. */
    @EventHandler(ignoreCancelled = true)
    fun onDamage(e: EntityDamageEvent) {
        if (e.entity.world == world && e.entity is Player) e.isCancelled = true
    }

    private fun guards(p: Player) = p.world == world && p.gameMode != GameMode.CREATIVE

    @EventHandler(ignoreCancelled = true)
    fun onBreak(e: BlockBreakEvent) {
        if (guards(e.player)) e.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onPlace(e: BlockPlaceEvent) {
        if (guards(e.player)) e.isCancelled = true
    }

    /** Items of other games (buckets, eggs, TNT …) do nothing in the lobby. */
    @EventHandler
    fun onInteract(e: PlayerInteractEvent) {
        if (guards(e.player) && (e.hand == EquipmentSlot.HAND || e.hand == EquipmentSlot.OFF_HAND)) e.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onMove(e: PlayerMoveEvent) {
        if (e.to.world == world && e.to.y < y - 12) e.player.teleport(hub.getSpawn())
    }

    companion object {
        private const val RADIUS = 24
        private const val PODIUM = 17
        private val COLORS = listOf(0x3CC8E0, 0xE8484C, 0x7CCB4A, 0xF5C93A, 0xEE6FB0, 0xF58F35, 0x35B8A2, 0x4A78E8, 0x3F9450, 0x9A62DC).map { Color.fromRGB(it) }
        private const val BOOTH = 1.4f
        private const val TURN = 80
        private val SIGNS = mapOf(
            "広告のアレ" to "ad", "サバイバル" to "survival", "PvP" to "pvp", "アクション" to "action", "レース" to "race", "鬼ごっこ・役職" to "role",
            "頭脳・建築" to "brain", "パーティー" to "party", "アスレチック" to "parkour",
        )
        private val SKINS = listOf("alex", "ari", "efe", "kai", "makena", "noor", "steve", "sunny", "zuri")

        /** Builds the plaza when the lobby is empty, and runs it where it was built before. */
        fun prepare(hub: Hub, spawn: Location, mode: String): Plaza? {
            if (mode == "never") return null
            val key = NamespacedKey(hub.core.plugin, "plaza")
            val plaza = Plaza(hub, spawn.clone())
            val data = spawn.world.persistentDataContainer
            if (!data.has(key, PersistentDataType.INTEGER)) {
                if (!plaza.isEmpty()) return null
                plaza.build()
                data.set(key, PersistentDataType.INTEGER, 1)
                hub.core.plugin.logger.info("ロビーを作りました")
            }
            return plaza
        }
    }

    /** Nothing here but the bare platform earlier versions made. */
    private fun isEmpty(): Boolean {
        for (dx in -RADIUS..RADIUS) for (dz in -RADIUS..RADIUS) for (dy in -4..10) {
            val m = world.getBlockAt(x + dx, y + dy, z + dz).type
            if (m.isAir || m == Material.SMOOTH_STONE && dy == 0 && abs(dx) <= 3 && abs(dz) <= 3) continue
            return false
        }
        return true
    }
}
