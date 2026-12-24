package net.azisaba.jg.plugin.arcade.games

import net.azisaba.jg.plugin.arcade.Dye
import net.azisaba.jg.plugin.arcade.Gamer
import net.azisaba.jg.plugin.arcade.Match
import net.azisaba.jg.plugin.arcade.MatchContext
import net.azisaba.jg.plugin.arcade.Side
import net.azisaba.jg.plugin.arcade.item
import net.azisaba.jg.plugin.arcade.leather
import net.azisaba.jg.plugin.arcade.mm
import net.azisaba.jg.ui.InventoryUI
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Bed
import org.bukkit.enchantments.Enchantment
import org.bukkit.entity.Entity
import org.bukkit.entity.Fireball
import org.bukkit.entity.Player
import org.bukkit.entity.TNTPrimed
import org.bukkit.entity.Villager
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Vector

/** ベッドウォーズ: respawn as long as the bed stands, buy from the villager, break the other beds. */
class BedWars(c: MatchContext) : Match(c) {
    private class Base(val side: Side, val spawn: Location, val generator: Location, val bed: List<Block>) {
        var hasBed = true
        var sharpness = 0
        var protection = 0
        var forge = 0
    }

    private val bases = ArrayList<Base>()
    private val placed = HashSet<Block>()
    private val armor = HashMap<Gamer, Int>()
    private val diamonds = ArrayList<Location>()
    private val emeralds = ArrayList<Location>()

    init {
        mode = GameMode.SURVIVAL
        sides = listOf(Side(Dye.RED), Side(Dye.BLUE), Side(Dye.LIME), Side(Dye.YELLOW))
        pvp = true
        fallDamage = true
        dropItems = true
        pickUp = true
        useBlocks = true
        moveItems = true
        freeze = 5
        respawns = true
        voidY = 35.0
    }

