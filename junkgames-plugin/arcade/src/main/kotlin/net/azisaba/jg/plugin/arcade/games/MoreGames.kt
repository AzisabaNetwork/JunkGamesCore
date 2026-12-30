package net.azisaba.jg.plugin.arcade.games

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import net.azisaba.jg.plugin.arcade.Dye
import net.azisaba.jg.plugin.arcade.Gamer
import net.azisaba.jg.plugin.arcade.Match
import net.azisaba.jg.plugin.arcade.MatchContext
import net.azisaba.jg.plugin.arcade.MatchState
import net.azisaba.jg.plugin.arcade.Prop
import net.azisaba.jg.plugin.arcade.Puppet
import net.azisaba.jg.plugin.arcade.Rig
import net.azisaba.jg.plugin.arcade.Side
import net.azisaba.jg.plugin.arcade.Stage
import net.azisaba.jg.plugin.arcade.circle
import net.azisaba.jg.plugin.arcade.item
import net.azisaba.jg.plugin.arcade.leather
import net.azisaba.jg.plugin.arcade.mm
import net.azisaba.jg.plugin.arcade.weighted
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.attribute.Attribute
import org.bukkit.block.Block
import org.bukkit.enchantments.Enchantment
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Display
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.entity.TNTPrimed
import org.bukkit.entity.Zombie
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.potion.PotionEffectType
import org.bukkit.util.Vector
import org.joml.Matrix4f
import org.joml.Vector3f

/** 隕石: warnings on the ground, then craters. */
class Meteors(c: MatchContext) : FloorGame(c, 9.0) {
    private class Rock(val x: Int, val z: Int, val size: Int, val lands: Int, val body: BlockDisplay, val stage: Stage)

    private val rocks = ArrayList<Rock>()

    init {
        voidY = 55.0
        naturalRegen = false
    }

    override fun build() {
        build.disc(0, FLOOR - 1, 0, 17, Material.BASALT)
        build.disc(0, FLOOR, 0, 17, Material.BLACKSTONE)
    }

    override fun onTick() {
        val seconds = ticks / 20
        if (ticks % maxOf(5, 24 - seconds / 6) == 0) launch(2 + minOf(2, seconds / 30))
        for (r in rocks) {
            val rest = r.lands - ticks
            r.body.teleport(at(r.x + 0.5, FLOOR + 1 + rest * 0.8, r.z + 0.5))
            if (rest % 4 == 0) for (i in 0 until 16) {
                val a = PI * 2 * i / 16
                world.spawnParticle(Particle.FLAME, r.x + 0.5 + cos(a) * (r.size + 0.5), FLOOR + 1.1, r.z + 0.5 + sin(a) * (r.size + 0.5), 1, 0.0, 0.0, 0.0, 0.0)
            }
        }
        val landed = rocks.filter { it.lands <= ticks }
        rocks.removeAll(landed.toSet())
        landed.forEach { land(it) }
    }

    private fun launch(size: Int) {
        val aim = active.randomOrNull()?.player?.location?.takeIf { Random.nextInt(3) == 0 }
        val x = aim?.blockX ?: Random.nextInt(-15, 16)
        val z = aim?.blockZ ?: Random.nextInt(-15, 16)
        val s = size * 1.4f
        val body = world.spawn(at(x + 0.5, FLOOR + 37.0, z + 0.5), BlockDisplay::class.java) {
            it.block = Material.MAGMA_BLOCK.createBlockData()
            it.transformation = it.transformation.apply { scale.set(Vector3f(s, s, s)); translation.set(-s / 2, 0f, -s / 2) }
            it.teleportDuration = 1
        }
        val stage = stage(at(x + 0.5, FLOOR + 1.0, z + 0.5))
        stage.instead(body)
        val p = stage.prop("meteor")
        val axis = Vector3f(Random.nextFloat() - 0.5f, Random.nextFloat() - 0.5f, Random.nextFloat() + 0.2f).normalize()
        fun fly(height: Float, turn: Float) = Matrix4f().translate(height * 0.35f, height, 0f).rotate(turn, axis).scale(s * 1.15f)
        p.pose(fly(36f, 0f))
        // half a turn at most at a time, or it would take the short way round
        later(1) { p.pose(fly(18f, 2.6f), 22) }
        later(23) { p.pose(fly(0.6f, 5.2f), 22) }
        rocks += Rock(x, z, size, ticks + 45, body, stage)
    }

    private fun land(r: Rock) {
        r.body.remove()
        r.stage.clear()
        for (y in FLOOR - 1..FLOOR) build.disc(r.x, y, r.z, if (y == FLOOR) r.size else r.size - 1, Material.AIR)
        val l = at(r.x + 0.5, FLOOR + 1.0, r.z + 0.5)
        world.spawnParticle(Particle.EXPLOSION, l, 4, 1.0, 0.3, 1.0)
        world.playSound(l, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 0.8f)
        for (g in active) {
            val d = hypot(g.player.x - l.x, g.player.z - l.z)
            if (d > r.size + 1.5) continue
            g.player.damage(if (d < r.size) 9.0 else 4.0)
            if (g.alive) g.player.velocity = g.player.location.toVector().subtract(l.toVector()).setY(0).let { if (it.lengthSquared() < 0.01) Vector(1, 0, 0) else it.normalize() }.multiply(0.7).setY(0.5)
        }
    }
}

