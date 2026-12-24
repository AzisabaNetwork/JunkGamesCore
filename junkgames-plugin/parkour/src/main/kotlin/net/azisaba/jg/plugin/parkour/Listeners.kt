package net.azisaba.jg.plugin.parkour

import com.destroystokyo.paper.event.player.PlayerJumpEvent
import net.azisaba.jg.sdk.event.JunkGameHandler
import net.azisaba.jg.sdk.event.JunkGameListener
import net.azisaba.jg.sdk.event.PlayerJoinEvent
import net.azisaba.jg.sdk.event.PlayerQuitEvent
import net.azisaba.jg.ui.InventoryUI
import org.bukkit.GameMode
import org.bukkit.Sound
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDamageEvent.DamageCause
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.entity.FoodLevelChangeEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerLocaleChangeEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.PlayerInventory

/**
 * Entering and leaving the parkour worlds (SDK events): the player's own inventory is put aside and
 * replaced by the hotbar items, the status board and the rank in the name are set, hidden players are
 * applied, and a course left at logout is resumed.
 */
class SessionListener(private val game: ParkourGame) : JunkGameListener {
    @JunkGameHandler
    fun onJoin(e: PlayerJoinEvent) = enter(e.player)

    @JunkGameHandler
    fun onQuit(e: PlayerQuitEvent) = leave(e.player)

    fun enter(p: Player) {
        game.generated.prepare(p.location)
        val user = game.users[p]
        if (user.savedInventory == null) user.savedInventory = p.inventory.contents.toList()
        p.inventory.clear()
        game.users.save(user) // keep the put-aside inventory safe even if the server stops
        game.hotbar.giveAll(p)
        p.foodLevel = 20
        p.saturation = 20f

        game.boards.remove(p.uniqueId)?.remove()
        game.hideClock(p)
        val board = StatusBoard(game, p, user)
        game.boards[p.uniqueId] = board
        user.onCoinsChanged = { board.update(BoardLine.COINS) }
        imprintRank(p, user)
        game.hideMode.onEnter(p)

        val course = user.currentCourse ?: return
        user.currentCheckArea = game.courses.regionAt(p.location, CourseRegion.Kind.CHECK)?.takeIf { it.course === course }
        game.hotbar.update(p, HotbarItem.CHECKPOINT_TELEPORTER)
        p.actionBar("${course.prefixColor}${course.plainName}への挑戦を再開しました！", "${course.prefixColor}${course.plainName} challenge restarted!")
        // resume a time attack from the time elapsed before leaving
        if (user.playingCourse != null && user.timeElapsed > 0) {
            user.startTime = System.currentTimeMillis() - user.timeElapsed
            user.timeElapsed = 0
        }
    }

    fun leave(p: Player) {
        val user = game.users[p]
        if (user.startTime > 0 && user.playingCourse?.timeAttack == true) user.timeElapsed = System.currentTimeMillis() - user.startTime
        user.startTime = 0
        user.currentCheckArea = null
        user.onCoinsChanged = null
        game.boards.remove(p.uniqueId)?.remove()
        game.hideClock(p)
        p.displayName(null)
        p.playerListName(null)
        game.hideMode.onLeave(p)
        if (InventoryUI.getInstance(p) is ParkourMenu) p.closeInventory()
        p.inventory.clear()
        user.savedInventory?.let { p.inventory.contents = it.toTypedArray() }
        user.savedInventory = null
        game.users.save(user)
    }

    companion object {
        /** `amata1219 @ 5` in the rank's color. */
        fun imprintRank(p: Player, user: User) {
            val color = rankColor(user.updateRank)
            val name = legacy("$color${p.name} §7@ $color${user.updateRank}§r")
            p.displayName(name)
            p.playerListName(name)
        }
    }
}

/** Start lines, finish lines, check areas and checkpoints. */
class CourseListener(private val game: ParkourGame) : Listener {
    @EventHandler(ignoreCancelled = true)
    fun onMove(e: PlayerMoveEvent) {
        val from = e.from
        val to = e.to
        if (from.blockX == to.blockX && from.blockY == to.blockY && from.blockZ == to.blockZ && from.world == to.world) return
        val p = e.player
        if (!game.inParkourWorld(to.world)) return
        val user = game.users[p]
        if (game.generated.fallen(to)) return onFall(p, user)
        val courses = game.courses

        val start = courses.regionAt(to, CourseRegion.Kind.START)
        if (start != null && courses.regionAt(from, CourseRegion.Kind.START) == null) onStart(p, user, start.course)

        val finish = courses.regionAt(to, CourseRegion.Kind.FINISH)
        if (finish != null && courses.regionAt(from, CourseRegion.Kind.FINISH) == null) onFinish(p, user, finish.course)

        val check = courses.regionAt(to, CourseRegion.Kind.CHECK)
        if (check !== user.currentCheckArea) {
            val entered = check != null && user.currentCheckArea == null
            user.currentCheckArea = check
            if (check != null && entered) {
                p.play(Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 2f, 2f)
                if (check.course.generated && user.playingCourse === check.course) reach(p, user, check)
            }
            if (check == null) p.play(Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 2f, 0.5f)
            game.hotbar.update(p, HotbarItem.CHECKPOINT_TELEPORTER) // glows inside a check area
        }
    }

