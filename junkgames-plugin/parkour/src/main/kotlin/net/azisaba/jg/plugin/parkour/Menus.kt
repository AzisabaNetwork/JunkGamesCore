package net.azisaba.jg.plugin.parkour

import net.azisaba.jg.ui.InventoryUI
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.Statistic
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.SkullMeta
import org.bukkit.persistence.PersistentDataType

private fun sizeFor(slots: Int): Int = (((slots.coerceAtLeast(1) + 8) / 9).coerceIn(1, 6)) * 9

/**
 * Base of the chest menus, built on the SDK's [InventoryUI] (JunkGamesCore routes the clicks).
 * Unlike [InventoryUI.addListener], a button gets the click event (left and right clicks differ).
 */
open class ParkourMenu(protected val game: ParkourGame, player: Player, size: Int, title: String) :
    InventoryUI(player, Bukkit.createInventory(null, size, legacy(title))) {
    private val actions = HashMap<Int, (InventoryClickEvent) -> Unit>()
    protected val user: User = game.users[player]
    protected val size: Int = inventory.size

    protected fun fill() {
        val pane = ItemStack(Material.LIGHT_GRAY_STAINED_GLASS_PANE).named(" ")
        for (i in 0 until size) if (inventory.getItem(i) == null) inventory.setItem(i, pane)
    }

    protected fun button(slot: Int, item: ItemStack, action: ((InventoryClickEvent) -> Unit)? = null) {
        if (slot !in 0 until size) return
        inventory.setItem(slot, item)
        if (action != null) actions[slot] = action else actions.remove(slot)
    }

    /** Opens another menu (or teleports…) after the click event, not inside it. */
    protected fun later(task: () -> Unit) {
        game.server.scheduler.runTask(game, Runnable { if (player.isOnline) task() })
    }

    override fun onClick(event: InventoryClickEvent) {
        event.isCancelled = true
        if (event.clickedInventory !== inventory) return
        actions[event.slot]?.invoke(event)
    }
}

/** Courses of a category. Rank-up courses are shown up to the next rank. */
class CourseListMenu(game: ParkourGame, player: Player, private val category: CourseCategory) :
    ParkourMenu(game, player, sizeOf(game, player, category), category.displayName) {
    init {
        val courses = coursesOf(game, game.users[player], category)
        val courseSlots = size - 9
        courses.take(courseSlots).forEachIndexed { index, course ->
            button(index, icon(course)) {
                later {
                    val location = course.spawn.toLocation() ?: return@later player.warn("コースのワールドが読み込まれていません")
                    game.enter(user, course)
                    player.closeInventory()
                    player.teleportAsync(location).thenRun {
                        player.actionBar("${course.name}§r${course.prefixColor}にテレポートしました", "${course.prefixColor}You teleported to ${course.name}")
                    }
                }
            }
        }
        if (courses.size > courseSlots) game.logger.warning("${category.displayName} のコースが多すぎて一覧に入りきりません（${courses.size}個）")
        if (category.ranked && courses.size < courseSlots) {
            val name = player.tr("§b${category.displayName}ロビーにテレポートする", "§bTeleport to ${category.displayName} Lobby")
            button(size - 10, ItemStack(Material.NETHER_STAR).named(name)) {
                later {
                    val lobby = game.lobby() ?: return@later
                    game.exitCourse(user)
                    player.closeInventory()
                    player.teleportAsync(lobby)
                    player.actionBar("§b${category.displayName}ロビーにテレポートしました", "§bYou teleported to ${category.displayName} lobby")
                }
            }
        }
        // category tabs on the last row
        CourseCategory.entries.forEachIndexed { i, c ->
            button(size - 9 + i * 2, ItemStack(c.icon).named("§b${c.displayName}").glowing(c == category)) {
                if (c != category) later { CourseListMenu(game, player, c) }
            }
        }
        fill()
    }

    private fun icon(course: Course): ItemStack {
        val p = player
        val lore = ArrayList<String>()
        val areas = course.checkAreas.size
        val areaText = if (areas > 0) p.tr("$areas§7箇所", "$areas") else p.tr("無し", "None")
        lore += p.tr("§7チェックエリア @ §b$areaText", "§7Check Areas @ §b$areaText")
        lore += p.tr("§7初回/通常報酬 @ §b${course.reward(false)}§7/§b${course.reward(true)}§7コイン", "§7First/Normal Reward @ §b${course.reward(false)}§7/§b${course.reward(true)} §7Coins")
        val ta = if (course.timeAttack) p.tr("§b有効", "§bEnable") else p.tr("§7無効", "§7Disable")
        lore += p.tr("§7タイムアタック @ $ta", "§7Time Attack @ $ta")
        if (course.description.isNotEmpty()) {
            lore += ""
            lore += course.description
        }
        if (course.timeAttack) {
            val top = course.topRecords()
            if (top.isNotEmpty()) {
                lore += ""
                lore += p.tr("§7上位§b${top.size}§7件の記録", "§7Top §b${top.size}§7 Records")
                top.forEachIndexed { i, (uuid, time) ->
                    val name = Bukkit.getOfflinePlayer(uuid).name ?: "?"
                    lore += p.tr("§b${i + 1}§7位 §b$name §7@ §b${formatTime(time)}", "§b${i + 1}§7. §b$name §7@ §b${formatTime(time)}")
                }
                course.records[user.uuid]?.let {
                    lore += ""
                    lore += p.tr("§7自己最高記録 @ §b${formatTime(it)}", "§7Personal Best @ §b${formatTime(it)}")
                }
            }
        }
        lore += ""
        lore += p.tr("§bクリックするとテレポートします！", "§bClick to teleport!")
        return ItemStack(Material.PRISMARINE_SHARD).named(course.name, lore).glowing(course.name in user.cleared)
    }

    companion object {
        fun coursesOf(game: ParkourGame, user: User, category: CourseCategory): List<Course> =
            if (category.ranked) {
                game.courses.enabled(category).filter { (it.rank ?: 0) <= user.rank(category) + 1 }.sortedBy { it.rank ?: 0 }
            } else {
                game.courses.enabled(category).sortedBy { it.plainName }
            }

        private fun sizeOf(game: ParkourGame, player: Player, category: CourseCategory): Int {
            val n = coursesOf(game, game.users[player], category).size + if (category.ranked) 1 else 0
            return sizeFor(n + 9)
        }
    }
}