/** 氷鬼: the caught are frozen until a friend touches them. */
class FreezeTag(c: MatchContext) : ArenaGameBase(c) {
    private val taggers = LinkedHashSet<Gamer>()
    private val iced = HashMap<Gamer, Location>()
    private val thawedAt = HashMap<Gamer, Int>()
    private val blocks = HashMap<Gamer, Prop>()
    private val stage by lazy { stage(at(0.5, 65.0, 0.5)) }
    private fun ice(size: Float, high: Float) = Matrix4f().translate(0f, 0.6f * high, 0f).scale(1.2f * size, 1.2f * high, 1.2f * size)

    init {
        pvp = true
        freeze = 3
    }

    override fun onStart() {
        taggers += active.shuffled().take(maxOf(1, active.size / 4))
        for (g in active) dress(g)
        tell("<red><bold>鬼: ${taggers.joinToString("、") { it.name }}")
    }

    private fun dress(g: Gamer) {
        val p = g.player
        p.inventory.clear()
        if (g in taggers) {
            p.inventory.setChestplate(leather(Material.LEATHER_CHESTPLATE, org.bukkit.Color.RED))
            p.inventory.setItem(0, item(Material.BLAZE_ROD, "<red>触って凍らせろ!"))
            p.effect(PotionEffectType.SPEED, -1, 2)
        } else {
            p.inventory.setChestplate(leather(Material.LEATHER_CHESTPLATE, org.bukkit.Color.AQUA))
            p.effect(PotionEffectType.SPEED, -1, 1)
        }
    }

    override fun onHit(attacker: Gamer, victim: Gamer, e: EntityDamageByEntityEvent) {
        e.isCancelled = true
        if (attacker in iced) return
        if (attacker in taggers && victim !in taggers && victim !in iced && ticks - (thawedAt[victim] ?: -99) > 50) {
            iced[victim] = victim.player.location
            victim.player.inventory.setHelmet(item(Material.ICE))
            victim.player.freezeTicks = 200
            blocks[victim] = stage.prop("ice", at = victim.player.location).also { p ->
                p.pose(ice(1.2f, 0.05f))
                later(1) { p.pose(ice(1f, 1f), 5) }
            }
            attacker.point(1, "凍らせた!")
            victim.player.showTitle(titleOf("<aqua><bold>カチーン", "<white>仲間に触ってもらおう", 0, 40))
            tell("<aqua>${victim.name} <gray>が凍った! 残り${free().size}人")
            world.playSound(victim.player.location, Sound.BLOCK_GLASS_PLACE, 1f, 0.6f)
            checkEnd()
        } else if (attacker !in taggers && victim in iced) {
            iced -= victim
            blocks.remove(victim)?.let { p ->
                p.pose(ice(1.5f, 0.02f), 4)
                later(5) { stage.drop(p) }
            }
            thawedAt[victim] = ticks
            victim.player.inventory.setHelmet(null)
            victim.player.freezeTicks = 0
            attacker.point(2, "助けた!")
            tell("<green>${attacker.name} <gray>が ${victim.name} を助けた!")
            world.playSound(victim.player.location, Sound.BLOCK_GLASS_BREAK, 1f, 1.2f)
        }
    }

    private fun free() = alive.filter { it !in taggers && it !in iced }

    override fun onTick() {
        for ((g, l) in iced) {
            val p = g.player
            if (p.location.distanceSquared(l) > 0.04) p.teleport(l.clone().apply { yaw = p.yaw; pitch = p.pitch })
            p.freezeTicks = 200
        }
    }

    override fun onDamage(g: Gamer, e: EntityDamageEvent) {
        if (e.cause == EntityDamageEvent.DamageCause.FREEZE) e.isCancelled = true
    }

    override fun onLeave(g: Gamer) {
        iced -= g
        blocks.remove(g)?.let { stage.drop(it) }
        taggers -= g
    }

    override fun checkEnd() {
        if (alive.isEmpty()) return finish(emptyList())
        if (started == 1 || taggers.isEmpty() && ticks == 0) return
        if (free().isEmpty()) finish(taggers, "鬼の勝利! 全員カチカチ")
        else if (taggers.isEmpty()) finish(alive, "鬼がいなくなった!")
    }

    override fun onTimeUp() = finish(alive.filter { it !in taggers }, "逃げきった!")
    override fun sidebar(g: Gamer) = listOf("<red>鬼 <white>${taggers.size}", "<green>動ける人 <white>${free().size}", "<aqua>凍った人 <white>${iced.size}")
}

