package net.azisaba.jg.plugin.arcade

import io.papermc.paper.connection.PlayerGameConnection
import io.papermc.paper.event.player.PlayerCustomClickEvent
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.entity.TNTPrimed
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.CreatureSpawnEvent
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.entity.EntityRegainHealthEvent
import org.bukkit.event.entity.FoodLevelChangeEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.entity.ProjectileHitEvent
import org.bukkit.event.hanging.HangingBreakEvent
import org.bukkit.event.inventory.CraftItemEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerFishEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.event.player.PlayerPortalEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.event.player.PlayerToggleSneakEvent
import org.bukkit.inventory.EquipmentSlot

/** Bukkit events → hooks of the match owning the world. Nothing here acts outside match worlds. */
class ArcadeListener(private val plugin: Arcade) : Listener {
    /** The match and participant, while that participant is really playing. */
    private inline fun playing(entity: Entity, run: (Match, Gamer) -> Unit) {
        val p = entity as? Player ?: return
        val m = plugin.matchOf(p.world) ?: return
        val g = m.gamer(p) ?: return
        if (m.state == MatchState.PLAYING && g.alive && !g.respawning) run(m, g)
    }

    private fun attacker(damager: Entity): Player? = when (damager) {
        is Player -> damager
        is Projectile -> damager.shooter as? Player
        is TNTPrimed -> damager.source as? Player
        else -> null
    }

    @EventHandler
    fun onAnswer(e: PlayerCustomClickEvent) {
        if (e.identifier != AnswerDialog.KEY) return
        val p = (e.commonConnection as? PlayerGameConnection)?.player ?: return
        val view = e.dialogResponseView ?: return
        val question = view.getText("v")?.toIntOrNull() ?: return
        plugin.matchOf(p)?.answer(p, question, if (view.getText("a") == "answer") view.getText("q").orEmpty().take(200) else null)
    }

    // ---------------------------------------------------------------- coming and going

    /** Items left behind by a crash. */
    @EventHandler(priority = EventPriority.LOWEST)
    fun onJoin(e: PlayerJoinEvent) {
        if (plugin.snapshots.restore(e.player)) e.player.sendRichMessage("<gray>前回の試合から持ち物を復元しました")
    }

    /** Before the server saves the player. */
    @EventHandler(priority = EventPriority.HIGH)
    fun onQuit(e: PlayerQuitEvent) {
        plugin.matchOf(e.player)?.leave(e.player, toLobby = false)
    }

    /** Taken out of the match world by something else. */
    @EventHandler
    fun onChangedWorld(e: PlayerChangedWorldEvent) {
        val m = plugin.matchOf(e.from) ?: return
        if (e.player.world != m.world) m.leave(e.player, toLobby = false)
    }

    @EventHandler
    fun onPortal(e: PlayerPortalEvent) {
        if (plugin.matchOf(e.from.world) != null) e.isCancelled = true
    }

    // ---------------------------------------------------------------- players

    @EventHandler(ignoreCancelled = true)
    fun onMove(e: PlayerMoveEvent) = playing(e.player) { m, g ->
        if (m.frozen) {
            if (e.from.x != e.to.x || e.from.z != e.to.z) e.to = e.from.clone().apply { yaw = e.to.yaw; pitch = e.to.pitch }
        } else if (e.hasChangedBlock()) m.guard { m.onMove(g, e.from, e.to) }
    }

    @EventHandler
    fun onInteract(e: PlayerInteractEvent) {
        val m = plugin.matchOf(e.player.world) ?: return
        val g = m.gamer(e.player)
        val right = e.action == Action.RIGHT_CLICK_AIR || e.action == Action.RIGHT_CLICK_BLOCK
        if (m.state != MatchState.PLAYING || g == null || !g.alive || g.respawning) {
            e.isCancelled = true
            if (right && g != null && m.state == MatchState.WAITING) when (e.item?.type) {
                Material.RED_BED -> m.leave(e.player)
                Material.KNOWLEDGE_BOOK -> m.openGuide(e.player)
                else -> {}
            }
            return
        }
        if (!m.useBlocks && (e.action == Action.RIGHT_CLICK_BLOCK || e.action == Action.PHYSICAL)) e.setUseInteractedBlock(Event.Result.DENY)
        if (e.hand != EquipmentSlot.HAND || m.frozen) return
        m.guard {
            if (right) m.onUse(g, e.item, e)
            else if (e.action == Action.LEFT_CLICK_AIR || e.action == Action.LEFT_CLICK_BLOCK) m.onSwing(g, e.item, e)
        }
    }

