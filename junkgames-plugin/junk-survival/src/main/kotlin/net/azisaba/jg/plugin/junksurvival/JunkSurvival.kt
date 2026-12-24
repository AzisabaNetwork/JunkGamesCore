package net.azisaba.jg.plugin.junksurvival

import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Bukkit
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.WorldCreator
import org.bukkit.entity.Player
import net.azisaba.jg.sdk.GuidePage
import net.azisaba.jg.sdk.JunkGame
import org.bukkit.Material
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * JunkSurvival: a chaotic survival — breaking blocks drops random items and special items,
 * the world border grows with items and shrinks on death, and difficulty is chosen in the lobby.
 * Ported from the Spigot 1.17 version (3.2.1). A JunkGames SDK game: it owns the survival worlds
 * and is listed in the `/junkgames` selection screen.
 */
class JunkSurvival : JunkGame() {
    override val displayName: Component = Component.text("JunkSurvival", NamedTextColor.GREEN)
    override val favicon: Material = Material.GRASS_BLOCK
    override val category: String = "サバイバル"
    override val lore: List<Component> = listOf(
        Component.text("ブロックを壊すと何かが出る、めちゃくちゃなサバイバル", NamedTextColor.GRAY),
        Component.text("ワールドボーダーを広げて生き延びよう", NamedTextColor.GRAY),
    )
    override val priority: Int = 100
    override val guide: List<GuidePage> = listOf(
        GuidePage(Material.GRASS_BLOCK, Component.text("壊すと何かが出る"), Component.text("ブロックを壊すと、ランダムなアイテムがどっさり出てきます。何が出るかは運次第です。")),
        GuidePage(Material.PAPER, Component.text("世界を広げよう"), Component.text("紙のアイテム「ワールドボーダー拡張」を左クリックすると、みんなの行ける範囲が広がります。")),
        GuidePage(Material.TNT, Component.text("特殊アイテムに注意"), Component.text("どかーんは大爆発、びよーんは空へ、みちづれは誰かを倒します。使うのは自己責任で。")),
        GuidePage(Material.ENCHANTED_BOOK, Component.text("空に向かって右クリック"), Component.text("持っているアイテムに、とんでもないエンチャントが付くことがあります。")),
        GuidePage(Material.SKELETON_SKULL, Component.text("死ぬと世界が縮む"), Component.text("誰かが死ぬたびにボーダーが縮み、ジャイアントが出ます。難易度はチャットのボタンで変えられます。")),
    )

    /** Connect: to the spawn of the first survival world. */
    override fun onJunkGameCommand(player: Player) {
        val world = worlds.firstOrNull() ?: return player.sendRichMessage("<red>JunkSurvival のワールドが読み込まれていません")
        player.teleportAsync(world.spawnLocation)
    }

    val mm: MiniMessage = MiniMessage.miniMessage()
    lateinit var items: SpecialItems
        private set
    lateinit var survivalWorlds: Set<String>
        private set
    lateinit var lobbyWorld: String
        private set

    /** Difficulty chosen per player (default: super easy, like the old plugin). */
    val difficulty = ConcurrentHashMap<UUID, Difficulty>()
    val welcomeBar = BossBar.bossBar(Component.text("JunkSurvivalへようこそ!", NamedTextColor.RED), 1f, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS)

    override fun onEnable() {
        saveDefaultConfig()
        survivalWorlds = config.getStringList("survival-worlds").map { it.lowercase() }.toSet()
        config.getStringList("survival-worlds").forEach { addWorld(it) } // world partition (SDK)
        config.getStringList("survival-worlds").firstOrNull()?.let { createWorld(it) }
        lobbyWorld = config.getString("lobby-world", "world")!!
        Difficulty.entries.forEach { d -> d.divisor = config.getDouble("damage-divisor.${d.configKey}", d.divisor) }
        items = SpecialItems(this)

        server.pluginManager.registerEvents(SurvivalListener(this), this)
        server.pluginManager.registerEvents(SpecialItemListener(this), this)
        addListener(PlayerListener(this)) // SDK + Bukkit listener

        val cmd = GiveCommand(this)
        getCommand("junksurvivalgive")!!.apply {
            setExecutor(cmd)
            tabCompleter = cmd
        }

        getCommand("junksurvivaldifficulty")!!.setExecutor(DifficultyCommand(this))

        val interval = config.getLong("buff-interval-ticks", 50000)
        server.scheduler.runTaskTimer(this, Runnable { periodicBuff() }, interval, interval)
    }