/** 巨人 vs 小人: one huge player against everyone else. */
class TitanHunt(c: MatchContext) : Match(c) {
    private var titan: Gamer? = null

    /** The ogre everyone but its player sees. */
    private var puppet: Puppet? = null
    private var stage: Stage? = null

    override fun onStart() {
        val g = titan?.takeIf { it.id in gamers } ?: return
        if (!allDressed()) return
        val others = dressed().filter { it != g.player }
        val s = stage(g.player.location, others)
        stage = s
        puppet = Puppet(s, Rig.OGRE, 5.4f)
        g.player.isInvisible = true
        others.forEach { it.sendEquipmentChange(g.player, org.bukkit.inventory.EquipmentSlot.HAND, ItemStack(Material.AIR)) }
    }

    private fun undress() {
        stage?.clear()
        stage = null
        puppet = null
    }

    override fun onLeave(g: Gamer) {
        if (g === titan) undress()
    }

    override fun onDeath(g: Gamer, killer: Gamer?) {
        if (g === titan) undress()
        super.onDeath(g, killer)
    }

    init {
        pvp = true
        naturalRegen = false
        freeze = 3
    }

    override fun build() {
        build.disc(0, 64, 0, 32, Material.GRASS_BLOCK)
        build.disc(0, 63, 0, 32, Material.DIRT)
        build.ring(0, 65, 0, 33, 12, Material.STONE_BRICKS)
        repeat(26) {
            val a = Random.nextDouble(PI * 2)
            val r = Random.nextDouble(8.0, 27.0)
            val x = (cos(a) * r).toInt()
            val z = (sin(a) * r).toInt()
            build.walls(x - 2, 65, z - 2, x + 2, 68, z + 2, listOf(Material.BRICKS, Material.OAK_PLANKS, Material.WHITE_TERRACOTTA).random())
            build.fill(x - 2, 69, z - 2, x + 2, 69, z + 2, Material.DARK_OAK_PLANKS)
            build.fill(x, 65, z - 2, x, 66, z - 2, Material.AIR)
            build.fill(x, 65, z + 2, x, 66, z + 2, Material.AIR)
        }
        build.disc(0, 65, 0, 5, Material.AIR)
    }

    override fun spawn(g: Gamer, index: Int, total: Int): Location {
        // the first of the shuffled players
        if (index == 0) {
            titan = g
            return at(0.5, 72.0, 0.5)
        }
        return circle(world, 0.5, 66.0, 0.5, 29.0, total - 1)[index - 1]
    }

    override fun kit(p: Player, g: Gamer) {
        if (g === titan) {
            p.getAttribute(Attribute.SCALE)?.baseValue = 6.0
            p.getAttribute(Attribute.STEP_HEIGHT)?.baseValue = 5.0
            p.getAttribute(Attribute.ENTITY_INTERACTION_RANGE)?.baseValue = 10.0
            p.getAttribute(Attribute.KNOCKBACK_RESISTANCE)?.baseValue = 1.0
            p.getAttribute(Attribute.MAX_HEALTH)?.baseValue = minOf(1000.0, 30.0 + maxOf(1, started - 1) * 40)
            p.health = p.getAttribute(Attribute.MAX_HEALTH)!!.value
            p.inventory.addItem(item(Material.BONE, "<red>踏みつぶせ! <gray>(右クリックで地団駄)"))
            p.showTitle(titleOf("<red><bold>あなたは巨人", "<white>小人を全員踏みつぶせ", 0, 60))
        } else {
            p.inventory.addItem(item(Material.BOW, null, 1, Enchantment.POWER to 1), item(Material.STONE_SWORD), item(Material.ARROW, null, 40), item(Material.GOLDEN_APPLE, null, 2))
            p.inventory.setBoots(item(Material.LEATHER_BOOTS))
        }
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        if (g !== titan || item?.type != Material.BONE || g.player.hasCooldown(Material.BONE)) return
        g.player.setCooldown(Material.BONE, 80)
        puppet?.act(Puppet.Action.SMASH)
        val l = g.player.location
        world.playSound(l, Sound.ENTITY_GENERIC_EXPLODE, 1.5f, 0.5f)
        world.spawnParticle(Particle.EXPLOSION, l, 15, 4.0, 0.3, 4.0)
        for (o in active) if (o !== g && o.player.location.distance(l) < 9 && o.player.y < l.y + 4) {
            o.player.damage(6.0, g.player)
            if (o.alive) o.player.velocity = o.player.location.toVector().subtract(l.toVector()).setY(0).let { if (it.lengthSquared() < 0.01) Vector(1, 0, 0) else it.normalize() }.multiply(1.2).setY(0.7)
        }
    }