/**
 * Courses of the current course's category where the player has checkpoints.
 * Right click: teleport to the latest (or last) checkpoint. Left click: every checkpoint of that course.
 */
class CheckpointListMenu(game: ParkourGame, player: Player, private val latest: Boolean) :
    ParkourMenu(game, player, sizeFor(entries(game, player, latest).size), title(game, player, latest)) {
    init {
        val current = user.currentCourse
        entries(game, player, latest).take(size).forEachIndexed { slot, (course, checkpoint) ->
            val (major, pos) = checkpoint
            val type = typeName(player, latest)
            val item = ItemStack(Material.PRISMARINE_CRYSTALS, (major + 1).coerceIn(1, 64))
                .named(
                    "${course.prefixColor}${major + 1} §7@ ${course.prefixColor}${course.name}",
                    listOf(
                        player.tr("§7: §b右クリック §7@ このチェックポイントにテレポートします。", "§7: §bRight click §7@ Teleport to this checkpoint."),
                        player.tr("§7: §b左クリック §7@ このアスレ内で設定したチェックポイントの一覧を開きます。", "§7: §bLeft click §7@ Open the checkpoints of this parkour."),
                    ),
                ).glowing(course === current)
            button(slot, item) { e ->
                if (e.isRightClick) {
                    later {
                        val location = pos.toLocation() ?: return@later
                        if (user.currentCourse !== course) game.enter(user, course)
                        player.closeInventory()
                        player.teleportAsync(location).thenRun {
                            player.actionBar(
                                "${course.name}§r${course.prefixColor}の${type}チェックポイント${major + 1}にテレポートしました",
                                "${course.prefixColor}You teleported to $type checkpoint${major + 1} in ${course.name}",
                            )
                        }
                    }
                } else if (e.isLeftClick) {
                    later { CourseCheckpointMenu(game, player, course) }
                }
            }
        }
        fill()
    }

    companion object {
        private fun typeName(p: Player, latest: Boolean) = if (latest) p.tr("最新", "Latest") else p.tr("最終", "Last")

        fun entries(game: ParkourGame, player: Player, latest: Boolean): List<Pair<Course, Pair<Int, Pos>>> {
            val user = game.users[player]
            val category = user.currentCourse?.category ?: return emptyList()
            return game.courses.enabled(category).sortedBy { it.plainName }.mapNotNull { course ->
                (if (latest) user.latestCheckpoint(course) else user.lastCheckpoint(course))?.let { course to it }
            }
        }

        private fun title(game: ParkourGame, player: Player, latest: Boolean): String {
            val category = game.users[player].currentCourse?.category?.displayName ?: ""
            val type = typeName(player, latest)
            return player.tr("${category}内の${type}チェックポイント一覧", "$type Checkpoints in $category")
        }
    }
}