    /** The main survival world makes itself, with a small border to be extended by the players. */
    private fun createWorld(name: String) {
        if (Bukkit.getWorld(name) != null) return
        val world = WorldCreator(name).createWorld() ?: return logger.warning("ワールド $name を作れませんでした")
        if (world.gameTime > 100) return // it was there, just not loaded
        world.worldBorder.center = world.spawnLocation
        world.worldBorder.size = config.getDouble("initial-border-size", 200.0)
        logger.info("ワールド $name を作りました")
    }

    /** Shown on arrival: the difficulty is one click away. */
    fun offerDifficulty(p: Player) = p.sendMessage(
        mm.deserialize("<gold>難易度を選べます:</gold> " + Difficulty.entries.joinToString(" ") { "<click:run_command:'/junksurvivaldifficulty ${it.configKey}'><hover:show_text:'クリックで変更'>[${it.label}]</hover></click>" }),
    )

    fun setDifficulty(p: Player, d: Difficulty) {
        if (difficulty.put(p.uniqueId, d) == d) p.sendMessage(mm.deserialize("<light_purple>すでにそのもーどだよ")) else p.sendMessage(mm.deserialize(d.message))
    }

    fun isSurvivalWorld(world: World?): Boolean = world != null && world.name.lowercase() in survivalWorlds

    /** To everyone in the survival worlds. */
    fun broadcast(miniMessage: String) {
        val message = mm.deserialize(miniMessage)
        Bukkit.getConsoleSender().sendMessage(message)
        Bukkit.getOnlinePlayers().forEach { if (isSurvivalWorld(it.world)) it.sendMessage(message) }
    }

    /** The "everything at 255" buff of the old plugin. */
    fun applyBuffs(p: Player, withStrength: Boolean) {
        val types = buildList {
            add(PotionEffectType.INSTANT_HEALTH)
            add(PotionEffectType.REGENERATION)
            add(PotionEffectType.RESISTANCE)
            add(PotionEffectType.CONDUIT_POWER)
            add(PotionEffectType.SATURATION)
            if (withStrength) add(PotionEffectType.STRENGTH)
            add(PotionEffectType.WATER_BREATHING)
            add(PotionEffectType.INVISIBILITY)
        }
        types.forEach { p.addPotionEffect(PotionEffect(it, 4000, 255)) }
    }

    /** The buffs stay in the survival worlds. */
    fun removeBuffs(p: Player) = p.activePotionEffects.forEach { if (it.amplifier >= 127 || it.amplifier < 0) p.removePotionEffect(it.type) }

    private fun periodicBuff() {
        for (p in Bukkit.getOnlinePlayers()) {
            if (!isSurvivalWorld(p.world)) continue
            p.sendMessage(mm.deserialize("<green><bold>junkSurvival</bold></green>対象ワールドにいる\n<green><bold>全プレイヤーに一定時間のバフが付与されたよ！"))
            applyBuffs(p, withStrength = true)
            p.world.playSound(p.location, Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f)
        }
    }
}

enum class Difficulty(val configKey: String, var divisor: Double, val block: org.bukkit.Material, val message: String) {
    SUPER_EASY("super_easy", 95.0, org.bukkit.Material.EMERALD_BLOCK, "<green>すーぱーいーじーもーどおおおおお！！！！！"),
    EASY("easy", 80.0, org.bukkit.Material.DIAMOND_BLOCK, "<aqua>いーじーもーどおおおおお！！！！！"),
    NORMAL("normal", 75.0, org.bukkit.Material.IRON_BLOCK, "<bold>のーまるもーど"),
    HARD("hard", 50.0, org.bukkit.Material.REDSTONE_BLOCK, "<red>きついかもよ？"),
    ;

    val label get() = when (this) {
        SUPER_EASY -> "<green>すーぱーいーじー</green>"
        EASY -> "<aqua>いーじー</aqua>"
        NORMAL -> "<white>のーまる</white>"
        HARD -> "<red>はーど</red>"
    }
}