    override fun onTick() {
        val g = titan?.takeIf { it.alive && it.id in gamers } ?: return
        if (ticks % 2 == 0) puppet?.update(g.player.location, 2)
        if (ticks % 10 != 0) return
        // being under the feet hurts
        val l = g.player.location
        for (o in active) if (o !== g && hypot(o.player.x - l.x, o.player.z - l.z) < 1.8 && o.player.y in l.y - 1..l.y + 1.5) o.player.damage(5.0, g.player)
        g.player.sendActionBar(mm("<red>体力 ${g.player.health.toInt()}"))
    }

    override fun onHit(attacker: Gamer, victim: Gamer, e: EntityDamageByEntityEvent) {
        if (attacker !== titan && victim !== titan) e.isCancelled = true
        else if (attacker === titan && e.cause == EntityDamageEvent.DamageCause.ENTITY_ATTACK) {
            e.damage = maxOf(e.damage, 6.0)
            puppet?.act(Puppet.Action.STRIKE)
        }
        else if (victim === titan) attacker.score += maxOf(1, e.damage.toInt())
    }

    override fun checkEnd() {
        if (alive.isEmpty()) return finish(emptyList())
        if (started == 1) return
        val t = titan
        if (t == null || !t.alive) finish(gamers.values.filter { it !== t }, "小人の勝利! 巨人を倒した!")
        else if (alive.size == 1) finish(listOf(t), "巨人 ${t.name} の勝利!")
    }

    override fun onTimeUp() = finish(alive.filter { it !== titan }, "小人が生き残った!")
    override fun sidebar(g: Gamer) = listOf("<red>巨人の体力 <white>${titan?.takeIf { it.alive && it.id in gamers }?.player?.health?.toInt() ?: 0}") + ranking("ダメージ", 6)
}

/** ワードウルフ: everybody knows a word, one of them a slightly different one. */
class WordWolf(c: MatchContext) : Match(c) {
    private val pair = listOf(
        "ラーメン" to "うどん", "クリーパー" to "ゾンビ", "海" to "プール", "コンビニ" to "スーパー", "犬" to "猫", "ダイヤモンド" to "エメラルド", "電車" to "バス",
        "クリスマス" to "お正月", "カレー" to "シチュー", "ネザー" to "エンド", "映画館" to "カラオケ", "りんご" to "金のりんご", "YouTube" to "TikTok", "雪" to "雨",
        "遊園地" to "動物園", "ボート" to "トロッコ", "マクドナルド" to "ケンタッキー", "弓" to "トライデント", "温泉" to "サウナ", "建築" to "整地", "サンタ" to "トナカイ", "めがね" to "コンタクト",
    ).random().let { if (Random.nextBoolean()) it else it.second to it.first }
    private var wolf: Gamer? = null
    private var voting = false
    private val votes = HashMap<Gamer, Gamer>()
    private var ballot: List<Gamer> = emptyList()

    override fun build() {
        build.disc(0, 64, 0, 8, Material.DARK_OAK_PLANKS)
        build.disc(0, 64, 0, 3, Material.RED_WOOL)
        build.ring(0, 65, 0, 9, 4, Material.TINTED_GLASS)
        build.set(0, 65, 0, Material.CAMPFIRE)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, 0.5, 65.0, 0.5, 5.5, total)[index]
    private fun word(g: Gamer) = if (g === wolf) pair.second else pair.first

    override fun onStart() {
        wolf = gamers.values.random()
        gamers.values.forEach { it.player.showTitle(titleOf("<yellow>${word(it)}", "<white>あなたの言葉", 0, 80)) }
        tell("<gray>1人だけ違う言葉を持った<red>ウルフ</red>がいます（本人も知りません）。チャットで話し合って見つけよう")
    }

    override fun onSecond() {
        gamers.values.forEach { it.player.sendActionBar(mm("<gray>あなたの言葉: <yellow>${word(it)}" + if (voting) " <red>投票中!" else "")) }
        if (voting && votes.size >= gamers.size) decide()
    }

    override fun onTimeUp() {
        if (voting) return decide()
        voting = true
        left = 25
        ballot = gamers.values.toList()
        title("<red><bold>投票!", "<white>ウルフだと思う人の頭を右クリック", 0, 60)
        for (g in ballot) ballot.forEachIndexed { i, target ->
            g.player.inventory.setItem(i, item(Material.PLAYER_HEAD, "<yellow>${target.name} <gray>(クリックで投票)").apply {
                editMeta(org.bukkit.inventory.meta.SkullMeta::class.java) { it.owningPlayer = target.player }
            })
        }
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        if (!voting || item?.type != Material.PLAYER_HEAD) return
        val target = ballot.getOrNull(g.player.inventory.heldItemSlot) ?: return
        if (target === g) return g.player.sendMessage(mm("<red>自分には投票できません"))
        votes[g] = target
        g.player.sendMessage(mm("<gray>${target.name} に投票しました"))
    }