    @EventHandler
    fun onInteractEntity(e: PlayerInteractEntityEvent) {
        if (plugin.matchOf(e.player.world) == null) return
        e.isCancelled = true
        if (e.hand == EquipmentSlot.HAND) playing(e.player) { m, g -> m.guard { m.onUseEntity(g, e.rightClicked, e) } }
    }

    @EventHandler
    fun onSneak(e: PlayerToggleSneakEvent) {
        if (e.isSneaking) playing(e.player) { m, g -> m.guard { m.onSneak(g) } }
    }

    @EventHandler
    fun onFish(e: PlayerFishEvent) = playing(e.player) { m, g -> m.guard { m.onFish(g, e) } }

    @EventHandler(ignoreCancelled = true)
    fun onFood(e: FoodLevelChangeEvent) {
        val m = plugin.matchOf(e.entity.world) ?: return
        if (!m.hunger || m.state != MatchState.PLAYING) e.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onRegen(e: EntityRegainHealthEvent) {
        val m = plugin.matchOf(e.entity.world) ?: return
        if (!m.naturalRegen && e.entity is Player && e.regainReason == EntityRegainHealthEvent.RegainReason.SATIATED) e.isCancelled = true
    }

    // ---------------------------------------------------------------- items

    @EventHandler(ignoreCancelled = true)
    fun onDrop(e: PlayerDropItemEvent) {
        val m = plugin.matchOf(e.player.world) ?: return
        if (!m.dropItems || m.state != MatchState.PLAYING) e.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onPickup(e: EntityPickupItemEvent) {
        val m = plugin.matchOf(e.entity.world) ?: return
        val g = (e.entity as? Player)?.let { m.gamer(it) }
        var allowed = false
        if (g != null && g.alive && m.state == MatchState.PLAYING) m.guard { allowed = m.onPickup(g, e.item) }
        if (!allowed) e.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onSwap(e: PlayerSwapHandItemsEvent) {
        if (plugin.matchOf(e.player.world)?.moveItems == false) e.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onClick(e: InventoryClickEvent) {
        val m = plugin.matchOf(e.whoClicked.world) ?: return
        if (!m.moveItems || m.state != MatchState.PLAYING) e.isCancelled = true
        playing(e.whoClicked) { match, g -> match.guard { match.onClick(g, e) } }
    }

    @EventHandler(ignoreCancelled = true)
    fun onDrag(e: InventoryDragEvent) {
        if (plugin.matchOf(e.whoClicked.world)?.moveItems == false) e.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onCraft(e: CraftItemEvent) {
        if (plugin.matchOf(e.whoClicked.world)?.moveItems == false) e.isCancelled = true
    }

    // ---------------------------------------------------------------- blocks

    @EventHandler(ignoreCancelled = true)
    fun onBreak(e: BlockBreakEvent) {
        val m = plugin.matchOf(e.player.world) ?: return
        var allowed = false
        playing(e.player) { match, g -> if (!match.frozen) match.guard { allowed = match.onBreak(g, e.block, e) } }
        if (!allowed || m.state != MatchState.PLAYING) e.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onPlace(e: BlockPlaceEvent) {
        if (plugin.matchOf(e.player.world) == null) return
        var allowed = false
        playing(e.player) { m, g -> if (!m.frozen) m.guard { allowed = m.onPlace(g, e.block, e) } }
        if (!allowed) e.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onExplode(e: EntityExplodeEvent) {
        val m = plugin.matchOf(e.entity.world) ?: return
        m.guard { m.onExplode(e) }
    }

    @EventHandler(ignoreCancelled = true)
    fun onBlockExplode(e: BlockExplodeEvent) {
        if (plugin.matchOf(e.block.world) != null) e.blockList().clear()
    }

    @EventHandler(ignoreCancelled = true)
    fun onBlockChange(e: EntityChangeBlockEvent) {
        val m = plugin.matchOf(e.block.world) ?: return
        m.guard { m.onBlockChange(e) }
    }

    @EventHandler(ignoreCancelled = true)
    fun onHanging(e: HangingBreakEvent) {
        if (plugin.matchOf(e.entity.world) != null) e.isCancelled = true
    }

    // ---------------------------------------------------------------- damage

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onDamage(e: EntityDamageEvent) {
        val m = plugin.matchOf(e.entity.world) ?: return
        val source = (e as? EntityDamageByEntityEvent)?.let { attacker(it.damager) }
        val by = source?.let { m.gamer(it) }
        val victim = (e.entity as? Player)?.let { m.gamer(it) }
        if (m.state != MatchState.PLAYING || m.frozen) {
            e.isCancelled = true
            return
        }
        // spectators and respawning players cannot do anything
        if (source != null && (by == null || !by.alive || by.respawning)) {
            e.isCancelled = true
            return
        }
        if (victim == null) return m.guard { m.onEntityDamage(e.entity, by, e) }
        if (!victim.alive || victim.respawning) {
            e.isCancelled = true
            return
        }
        if (e.cause == EntityDamageEvent.DamageCause.FALL && !m.fallDamage) {
            e.isCancelled = true
            return
        }
        if (by != null && by !== victim) {
            if (!m.pvp || (!m.friendlyFire && by.team != null && by.team === victim.team)) {
                e.isCancelled = true
                return
            }
            m.guard { m.onHit(by, victim, e) }
            if (e.isCancelled) return
            victim.lastHitBy = by.id
            victim.lastHitTick = m.ticks
        }
        m.guard { m.onDamage(victim, e) }
        if (e.isCancelled) return
        val p = e.entity as Player
        if (p.health - e.finalDamage <= 0) {
            // a totem in the hand works as usual
            if (listOf(p.inventory.itemInMainHand, p.inventory.itemInOffHand).any { it.type == Material.TOTEM_OF_UNDYING }) return
            // hooks may have ended the match or removed the player already; kill() checks that
            e.isCancelled = true
            m.kill(victim, by)
        }
    }

    /** Whatever still manages to kill a player (plugins setting health …) ends up here. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onDeath(e: PlayerDeathEvent) {
        val m = plugin.matchOf(e.player.world) ?: return
        e.isCancelled = true
        m.gamer(e.player)?.let { m.kill(it) }
    }

    @EventHandler(ignoreCancelled = true)
    fun onEntityDeath(e: EntityDeathEvent) {
        if (e is PlayerDeathEvent) return
        val m = plugin.matchOf(e.entity.world) ?: return
        e.drops.clear()
        e.droppedExp = 0
        if (m.state == MatchState.PLAYING) m.guard { m.onEntityDeath(e.entity, e.entity.killer?.let { m.gamer(it) }, e) }
    }

    @EventHandler(ignoreCancelled = true)
    fun onProjectile(e: ProjectileHitEvent) {
        playing(e.entity.shooter as? Player ?: return) { m, g -> m.guard { m.onProjectile(g, e.entity, e) } }
    }

    /** Only what games spawn themselves (chicken eggs, slime splitting … are not). */
    @EventHandler(ignoreCancelled = true)
    fun onSpawn(e: CreatureSpawnEvent) {
        if (plugin.matchOf(e.location.world) == null) return
        if (e.spawnReason != CreatureSpawnEvent.SpawnReason.CUSTOM && e.spawnReason != CreatureSpawnEvent.SpawnReason.DEFAULT) e.isCancelled = true
    }
}