    /** Check areas of generated courses are set by touching them, in the middle and never backwards. */
    private fun reach(p: Player, user: User, area: CourseRegion) {
        val course = area.course
        val major = course.majorOf(area)
        if (major < 0 || major <= (user.latestCheckpoint(course)?.first ?: -1)) return
        val r = area.region
        user.setCheckpoint(course, major, Pos(r.world, (r.minX + r.maxX + 1) / 2.0, r.minY.toDouble(), (r.minZ + r.maxZ + 1) / 2.0, course.spawn.yaw))
        p.actionBar("§a中間地点${major + 1}を通過！ §f落ちてもここから再開できます", "§aCheckpoint ${major + 1}! §fYou restart here when you fall")
    }

    /** Off a generated course: back to the latest checkpoint, or to the start. */
    private fun onFall(p: Player, user: User) {
        val course = user.currentCourse?.takeIf { it.generated }
        val checkpoint = course?.let { user.latestCheckpoint(it) }?.second?.toLocation()?.takeIf { user.playingCourse === course }
        if (checkpoint == null) {
            // from the beginning, with the clock at zero
            user.playingCourse = null
            user.startTime = 0
        }
        p.velocity = org.bukkit.util.Vector()
        p.fallDistance = 0f
        p.teleport(checkpoint ?: course?.spawn?.toLocation() ?: game.generated.lobby)
    }

    private fun onStart(p: Player, user: User, course: Course) {
        if (user.playingCourse === course) {
            // came back to the start line: stop the challenge (and its timer)
            user.playingCourse = null
            if (course.timeAttack) {
                user.startTime = 0
                p.chat("§cタイマーをリセットしました", "§cReset your timer")
            }
            return
        }
        game.enter(user, course)
        user.playingCourse = course
        user.timeElapsed = 0
        if (course.generated) user.clearCheckpoints(course) // those of the last run are no shortcut
        if (course.timeAttack) user.startTime = System.currentTimeMillis()
        p.actionBar("${course.prefixColor}${course.plainName}への挑戦を始めました！", "${course.prefixColor}${course.plainName} challenge started!")
    }

    private fun onFinish(p: Player, user: User, course: Course) {
        if (user.playingCourse !== course) return
        val clearedBefore = course.name in user.cleared
        user.cleared += course.name
        val color = course.prefixColor
        val name = course.plainName

        if (course.timeAttack && user.startTime > 0) {
            val time = System.currentTimeMillis() - user.startTime
            user.startTime = 0
            val best = course.records[user.uuid]
            val improved = course.record(user.uuid, time)
            if (best != null && improved) {
                announce(
                    "$color§l${p.name}さんが${name}を${formatTime(time)}でクリアすると同時に自己最高記録の${formatTime(best)}を越えました！",
                    "$color§l${p.name} cleared $name in ${formatTime(time)} and beat ${p.name}'s personal best of ${formatTime(best)}!",
                )
            } else {
                announce("$color§l${p.name}さんが${name}を${formatTime(time)}でクリアしました！", "$color§l${p.name} cleared $name in ${formatTime(time)}!")
                if (best != null) p.chat("§7自己最高記録 §b${formatTime(best)} §7まであと §e${formatTime(time - best)}", "§e${formatTime(time - best)} §7behind your personal best of §b${formatTime(best)}")
            }
        } else {
            announce("$color§l${p.name}さんが${name}をクリアしました！", "$color§l${p.name} cleared $name!")
        }
        user.playingCourse = null

        val rank = course.rank
        if (rank != null && course.category.ranked && user.rank(course.category) < rank) {
            when (course.category) {
                CourseCategory.UPDATE -> {
                    user.updateRank = rank
                    SessionListener.imprintRank(p, user)
                    game.boards[p.uniqueId]?.update(BoardLine.UPDATE_RANK)
                }
                else -> {
                    user.extendRank = rank
                    game.boards[p.uniqueId]?.update(BoardLine.EXTEND_RANK)
                }
            }
            game.players.forEach { it.play(Sound.ENTITY_ENDER_DRAGON_DEATH, 0.5f, 1.2f) }
            val type = course.category.displayName
            announce("${rankColor(rank)}§l${p.name}さんの${type}ランクが${rank}に上がりました！", "${rankColor(rank)}§l${p.name}'s $type rank went up to $rank!")
        }

        val coins = course.reward(clearedBefore)
        user.deposit(coins)
        p.chat("${color}報酬として${coins}コインを与えました！", "${color}Gave you $coins coins as reward!")
        returnToLobby(p, user, course)
    }