    private fun decide() {
        val count = votes.values.groupingBy { it }.eachCount()
        count.entries.sortedByDescending { it.value }.forEach { tell("<white>${it.key.name} <gray>${it.value}票") }
        val best = count.values.maxOrNull() ?: 0
        val out = count.filterValues { it == best }.keys.singleOrNull()
        val w = wolf!!
        tell("<gray>ウルフは <red>${w.name}</red>。言葉は <yellow>${pair.first}</yellow> と <red>${pair.second}")
        if (out === w) finish(gamers.values.filter { it !== w }, "市民の勝利! ウルフを見つけた") else finish(listOf(w), "ウルフ ${w.name} の勝利!")
    }

    override fun onLeave(g: Gamer) {
        votes -= g
        votes.values.removeIf { it === g }
        if (g === wolf) finish(gamers.values.toList(), "ウルフ ${g.name} が逃げ出した!")
    }

    override fun onFall(g: Gamer) {
        g.player.teleport(at(3.5, 65.0, 0.5))
    }

    override fun onDamage(g: Gamer, e: EntityDamageEvent) {
        e.isCancelled = true
    }

    override fun sidebar(g: Gamer) = listOf(if (voting) "<red>投票中 <white>${votes.size}/${gamers.size}" else "<yellow>話し合い中")

    override val clockName get() = if (voting) "投票" else "話し合い"
}

/** 反射神経: click when it turns green, not before. */
class Reflexes(c: MatchContext) : Match(c) {
    private var round = 0
    private var greenAt = 0
    private var green = false
    private var until = 60
    private var feintAt = -1
    private val done = LinkedHashMap<Gamer, Int>()
    private val fastest = HashMap<Gamer, Long>()

    override fun recordOf(g: Gamer) = fastest[g]

    override fun build() {
        build.fill(-9, 64, -5, 9, 64, 7, Material.POLISHED_DEEPSLATE)
        build.walls(-10, 65, -6, 10, 67, 5, Material.BARRIER)
        screen(Material.BLACK_CONCRETE)
    }

    private fun screen(m: Material) = build.fill(-6, 65, 7, 6, 73, 7, m)
    override fun spawn(g: Gamer, index: Int, total: Int) = at(index % 9 * 2 - 7.5, 65.0, 0.5 - index / 9 * 2)

