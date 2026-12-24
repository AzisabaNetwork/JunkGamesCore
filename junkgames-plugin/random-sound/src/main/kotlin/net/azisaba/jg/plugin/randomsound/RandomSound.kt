package net.azisaba.jg.plugin.randomsound

import net.azisaba.jg.sdk.GuidePage
import net.azisaba.jg.sdk.JunkGame
import net.azisaba.jg.sdk.event.JunkGameHandler
import net.azisaba.jg.sdk.event.JunkGameListener
import net.azisaba.jg.sdk.event.PlayerJoinEvent as GameJoinEvent
import net.azisaba.jg.sdk.event.PlayerQuitEvent as GameQuitEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.GameRules
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.Registry
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.WorldCreator
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.FoodLevelChangeEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.generator.ChunkGenerator
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Vector
import org.bukkit.persistence.PersistentDataType
import kotlin.random.Random

/**
 * RandomSound: plays a random sound when a player joins, and when they left-click with a stick in
 * the rhythm world. Ported from the Spigot 1.17 version. The rhythm world makes itself and is
 * entered through the selection screen.
 */
class RandomSound : JunkGame(), Listener {
    override val displayName: Component = Component.text("リズムワールド", NamedTextColor.GREEN)
    override val favicon: Material = Material.NOTE_BLOCK
    override val category: String = "その他"
    override val lore: List<Component> = listOf(Component.text("棒を振るとランダムな音が鳴る。それだけ", NamedTextColor.GRAY))
    override val priority: Int = 900
    override val guide: List<GuidePage> = listOf(
        GuidePage(Material.NOTE_BLOCK, Component.text("ようこそリズムワールドへ"), Component.text("音を鳴らすだけの場所です。目的も勝ち負けもありません。")),
        GuidePage(Material.STICK, Component.text("棒を振ろう"), Component.text("もらった棒を左クリックで振ると、ランダムな音が鳴ります。")),
        GuidePage(Material.NAME_TAG, Component.text("音の名前が出る"), Component.text("鳴った音の名前が、画面の下に出ます。")),
        GuidePage(Material.JUKEBOX, Component.text("それだけ"), Component.text("本当にそれだけです。友だちと合奏してみましょう。")),
    )

    private lateinit var sounds: List<Sound>
    private lateinit var rhythmWorld: String
    private var joinDelay = 140L

    override fun onEnable() {
        saveDefaultConfig()
        rhythmWorld = config.getString("rhythm-world", "RhythmWorld")!!
        joinDelay = config.getLong("join-delay-ticks", 140)
        val excluded = config.getStringList("excluded-sounds").toSet()
        // Sound is a registry (not an enum) since 1.21.3
        sounds = Registry.SOUND_EVENT.filter { Registry.SOUND_EVENT.getKey(it)?.toString() !in excluded }
        addWorld(rhythmWorld)
        if (Bukkit.getWorld(rhythmWorld) == null) createWorld()
        server.pluginManager.registerEvents(this, this)
        addListener(StickListener(this))
    }

    /** Empty but for a floor of note blocks. */
    private fun createWorld() {
        val world = WorldCreator(rhythmWorld).generator(Empty).generateStructures(false).createWorld() ?: return logger.warning("ワールド $rhythmWorld を作れませんでした")
        for (x in -12..12) for (z in -12..12) {
            val block = world.getBlockAt(x, 64, z)
            if (block.type.isAir) block.setType(if ((x + z) % 2 == 0) Material.NOTE_BLOCK else Material.JUKEBOX, false)
        }
        world.time = 18000
        for (rule in listOf(GameRules.ADVANCE_TIME, GameRules.ADVANCE_WEATHER, GameRules.SPAWN_MOBS)) world.setGameRule(rule, false)
    }

    private object Empty : ChunkGenerator() {
        override fun getFixedSpawnLocation(world: World, random: java.util.Random) = Location(world, 0.5, 65.0, 0.5)
    }

    override fun onJunkGameCommand(player: Player) {
        val world = worlds.firstOrNull() ?: return player.sendRichMessage("<red>リズムワールドが読み込まれていません")
        player.teleportAsync(world.spawnLocation)
    }

    @EventHandler
    fun onFall(e: PlayerMoveEvent) {
        if (e.to.y >= 40 || e.to.world.name != rhythmWorld) return
        e.player.velocity = Vector()
        e.player.fallDistance = 0f
        e.player.teleport(e.to.world.spawnLocation)
    }

    /** Nobody gets hurt by making noise. */
    @EventHandler(ignoreCancelled = true)
    fun onDamage(e: EntityDamageEvent) {
        if (e.entity is Player && e.entity.world.name == rhythmWorld && e.cause != EntityDamageEvent.DamageCause.KILL) e.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onFood(e: FoodLevelChangeEvent) {
        if (e.entity.world.name == rhythmWorld) e.isCancelled = true
    }

    private fun randomSound(): Sound = sounds[Random.nextInt(sounds.size)]

    @EventHandler
    fun onJoin(e: PlayerJoinEvent) {
        val player = e.player
        val location = player.location
        val sound = randomSound()
        val volume = Random.nextInt(100).toFloat()
        // the old version used java.util.Timer (an extra thread); use the player's scheduler instead
        player.scheduler.runDelayed(this, { player.playSound(location, sound, volume, 1f) }, null, joinDelay)
    }

    @EventHandler
    fun onInteract(e: PlayerInteractEvent) {
        if (e.hand != EquipmentSlot.HAND) return
        if (e.action != Action.LEFT_CLICK_AIR && e.action != Action.LEFT_CLICK_BLOCK) return
        val player = e.player
        if (player.world.name != rhythmWorld) return
        if (player.inventory.itemInMainHand.type != Material.STICK) return
        val sound = randomSound()
        val location = player.location
        player.sendActionBar(Component.text(Registry.SOUND_EVENT.getKey(sound)?.toString() ?: "?", NamedTextColor.DARK_RED).append(Component.text(" のサウンド再生")))
        player.playSound(location, sound, Random.nextInt(100).toFloat(), 1f)
        player.spawnParticle(Particle.NOTE, location, 10, 1.0, 1.0, 1.0, 10.0)
    }
}

/**
 * Gives the stick on entering and takes it back on leaving. Not part of the game class: that one has
 * a one-argument `call(JunkGameEvent)` itself, which the event engine would take for a handler.
 */
class StickListener(game: RandomSound) : JunkGameListener {
    private val stickKey = NamespacedKey(game, "stick")

    private fun isStick(item: ItemStack?) = item != null && item.persistentDataContainer.has(stickKey, PersistentDataType.BYTE)

    @JunkGameHandler
    fun onEnter(e: GameJoinEvent) {
        val stick = ItemStack(Material.STICK).apply {
            editMeta {
                it.itemName(Component.text("音の鳴る棒", NamedTextColor.GOLD))
                it.persistentDataContainer.set(stickKey, PersistentDataType.BYTE, 1)
            }
        }
        if (e.player.inventory.none { isStick(it) }) e.player.inventory.addItem(stick)
        e.player.sendRichMessage("<gray>棒を左クリックで振ると、ランダムな音が鳴ります")
    }

    /** The stick stays here. */
    @JunkGameHandler
    fun onLeave(e: GameQuitEvent) {
        val inventory = e.player.inventory
        inventory.contents.forEachIndexed { i, item -> if (isStick(item)) inventory.setItem(i, null) }
    }
}