    /** The goal is a tiny platform: off to the lobby after a moment, unless the player went on already. */
    private fun returnToLobby(p: Player, user: User, course: Course) {
        val seconds = game.config.getLong("return-to-lobby-seconds", 3)
        if (seconds < 0) return
        if (seconds > 0) p.actionBar("§b${seconds}秒後にロビーへ戻ります", "§bBack to the lobby in $seconds seconds")
        game.server.scheduler.runTaskLater(game, Runnable {
            if (!p.isOnline || !game.isPlayer(p) || user.playingCourse != null || user.currentCourse !== course) return@Runnable
            val lobby = game.lobby() ?: return@Runnable
            game.exitCourse(user)
            p.closeInventory()
            p.velocity = org.bukkit.util.Vector()
            p.fallDistance = 0f
            p.teleportAsync(lobby)
        }, maxOf(1, seconds * 20))
    }

    /** To everyone in the parkour worlds, each in their language. */
    private fun announce(ja: String, en: String) = game.players.forEach { it.chat(ja, en) }

    /** F key on the ground in a check area of the course being played: set a checkpoint. */
    @EventHandler
    fun onSwap(e: PlayerSwapHandItemsEvent) {
        val p = e.player
        if (!game.inParkourWorld(p.world)) return
        e.isCancelled = true
        val user = game.users[p]
        val area = user.currentCheckArea ?: return
        val course = area.course
        if (user.playingCourse !== course) return
        val major = course.majorOf(area)
        if (major < 0) return
        @Suppress("DEPRECATION")
        if (!p.isOnGround) return
        user.setCheckpoint(course, major, Pos.of(p.location))
        p.actionBar("${course.prefixColor}チェックポイント${major + 1}を設定しました", "${course.prefixColor}Set checkpoint${major + 1}")
    }

    /** After a teleport by a plugin the move event does not tell where the player is: look it up. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onTeleport(e: PlayerTeleportEvent) {
        val p = e.player
        if (!game.inParkourWorld(e.to.world)) return
        game.generated.prepare(e.to)
        game.server.scheduler.runTask(game, Runnable {
            if (!p.isOnline || !game.isPlayer(p)) return@Runnable
            val user = game.users[p]
            user.currentCheckArea = game.courses.regionAt(p.location, CourseRegion.Kind.CHECK)
            game.hotbar.update(p, HotbarItem.CHECKPOINT_TELEPORTER)
        })
    }
}

/**
 * The rules of the parkour worlds: no hunger, no
 * damage from falls/fire/attacks…, fixed inventory, and the hotbar items.
 */
class RuleListener(private val game: ParkourGame) : Listener {
    private fun Player.inParkour() = game.inParkourWorld(world)