    override fun onTick() {
        if (greenAt == 0) {
            if (ticks < until) return
            if (round == ROUNDS) return finishByScore()
            round++
            done.clear()
            green = false
            greenAt = ticks + Random.nextInt(50, 150)
            feintAt = if (Random.nextInt(2) == 0) ticks + Random.nextInt(25, 45) else -1
            screen(Material.RED_CONCRETE)
            title("", "<gray>緑になったらクリック…", 0, 30)
            return
        }
        if (!green && ticks == feintAt) screen(listOf(Material.YELLOW_CONCRETE, Material.LIME_TERRACOTTA, Material.LIGHT_BLUE_CONCRETE).random())
        if (!green && ticks == greenAt) {
            green = true
            screen(Material.LIME_CONCRETE)
            sound(Sound.BLOCK_NOTE_BLOCK_PLING, 2f)
        }
        if (green && (ticks > greenAt + 40 || done.size >= gamers.size)) {
            greenAt = 0
            until = ticks + 40
            screen(Material.BLACK_CONCRETE)
        }
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = react(g)
    override fun onSwing(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = react(g)

    private fun react(g: Gamer) {
        if (greenAt == 0 || g in done) return
        if (!green) {
            done[g] = -1
            return g.point(-1, "フライング!")
        }
        fastest.merge(g, (ticks - greenAt) * 50L, ::minOf)
        val rank = done.values.count { it >= 0 } + 1
        done[g] = ticks - greenAt
        g.point(maxOf(1, 4 - rank), "${rank}番目! ${(ticks - greenAt) * 50}ミリ秒")
    }

    override fun onFall(g: Gamer) {
        g.player.teleport(at(0.5, 65.0, 0.5))
    }

    override fun sidebar(g: Gamer) = listOf("<gray>ラウンド <white>$round/$ROUNDS") + ranking()

    private companion object {
        const val ROUNDS = 12
    }
}

/** 数えろ: a parade of animals, and one question about it. */
class AnimalCount(c: MatchContext) : AnswerGame(c, 8, 28) {
    private val kinds = listOf(EntityType.SHEEP to "羊", EntityType.PIG to "ブタ", EntityType.COW to "牛", EntityType.CHICKEN to "ニワトリ")
    private val parade = ArrayList<Pair<Entity, Double>>()

    override fun build() {
        super.build()
        build.fill(-20, 65, 13, 20, 65, 18, Material.LIME_CONCRETE)
    }

    override fun ask() {
        parade.forEach { it.first.remove() }
        parade.clear()
        val (type, name) = kinds.random()
        val all = List(Random.nextInt(4, 7 + round)) { type } + List(6 + round * 3) { (kinds.filter { it.first != type }).random().first }
        for (t in all) {
            val z = 13.5 + Random.nextInt(5)
            val animal = world.spawnEntity(at(-19.0 - Random.nextDouble(2.0 + all.size * 0.5), 66.0, z, -90f), t) as LivingEntity
            animal.setAI(false)
            animal.setGravity(false)
            animal.isSilent = true
            parade += animal to Random.nextDouble(0.18, 0.3 + round * 0.03)
        }
        answers = setOf(all.count { it == type }.toString())
        question = "<yellow>${name}は何匹?"
        title("<yellow>${name}は何匹?", "<gray>通り過ぎたら答えよう", 0, 60)
        tell("<gold>第${round}問: <white>通り過ぎた${name}は全部で何匹?")
    }

    override fun onTick() {
        super.onTick()
        parade.forEach { (e, speed) -> if (e.location.x < 21) e.teleport(e.location.add(speed, 0.0, 0.0)) else e.remove() }
        // not before the last one is gone: the dialog would hide them
        if (parade.removeIf { !it.first.isValid } && parade.isEmpty()) openAll()
    }

    override fun onEntityDamage(target: Entity, attacker: Gamer?, e: EntityDamageEvent) {
        e.isCancelled = true
    }
}

/** 注文ラッシュ: fetch the three things on the list and bring them to the counter. */
class OrderRush(c: MatchContext) : Match(c) {
    private val goods = mapOf(
        Material.APPLE to "リンゴ", Material.BREAD to "パン", Material.COD to "魚", Material.EGG to "卵", Material.MILK_BUCKET to "牛乳", Material.CAKE to "ケーキ", Material.CARROT to "ニンジン",
        Material.POTATO to "ジャガイモ", Material.HONEY_BOTTLE to "はちみつ", Material.COOKIE to "クッキー", Material.MELON_SLICE to "スイカ", Material.BEEF to "牛肉", Material.SUGAR to "砂糖", Material.BOOK to "本",
        Material.CLOCK to "時計", Material.TORCH to "たいまつ", Material.BUCKET to "バケツ", Material.SADDLE to "鞍", Material.COMPASS to "コンパス", Material.LEAD to "リード", Material.BRUSH to "ブラシ",
        Material.GLASS_BOTTLE to "ガラス瓶", Material.FEATHER to "羽根", Material.SPYGLASS to "望遠鏡",
    )
    private val shelves = HashMap<Block, Material>()
    private val orders = HashMap<Gamer, List<Material>>()
    private val counter = HashSet<Block>()

    init {
        freeze = 3
    }

    override fun build() {
        build.fill(-17, 64, -13, 17, 64, 13) { x, _, z -> if ((x + z) % 2 == 0) Material.WHITE_CONCRETE else Material.LIGHT_BLUE_CONCRETE }
        build.walls(-18, 64, -14, 18, 69, 14, Material.SMOOTH_QUARTZ)
        val spots = listOf(-11, -7, 7, 11).flatMap { z -> listOf(-14, -9, -4, 4, 9, 14).map { x -> x to z } }.shuffled()
        goods.keys.zip(spots).forEach { (m, at) ->
            val (x, z) = at
            build.set(x, 65, z, Material.BARREL)
            shelves[world.getBlockAt(x, 65, z)] = m
            world.spawn(at(x + 0.5, 66.5, z + 0.5), ItemDisplay::class.java) {
                it.setItemStack(ItemStack(m))
                it.billboard = Display.Billboard.VERTICAL
            }
        }
        for (x in -1..1) for (z in -1..1) {
            build.set(x, 65, z, Material.GOLD_BLOCK)
            counter += world.getBlockAt(x, 65, z)
        }
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, 0.5, 65.0, 0.5, 4.5, total)[index]
    override fun onStart() = active.forEach { order(it) }

    override fun kit(p: Player, g: Gamer) {
        p.effect(PotionEffectType.SPEED, -1, 2)
        p.sendMessage(mm("<gray>たるをクリックで商品を取り、真ん中の金ブロックをクリックで納品。持てるのは5個まで、スニークで全部捨てます"))
    }

    private fun order(g: Gamer) {
        orders[g] = goods.keys.shuffled().take(3)
        show(g)
    }

    private fun show(g: Gamer) {
        val wanted = orders[g] ?: return
        val inv = g.player.inventory
        g.player.sendActionBar(mm("<yellow>注文: " + wanted.joinToString(" ") { if (inv.contains(it)) "<green>✔${goods[it]}</green>" else "<white>${goods[it]}</white>" }))
    }

    override fun onSecond() = active.forEach { show(it) }
    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        // drinking the milk is not part of the job
        e.isCancelled = true
        click(g, e.clickedBlock)
    }

    override fun onSwing(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = click(g, e.clickedBlock)

    private fun click(g: Gamer, b: Block?) {
        val inv = g.player.inventory
        val m = shelves[b]
        if (m != null) {
            if (inv.contains(m)) return
            if (inv.contents.count { it != null } >= 5) return g.player.sendMessage(mm("<red>もう持てません（スニークで捨てる）"))
            inv.addItem(ItemStack(m))
            g.player.playSound(g.player.location, Sound.ENTITY_ITEM_PICKUP, 1f, 1f)
            return show(g)
        }
        if (b !in counter) return
        val wanted = orders[g] ?: return
        if (!wanted.all { inv.contains(it) }) return
        wanted.forEach { inv.remove(it) }
        g.point(1, "納品!")
        order(g)
    }

    override fun onSneak(g: Gamer) {
        g.player.inventory.clear()
        show(g)
    }

    override fun onFall(g: Gamer) {
        g.player.teleport(at(4.5, 65.0, 0.5))
    }

    override fun sidebar(g: Gamer) = orders[g].orEmpty().map { "<white>・${goods[it]}" } + ranking("件", 6)
}

/** ラッキーブロック大戦: yellow blocks with anything inside, good or bad. */
class LuckyBlocks(c: MatchContext) : ChestGame(c) {
    private val radius = 26

    init {
        freeze = 3
        voidY = 50.0
    }

    override fun build() {
        build.island(0, 64, 0, radius)
        build.fill(-1, 63, -1, 1, 63, 1, Material.BEDROCK)
        repeat(12) { spot().let { build.tree(it.first, 65, it.second) } }
        repeat(45) { lucky() }
    }

    private fun spot(): Pair<Int, Int> {
        val a = Random.nextDouble(PI * 2)
        val r = Random.nextDouble(3.0, radius - 3.0)
        return (cos(a) * r).toInt() to (sin(a) * r).toInt()
    }

    private fun lucky() {
        val (x, z) = spot()
        if (build.get(x, 65, z).isAir && build.get(x, 64, z).isSolid) build.set(x, 65, z, Material.SPONGE)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, 0.5, 65.0, 0.5, radius - 4.0, total)[index].apply {
        build.fill(blockX, 65, blockZ, blockX, 66, blockZ, Material.AIR)
    }

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(item(Material.WOODEN_SWORD), item(Material.COOKED_BEEF, null, 4))
        p.getAttribute(Attribute.ATTACK_SPEED)?.baseValue = 24.0
    }

    override fun onBreak(g: Gamer, b: Block, e: BlockBreakEvent): Boolean {
        if (isKept(b)) return false
        if (b.type != Material.SPONGE) return true
        e.isDropItems = false
        open(g, b.location.add(0.5, 0.5, 0.5))
        return true
    }

    private fun open(g: Gamer, l: Location) {
        val p = g.player
        fun drop(n: Int) = repeat(n) { world.dropItemNaturally(l, Loot.RICH.weighted()()) }
        val text = when (Random.nextInt(14)) {
            in 0..4 -> "<green>いい物が出た!".also { drop(2) }
            5 -> "<gold><bold>大当たり!!".also { drop(6); firework(l, org.bukkit.Color.YELLOW) }
            6 -> "<yellow>基本セット".also { repeat(4) { world.dropItemNaturally(l, Loot.BASIC.weighted()()) } }
            7 -> "<red>TNTだ、逃げろ!".also { repeat(3) { world.spawn(l, TNTPrimed::class.java) { it.fuseTicks = Random.nextInt(30, 55) } } }
            8 -> "<red>ゾンビの群れ!".also {
                repeat(3) {
                    world.spawn(l, Zombie::class.java) {
                        it.equipment.setHelmet(ItemStack(Material.LEATHER_HELMET))
                        it.target = p
                    }
                }
            }
            9 -> "<aqua>びよーん!".also {
                p.velocity = Vector(0.0, 2.2, 0.0)
                p.effect(PotionEffectType.SLOW_FALLING, 12)
            }
            10 -> "<light_purple>巨大化した!".also { p.getAttribute(Attribute.SCALE)?.baseValue = 2.0; p.effect(PotionEffectType.STRENGTH, 20) }
            11 -> "<light_purple>小さくなった!".also { p.getAttribute(Attribute.SCALE)?.baseValue = 0.4; p.effect(PotionEffectType.SPEED, 30, 2) }
            12 -> "<dark_purple>誰かと入れ替わった!".also {
                val other = active.filter { it !== g }.randomOrNull()?.player ?: return@also
                val here = p.location
                p.teleport(other.location)
                other.teleport(here)
            }
            else -> "<red>雷!".also { world.strikeLightningEffect(p.location); p.damage(5.0) }
        }
        if (g.id in gamers) p.sendActionBar(mm(text))
        world.spawnParticle(Particle.HAPPY_VILLAGER, l, 12, 0.4, 0.4, 0.4)
    }

    override fun onPlace(g: Gamer, b: Block, e: BlockPlaceEvent) = if (b.type == Material.TNT) super.onPlace(g, b, e) else b.y < 80

    override fun onSecond() {
        if (left % 3 == 0) lucky()
        if (spec.seconds - left == spec.seconds / 2) {
            tell("<red><bold>ワールドボーダーが縮み始めました!")
            border(12.0, radius * 2.0 + 6, spec.seconds / 3L)
        }
    }

    override fun sidebar(g: Gamer) = listOf("<gray>キル <white>${g.kills}")
}

/** ザ・ウォールズ: dig and craft behind walls; then they come down. */
class TheWalls(c: MatchContext) : ChestGame(c) {
    private val half = 27
    private var open = false
    private val prepare get() = spec.seconds * 2 / 5