/** Every checkpoint of one course. */
class CourseCheckpointMenu(game: ParkourGame, player: Player, private val course: Course) :
    ParkourMenu(game, player, sizeFor(game.users[player].checkpointsOf(course).size), course.plainName) {
    init {
        user.checkpointsOf(course).take(size).forEachIndexed { slot, (major, pos) ->
            val item = ItemStack(Material.PRISMARINE_CRYSTALS, (major + 1).coerceIn(1, 64)).named(
                "${course.prefixColor}${major + 1} §7@ ${course.name}",
                listOf(player.tr("§7: §bクリック §7@ このチェックポイントにテレポートします。", "§7: §bClick §7@ Teleport to this checkpoint.")),
            )
            button(slot, item) {
                later {
                    val location = pos.toLocation() ?: return@later
                    if (user.currentCourse !== course) game.enter(user, course)
                    player.closeInventory()
                    player.teleportAsync(location).thenRun {
                        player.actionBar(
                            "${course.name}§r${course.prefixColor}のチェックポイント${major + 1}にテレポートしました",
                            "${course.prefixColor}You teleported to ${course.name} checkpoint${major + 1}",
                        )
                    }
                }
            }
        }
        fill()
    }
}

/** Profile and settings. */
class ProfileMenu(game: ParkourGame, player: Player) : ParkourMenu(game, player, 9, player.tr("プロフィール", "My Profile")) {
    init {
        val p = player
        fun line(ja: String, en: String, value: Any) = "§7: §b${p.tr(ja, en)} §7@ §b$value"
        val head = ItemStack(Material.PLAYER_HEAD).apply { editMeta(SkullMeta::class.java) { it.owningPlayer = p } }.named(
            "§b${p.name}",
            listOf(
                "",
                line("Updateランク", "Update Rank", user.updateRank),
                line("Extendランク", "Extend Rank", user.extendRank),
                "",
                line("ジャンプ数", "Jumps", p.getStatistic(Statistic.JUMP)),
                line("所持コイン数", "Coins", user.coins),
                line("総プレイ時間", "Time Played", "${p.getStatistic(Statistic.PLAY_ONE_MINUTE) / 72000}h"),
            ),
        )
        button(1, head)
        button(4, ItemStack(Material.PRISMARINE_SLAB).named("§b" + p.tr("スコアボードオプション", "Scoreboard Options")).glowing()) {
            later { ScoreboardSettingsMenu(game, p) }
        }
        button(5, ItemStack(Material.PRISMARINE_BRICK_SLAB).named("§b" + p.tr("帽子を購入する", "Buy Hats")).glowing()) {
            later { BuyHatMenu(game, p) }
        }
        button(6, ItemStack(Material.DARK_PRISMARINE_SLAB).named("§b" + p.tr("帽子を被る", "Wear Hats")).glowing()) {
            later { WearHatMenu(game, p) }
        }
        button(7, ItemStack(Material.QUARTZ_SLAB).named("§b" + p.tr("ロビーにテレポートする", "Teleport to Lobby")).glowing()) {
            later {
                val lobby = game.lobby() ?: return@later
                game.exitCourse(user)
                p.closeInventory()
                p.teleportAsync(lobby)
                p.actionBar("§bロビーにテレポートしました", "§bYou teleported to lobby")
            }
        }
        fill()
    }
}