    override fun build() {
        val far = 38
        val faces = listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)
        sides.forEachIndexed { i, side ->
            val f = faces[i]
            val cx = f.modX * far
            val cz = f.modZ * far
            build.island(cx, 64, cz, 8)
            // towards the middle: f points outwards
            fun rel(out: Int, across: Int, y: Int = 65) = Triple(cx + f.modX * out - f.modZ * across, y, cz + f.modZ * out + f.modX * across)
            val (gx, _, gz) = rel(6, 0)
            build.fill(gx - 1, 64, gz - 1, gx + 1, 64, gz + 1, side.dye.block("TERRACOTTA"))
            val (hx, _, hz) = rel(-5, 0)
            val (fx, _, fz) = rel(-4, 0)
            val head = side.dye.block("BED").createBlockData() as Bed
            head.facing = f.oppositeFace
            head.part = Bed.Part.HEAD
            val foot = head.clone() as Bed
            foot.part = Bed.Part.FOOT
            build.set(hx, 65, hz, head)
            build.set(fx, 65, fz, foot)
            for (a in listOf(-7, 7)) rel(0, a).let { (x, y, z) -> build.fill(x, y, z, x, y + 3, z, side.dye.wool) }
            val (vx, vy, vz) = rel(4, 4)
            world.spawn(at(vx + 0.5, vy.toDouble(), vz + 0.5), Villager::class.java) { v ->
                v.setAI(false)
                v.isInvulnerable = true
                v.isSilent = true
                v.customName(mm("<yellow><bold>ショップ <gray>(右クリック)"))
                v.isCustomNameVisible = true
            }
            val (sx, sy, sz) = rel(2, 0)
            val spawn = at(sx + 0.5, sy.toDouble(), sz + 0.5).apply { direction = Vector(-f.modX, 0, -f.modZ) }
            bases += Base(side, spawn, at(gx + 0.5, 65.2, gz + 0.5), listOf(world.getBlockAt(hx, 65, hz), world.getBlockAt(fx, 65, fz)))
        }
        build.island(0, 65, 0, 10, Material.END_STONE, Material.END_STONE)
        for ((x, z) in listOf(6 to 0, -6 to 0)) {
            build.set(x, 65, z, Material.EMERALD_BLOCK)
            emeralds += at(x + 0.5, 66.2, z + 0.5)
        }
        for ((x, z) in listOf(24 to 24, -24 to 24, 24 to -24, -24 to -24)) {
            build.island(x, 64, z, 4, Material.STONE)
            build.set(x, 64, z, Material.DIAMOND_BLOCK)
            diamonds += at(x + 0.5, 65.2, z + 0.5)
        }
    }

    private fun base(g: Gamer) = bases.first { it.side === g.team }

    override fun spawn(g: Gamer, index: Int, total: Int) = base(g).spawn.clone()

    override fun onStart() {
        // empty teams are out from the beginning
        for (b in bases) if (gamers.values.none { it.team === b.side }) {
            b.hasBed = false
            b.bed.forEach { it.setType(Material.AIR, false) }
        }
    }

    override fun kit(p: Player, g: Gamer) {
        val b = base(g)
        val color = g.team!!.dye.color
        p.inventory.setHelmet(leather(Material.LEATHER_HELMET, color))
        p.inventory.setChestplate(leather(Material.LEATHER_CHESTPLATE, color))
        val tier = listOf("LEATHER", "CHAINMAIL", "IRON", "DIAMOND")[armor[g] ?: 0]
        fun piece(kind: String) = Material.valueOf("${tier}_$kind").let { if (tier == "LEATHER") leather(it, color) else item(it) }
        p.inventory.setLeggings(piece("LEGGINGS"))
        p.inventory.setBoots(piece("BOOTS"))
        p.inventory.addItem(item(Material.WOODEN_SWORD), item(Material.WOODEN_PICKAXE), item(Material.SHEARS))
        p.getAttribute(org.bukkit.attribute.Attribute.ATTACK_SPEED)?.baseValue = 24.0
        upgrade(g, b)
    }

    private fun upgrade(g: Gamer, b: Base) {
        for (s in g.player.inventory.contents.filterNotNull()) if (b.sharpness > 0 && s.type.name.endsWith("_SWORD")) s.addUnsafeEnchantment(Enchantment.SHARPNESS, b.sharpness)
        for (s in g.player.inventory.armorContents.filterNotNull()) if (b.protection > 0) s.addUnsafeEnchantment(Enchantment.PROTECTION, b.protection)
    }

    // ---------------------------------------------------------------- generators

    override fun onSecond() {
        val passed = spec.seconds - left
        for (b in bases) if (alive.any { it.team === b.side }) {
            drop(b.generator, Material.IRON_INGOT, 1 + b.forge, 48)
            if (passed % maxOf(3, 8 - b.forge * 2) == 0) drop(b.generator, Material.GOLD_INGOT, 1, 12)
        }
        if (passed % 25 == 0) diamonds.forEach { drop(it, Material.DIAMOND, 1, 4) }
        if (passed % 45 == 0) emeralds.forEach { drop(it, Material.EMERALD, 1, 2) }
        if (left == spec.seconds / 4) {
            tell("<red><bold>すべてのベッドが消滅しました!")
            bases.forEach { b -> if (b.hasBed) lose(b) }
        }
    }

    private fun drop(l: Location, m: Material, n: Int, limit: Int) {
        val there = l.getNearbyEntitiesByType(org.bukkit.entity.Item::class.java, 2.0).filter { it.itemStack.type == m }.sumOf { it.itemStack.amount }
        if (there < limit) world.dropItem(l, ItemStack(m, n)).velocity = Vector()
    }

    // ---------------------------------------------------------------- beds

    private fun lose(b: Base) {
        b.hasBed = false
        b.bed.forEach { it.setType(Material.AIR, false) }
    }

    override fun onBreak(g: Gamer, b: Block, e: BlockBreakEvent): Boolean {
        val base = bases.firstOrNull { b in it.bed }
        if (base != null) {
            if (base.side === g.team) {
                g.player.sendMessage(mm("<red>自分のベッドは壊せません"))
                return false
            }
            lose(base)
            g.point(3, "ベッド破壊!")
            tell("${base.side.label} <white>のベッドが <yellow>${g.name}</yellow> に壊されました!")
            gamers.values.filter { it.team === base.side }.forEach { it.player.showTitle(titleOf("<red><bold>ベッド破壊!", "<white>もう復活できません", 0, 50)) }
            sound(Sound.ENTITY_ENDER_DRAGON_GROWL, 1f, 0.7f)
            return false
        }
        return placed.remove(b)
    }

    override fun onPlace(g: Gamer, b: Block, e: BlockPlaceEvent): Boolean {
        if (b.type == Material.TNT) {
            later(1) {
                b.setType(Material.AIR, false)
                world.spawn(b.location.add(0.5, 0.0, 0.5), TNTPrimed::class.java) {
                    it.fuseTicks = 50
                    it.source = g.player
                }
            }
            return true
        }
        if (b.y > 100 || bases.any { it.generator.distanceSquared(b.location) < 6 }) return false
        placed += b
        return true
    }

    /** Only blocks placed by players, and no end stone. */
    override fun onExplode(e: EntityExplodeEvent) {
        e.blockList().removeIf { it !in placed || it.type == Material.END_STONE }
        placed -= e.blockList().toSet()
        e.yield = 0f
    }

    override fun onDeath(g: Gamer, killer: Gamer?) {
        // the killer gets the money
        val money = g.player.inventory.contents.filterNotNull().filter { it.type in CURRENCIES }
        killer?.let { k ->
            k.point(1, "キル")
            if (!k.respawning) money.forEach { k.player.inventory.addItem(it) }
        }
        val b = base(g)
        if (!b.hasBed) return eliminate(g)
        respawn(g, 5) { b.spawn.clone() }
    }

    override fun onTimeUp() {
        val counts = sides.associateWith { s -> alive.count { it.team === s } }
        val best = counts.values.max()
        counts.filterValues { it == best }.keys.singleOrNull()?.let { finish(it) } ?: finish(emptyList(), "引き分け!")
    }

    override fun sidebar(g: Gamer) = bases.map { b ->
        val n = alive.count { it.team === b.side }
        "${b.side.label} " + if (b.hasBed) "<green>✔" else if (n > 0) "<yellow>$n" else "<red>✘"
    } + listOf("<gray>キル <white>${g.kills}")

    // ---------------------------------------------------------------- shop

    override fun onUseEntity(g: Gamer, target: Entity, e: PlayerInteractEntityEvent) {
        if (target is Villager) Shop(g)
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        if (item?.type != Material.FIRE_CHARGE || g.player.hasCooldown(Material.FIRE_CHARGE)) return
        e.isCancelled = true
        g.player.setCooldown(Material.FIRE_CHARGE, 20)
        item.amount--
        g.player.launchProjectile(Fireball::class.java, g.player.location.direction.multiply(1.2)).apply {
            yield = 2.5f
            setIsIncendiary(false)
        }
    }

    override fun onEntityDamage(target: Entity, attacker: Gamer?, e: EntityDamageEvent) {
        if (target is Villager) e.isCancelled = true
    }

    private class Offer(val icon: ItemStack, val currency: Material, val price: Int, val buy: (Gamer) -> Boolean)

    private fun goods(g: Gamer): List<Offer> {
        val b = base(g)
        val dye = g.team!!.dye
        fun sell(currency: Material, price: Int, stack: ItemStack) = Offer(stack, currency, price) {
            it.player.inventory.addItem(stack.clone())
            upgrade(it, b)
            true
        }
        fun armor(tier: Int, icon: Material, currency: Material, price: Int) = Offer(item(icon, "<white>防具 レベル$tier <gray>(ずっと有効)"), currency, price) {
            if ((armor[it] ?: 0) >= tier) return@Offer false
            armor[it] = tier
            val name = listOf("LEATHER", "CHAINMAIL", "IRON", "DIAMOND")[tier]
            it.player.inventory.setLeggings(item(Material.valueOf("${name}_LEGGINGS")))
            it.player.inventory.setBoots(item(Material.valueOf("${name}_BOOTS")))
            upgrade(it, b)
            true
        }
        fun team(icon: Material, name: String, level: Int, max: Int, base: Int, raise: () -> Unit) =
            Offer(item(icon, "<aqua>$name <gray>(チーム強化 $level/$max)"), Material.DIAMOND, base * (level + 1)) {
                if (level >= max) return@Offer false
                raise()
                gamers.values.filter { m -> m.team === b.side && m.alive && !m.respawning }.forEach { m -> upgrade(m, b) }
                gamers.values.filter { m -> m.team === b.side }.forEach { m -> m.player.sendMessage(mm("<aqua>${it.name} が「$name」を購入しました")) }
                true
            }
        val iron = Material.IRON_INGOT
        val gold = Material.GOLD_INGOT
        return listOf(
            sell(iron, 4, item(dye.wool, null, 16)), sell(iron, 12, item(dye.block("TERRACOTTA"), null, 16)), sell(gold, 4, item(Material.OAK_PLANKS, null, 16)),
            sell(iron, 24, item(Material.END_STONE, null, 12)), sell(Material.EMERALD, 4, item(Material.OBSIDIAN, null, 4)), sell(iron, 4, item(Material.LADDER, null, 16)),
            sell(iron, 16, item(Material.COBWEB, null, 2)),
            sell(iron, 10, item(Material.STONE_SWORD)), sell(gold, 7, item(Material.IRON_SWORD)), sell(Material.EMERALD, 4, item(Material.DIAMOND_SWORD)),
            sell(gold, 5, item(Material.STICK, null, 1, Enchantment.KNOCKBACK to 1)), sell(gold, 12, item(Material.BOW)), sell(gold, 2, item(Material.ARROW, null, 8)),
            sell(iron, 20, item(Material.IRON_PICKAXE, null, 1, Enchantment.EFFICIENCY to 2)),
            armor(1, Material.CHAINMAIL_BOOTS, iron, 40), armor(2, Material.IRON_BOOTS, gold, 12), armor(3, Material.DIAMOND_BOOTS, Material.EMERALD, 6),
            sell(gold, 3, item(Material.GOLDEN_APPLE)), sell(iron, 40, item(Material.FIRE_CHARGE, "<red>火の玉 <gray>(右クリック)")), sell(gold, 4, item(Material.TNT)), sell(Material.EMERALD, 4, item(Material.ENDER_PEARL)),
            team(Material.IRON_SWORD, "切れ味", b.sharpness, 2, 4) { b.sharpness++ },
            team(Material.IRON_CHESTPLATE, "防護", b.protection, 3, 2) { b.protection++ },
            team(Material.FURNACE, "溶鉱炉", b.forge, 2, 2) { b.forge++ },
        )
    }

    private inner class Shop(private val g: Gamer) : InventoryUI(g.player, Bukkit.createInventory(null, 45, mm("<dark_gray>ショップ"))) {
        init {
            show()
        }

        private fun show() {
            inventory.clear()
            listeners.clear()
            goods(g).forEachIndexed { i, offer ->
                val icon = offer.icon.clone().apply { editMeta { it.lore(listOf(mm("<gray>価格: <white>${offer.price} ${NAMES[offer.currency]}"))) } }
                addListener(i / 7 * 9 + i % 7 + 1, icon) { p ->
                    if (!g.alive || g.respawning) return@addListener p.closeInventory()
                    if (!p.inventory.contains(offer.currency, offer.price)) {
                        p.playSound(p.location, Sound.ENTITY_VILLAGER_NO, 1f, 1f)
                        return@addListener p.sendMessage(mm("<red>${NAMES[offer.currency]}が足りません"))
                    }
                    if (offer.buy(g)) {
                        p.inventory.removeItem(ItemStack(offer.currency, offer.price))
                        p.playSound(p.location, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.4f)
                        show()
                    } else p.sendMessage(mm("<red>これ以上は買えません"))
                }
            }
        }
    }

    private companion object {
        val NAMES = mapOf(Material.IRON_INGOT to "鉄", Material.GOLD_INGOT to "金", Material.DIAMOND to "ダイヤ", Material.EMERALD to "エメラルド")
        val CURRENCIES = NAMES.keys
    }
}