    init {
        sides = listOf(Side(Dye.RED), Side(Dye.BLUE), Side(Dye.LIME), Side(Dye.YELLOW))
        freeze = 3
        voidY = 40.0
        pvp = false // not through the walls
    }

    override fun build() {
        build.fill(-half, 48, -half, half, 64, half) { x, y, z ->
            val depth = 64 - y
            val roll = Random.nextInt(1000)
            when {
                y == 48 -> Material.BEDROCK
                y == 64 -> Material.GRASS_BLOCK
                depth < 3 -> Material.DIRT
                roll < depth / 2 -> Material.DIAMOND_ORE
                roll < 14 + depth -> Material.GOLD_ORE
                roll < 70 + depth -> Material.IRON_ORE
                roll < 100 + depth -> Material.COAL_ORE
                else -> Material.STONE
            }
        }
        build.walls(-half - 1, 48, -half - 1, half + 1, 90, half + 1, Material.BARRIER)
        walls(Material.RED_STAINED_GLASS)
        for (sx in listOf(-1, 1)) for (sz in listOf(-1, 1)) repeat(9) {
            val x = sx * Random.nextInt(4, half - 2)
            val z = sz * Random.nextInt(4, half - 2)
            if (hypot(x - sx * 14.0, z - sz * 14.0) > 4 && build.get(x, 65, z).isAir) build.tree(x, 65, z)
        }
    }