/** Which lines the status board shows. */
class ScoreboardSettingsMenu(game: ParkourGame, player: Player) :
    ParkourMenu(game, player, 27, player.tr("ステータスボードの表示設定", "Status Board Display Settings")) {
    private val slots = mapOf(
        BoardLine.SCOREBOARD to 0, BoardLine.UPDATE_RANK to 2, BoardLine.EXTEND_RANK to 4, BoardLine.JUMPS to 6, BoardLine.COINS to 8,
        BoardLine.TRACEUR to 18, BoardLine.TIME_PLAYED to 20, BoardLine.ONLINE_PLAYERS to 22, BoardLine.PING to 24, BoardLine.SERVER_ADDRESS to 26,
    )

    init {
        slots.keys.forEach { render(it) }
        fill()
    }

    private fun render(line: BoardLine) {
        val on = user.board[line] == true
        val name = player.tr(line.ja, line.en)
        button(slots.getValue(line), ItemStack(Material.OAK_SIGN).named((if (on) "§b" else "§7") + name).glowing(on)) {
            user.board[line] = !on
            render(line)
        }
    }

    override fun onClose(event: InventoryCloseEvent) {
        super.onClose(event)
        game.boards[player.uniqueId]?.reload()
    }
}

/** Hats not bought yet. */
class BuyHatMenu(game: ParkourGame, player: Player) :
    ParkourMenu(game, player, sizeFor(game.hats.count { it.id !in game.users[player].hats }), player.tr("帽子の購入", "Buy Hats")) {
    init {
        game.hats.filter { it.id !in user.hats }.take(size).forEachIndexed { slot, hat ->
            if (hat.value <= user.coins) {
                val item = hat.item().named(player.tr("§b${hat.name} §7@ §b${hat.value}コイン", "§b${hat.name} §7@ §b${hat.value} Coins"), listOf(player.tr("§7クリックで購入します。", "§7Click to buy.")))
                button(slot, item) {
                    if (hat.id in user.hats || hat.value > user.coins) return@button
                    user.withdraw(hat.value)
                    user.hats += hat.id
                    player.play(Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.75f)
                    player.actionBar("§b${hat.name}の帽子を購入しました", "§bYou bought a ${hat.name} hat")
                    later { BuyHatMenu(game, player) }
                }
            } else {
                val item = hat.item().named(
                    player.tr("§c${hat.name} §7@ §c${hat.value}コイン", "§c${hat.name} §7@ §c${hat.value} Coins"),
                    listOf(player.tr("§7コインが足りないため購入出来ません。", "§7You cannot buy it because you don't have enough coins.")),
                )
                button(slot, item) { player.play(Sound.BLOCK_ANVIL_PLACE, 1f, 1.75f) }
            }
        }
        fill()
    }
}

/** Bought hats to wear, and a button to take the hat off. */
class WearHatMenu(game: ParkourGame, player: Player) :
    ParkourMenu(game, player, sizeFor(game.users[player].hats.size + 1), player.tr("帽子を被る", "Wear Hats")) {
    init {
        val helmet = player.inventory.helmet
        val worn = helmet.persistentDataContainer.get(game.hatKey, PersistentDataType.INTEGER)
        var slot = 0
        for (hat in game.hats) {
            if (hat.id !in user.hats || hat.id == worn) continue
            if (slot >= size - 1) break
            button(slot++, hat.item().named("§b${hat.name}", listOf(player.tr("§7クリックすると被ります。", "§7Click to wear")))) {
                player.inventory.setHelmet(hat.item().named("§f${hat.name}").apply {
                    editMeta { it.persistentDataContainer.set(game.hatKey, PersistentDataType.INTEGER, hat.id) }
                })
                player.play(Sound.ITEM_ARMOR_EQUIP_CHAIN, 5f, 0.25f)
                player.actionBar("§c${hat.name}の帽子を被りました", "§cYou wore a ${hat.name} hat")
                later { WearHatMenu(game, player) }
            }
        }
        if (!helmet.isEmpty) {
            button(size - 1, ItemStack(Material.CHEST).named(player.tr("§c帽子を仕舞う", "§cTake off the hat"))) {
                player.inventory.setHelmet(null)
                player.play(Sound.ENTITY_CHICKEN_EGG, 1.5f, 1f)
                player.actionBar("§c帽子を仕舞いました", "§cTook off your hat")
                later { WearHatMenu(game, player) }
            }
        }
        fill()
    }
}