    @EventHandler(ignoreCancelled = true)
    fun onFood(e: FoodLevelChangeEvent) {
        if ((e.entity as? Player)?.inParkour() == true) e.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onDamage(e: EntityDamageEvent) {
        val p = e.entity as? Player ?: return
        if (!p.inParkour()) return
        when (e.cause) {
            DamageCause.CONTACT, DamageCause.HOT_FLOOR -> e.damage = 0.0
            DamageCause.FIRE, DamageCause.FIRE_TICK, DamageCause.LAVA -> {
                p.fireTicks = 0
                e.isCancelled = true
            }
            DamageCause.DROWNING, DamageCause.ENTITY_ATTACK, DamageCause.FALL, DamageCause.STARVATION -> e.isCancelled = true
            else -> {}
        }
    }

    /** Falling into the void etc.: keep the hotbar items. */
    @EventHandler
    fun onDeath(e: PlayerDeathEvent) {
        if (!e.player.inParkour()) return
        e.keepInventory = true
        e.drops.clear()
    }

    @EventHandler(ignoreCancelled = true)
    fun onInventoryClick(e: InventoryClickEvent) {
        val p = e.whoClicked as? Player ?: return
        if (!p.inParkour() || p.gameMode == GameMode.CREATIVE) return
        if (e.clickedInventory is PlayerInventory || e.hotbarButton >= 0) e.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onDrop(e: PlayerDropItemEvent) {
        if (e.player.inParkour() && e.player.gameMode != GameMode.CREATIVE) e.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onPickup(e: EntityPickupItemEvent) {
        val p = e.entity as? Player ?: return
        if (p.inParkour() && p.gameMode != GameMode.CREATIVE) e.isCancelled = true
    }

    @EventHandler
    fun onJump(e: PlayerJumpEvent) {
        if (!e.player.inParkour()) return
        game.server.scheduler.runTask(game, Runnable { game.boards[e.player.uniqueId]?.update(BoardLine.JUMPS) })
    }

    @EventHandler
    fun onLocaleChange(e: PlayerLocaleChangeEvent) {
        val p = e.player
        game.server.scheduler.runTaskLater(game, Runnable {
            if (!p.isOnline || !p.inParkour()) return@Runnable
            game.hotbar.giveAll(p)
            game.boards[p.uniqueId]?.updateAll()
        }, 5)
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onInteract(e: PlayerInteractEvent) {
        if (e.action == Action.PHYSICAL || e.hand != EquipmentSlot.HAND || !e.hasItem()) return
        val p = e.player
        if (!p.inParkour()) return
        val item = game.hotbar.typeOf(e.item) ?: return
        // doors, buttons, levers… still work unless sneaking
        val block = e.clickedBlock
        @Suppress("DEPRECATION")
        if (!p.isSneaking && block != null && e.action == Action.RIGHT_CLICK_BLOCK && block.type.isInteractable) return
        e.isCancelled = true
        val right = e.action == Action.RIGHT_CLICK_AIR || e.action == Action.RIGHT_CLICK_BLOCK
        use(p, item, right)
    }

    private fun use(p: Player, item: HotbarItem, right: Boolean) {
        val user = game.users[p]
        when (item) {
            HotbarItem.CHECKPOINT_TELEPORTER -> {
                val course = user.currentCourse
                    ?: return p.actionBar("§cアスレチックのプレイ中でないためテレポート出来ません", "§cYou can't teleport because you aren't playing parkour now")
                val (major, pos) = (if (right) user.lastCheckpoint(course) else user.latestCheckpoint(course))
                    ?: return p.actionBar("§cチェックポイントが設定されていないためテレポート出来ません", "§cYou can't teleport because you have not set any checkpoints")
                val location = pos.toLocation() ?: return
                p.teleportAsync(location).thenRun {
                    p.actionBar("${course.prefixColor}チェックポイント${major + 1}にテレポートしました", "${course.prefixColor}Teleported to checkpoint${major + 1}")
                }
            }
            HotbarItem.CHECKPOINT_LIST -> {
                if (user.currentCourse == null) {
                    p.actionBar("§cパルクール中でないためチェックポイントの選択画面を開けません", "§cYou can't open checkpoint selection UI because you aren't playing parkour now")
                    return
                }
                CheckpointListMenu(game, p, latest = !right)
            }
            HotbarItem.COURSE_LIST -> CourseListMenu(game, p, user.currentCourse?.category ?: CourseCategory.NORMAL)
            HotbarItem.HIDE_MODE -> {
                game.hideMode.toggle(p)
                game.hotbar.update(p, HotbarItem.HIDE_MODE)
            }
            HotbarItem.PROFILE -> ProfileMenu(game, p)
        }
    }
}

/** Hiding the other players, within the parkour worlds. */
class HideMode(private val game: ParkourGame) {
    private val cooldown = HashSet<java.util.UUID>()

    fun toggle(p: Player) {
        if (!cooldown.add(p.uniqueId)) {
            p.actionBar("§c入力が速すぎます", "§cInput too fast")
            return
        }
        game.server.scheduler.runTaskLater(game, Runnable { cooldown.remove(p.uniqueId) }, 10)
        val user = game.users[p]
        user.hideMode = !user.hideMode
        apply(p, user.hideMode)
    }

    private fun apply(p: Player, hide: Boolean) {
        for (other in game.players) {
            if (other == p) continue
            if (hide) p.hidePlayer(game, other) else p.showPlayer(game, other)
        }
    }

    fun onEnter(p: Player) {
        for (other in game.players) {
            if (other != p && game.users[other].hideMode) other.hidePlayer(game, p)
        }
        if (game.users[p].hideMode) apply(p, true)
    }

    fun onLeave(p: Player) {
        for (other in game.server.onlinePlayers) {
            if (other == p) continue
            other.showPlayer(game, p)
            p.showPlayer(game, other)
        }
    }
}