    private fun walls(m: Material) {
        build.fill(-half, 49, 0, half, 90, 0, m)
        build.fill(0, 49, -half, 0, 90, half, m)
    }

    override fun spawn(g: Gamer, index: Int, total: Int): Location {
        val i = sides.indexOf(g.team)
        return at((if (i % 2 == 0) -14 else 14) + 0.5 + index / 4 % 3, 65.0, (if (i / 2 == 0) -14 else 14) + 0.5)
    }

    override fun kit(p: Player, g: Gamer) {
        p.inventory.addItem(
            item(Material.IRON_PICKAXE, null, 1, Enchantment.EFFICIENCY to 3), item(Material.STONE_AXE), item(Material.CRAFTING_TABLE), item(Material.COOKED_BEEF, null, 10), item(Material.STICK, null, 6),
        )
        p.effect(PotionEffectType.HASTE, prepare, 2)
        p.effect(PotionEffectType.NIGHT_VISION, -1)
        p.getAttribute(Attribute.ATTACK_SPEED)?.baseValue = 24.0
        p.sendMessage(mm("<gray>鉱石は精錬済みで出ます。壁が消えるまでに装備を作れ!"))
    }

    private fun isWall(b: Block) = !open && (b.x == 0 || b.z == 0)

    override fun onBreak(g: Gamer, b: Block, e: BlockBreakEvent): Boolean {
        if (isKept(b) || isWall(b) || b.type == Material.BEDROCK || b.type == Material.BARRIER) return false
        val ready = when (b.type) {
            Material.IRON_ORE -> Material.IRON_INGOT
            Material.GOLD_ORE -> Material.GOLD_INGOT
            else -> return true
        }
        e.isDropItems = false
        world.dropItemNaturally(b.location.add(0.5, 0.5, 0.5), ItemStack(ready))
        return true
    }

    override fun onPlace(g: Gamer, b: Block, e: BlockPlaceEvent) = !isWall(b) && b.y < 85 && (b.type != Material.TNT || super.onPlace(g, b, e))

    override fun onExplode(e: EntityExplodeEvent) {
        e.blockList().removeIf { isWall(it) }
        super.onExplode(e)
    }

    override fun onSecond() {
        val rest = prepare - (spec.seconds - left)
        if (rest == 0) {
            open = true
            pvp = true
            walls(Material.AIR)
            title("<red><bold>壁が消えた!", "<white>戦え!", 0, 40)
            sound(Sound.ENTITY_WITHER_SPAWN, 1f, 0.6f)
        }
        if (rest == -45) {
            tell("<red><bold>ワールドボーダーが縮み始めました!")
            border(12.0, half * 2.0 + 2, maxOf(30, left - 30).toLong())
        }
    }

    /** Teams, so the side with most people left wins. */
    override fun onTimeUp() {
        val counts = sides.associateWith { s -> alive.count { it.team === s } }
        val best = counts.values.max()
        counts.filterValues { it == best }.keys.singleOrNull()?.let { finish(it) } ?: finish(emptyList(), "引き分け!")
    }

    override fun sidebar(g: Gamer) = sides.map { s -> "${s.label} <white>${alive.count { it.team === s }}人" }

    override fun phase() = Phase("壁が消えるまで", (prepare - (spec.seconds - left)) * 20)
}
