package net.azisaba.jg.plugin.arcade.games

import io.papermc.paper.event.player.AsyncChatEvent
import net.azisaba.jg.plugin.arcade.AnswerDialog
import net.azisaba.jg.plugin.arcade.Dye
import net.azisaba.jg.plugin.arcade.Gamer
import net.azisaba.jg.plugin.arcade.Match
import net.azisaba.jg.plugin.arcade.MatchContext
import net.azisaba.jg.plugin.arcade.MatchState
import net.azisaba.jg.plugin.arcade.circle
import net.azisaba.jg.plugin.arcade.item
import net.azisaba.jg.plugin.arcade.mm
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.ItemStack
import kotlin.random.Random

/** A stage where players stand and type answers into a dialog. */
abstract class AnswerGame(c: MatchContext, private val rounds: Int, private val roundSeconds: Int) : Match(c) {
    protected var round = 0
        private set
    @Volatile
    protected var answers: Set<String> = emptySet()
    /** The question in the dialog. */
    protected var question = ""
    private var until = 0
    private val solved = LinkedHashSet<Gamer>()

    override fun build() {
        build.disc(0, 64, 0, 10, Material.PURPLE_CONCRETE)
        build.disc(0, 64, 0, 7, Material.MAGENTA_CONCRETE)
        build.ring(0, 65, 0, 11, 3, Material.GLASS)
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = circle(world, 0.5, 65.0, 0.5, 7.0, total)[index]

    override fun kit(p: Player, g: Gamer) {
        p.inventory.setItem(0, item(AnswerDialog.MATERIAL, AnswerDialog.ITEM))
    }

    override fun onFall(g: Gamer) {
        g.player.teleport(spawn(g, 0, 1))
    }

    /** Sets [answers] and [question] and shows it. */
    protected abstract fun ask()

    override fun onStart() {
        until = 100
    }

    override fun onTick() {
        if (ticks < until) return
        if (answers.isEmpty()) {
            if (round >= rounds) return finishByScore()
            round++
            solved.clear()
            ask()
            until = ticks + roundSeconds * 20
            sound(Sound.BLOCK_NOTE_BLOCK_PLING, 1f)
        } else {
            tell("<red>時間切れ! <gray>正解は <white>${answers.first()}")
            next()
        }
    }

    private fun next() {
        answers = emptySet()
        until = ticks + 50
        gamers.values.forEach { closeAnswer(it) }
    }

    /** Opens the dialog for everyone who has not solved this question. */
    protected fun openAll() = active.forEach { open(it) }

    private fun open(g: Gamer, wrong: String? = null) {
        if (answers.isEmpty() || g in solved) return
        val body = mm("<white>$question")
        askFor(g, round, "第${round}問", if (wrong == null) body else body.append(mm("<newline><newline><red>違います: ")).append(Component.text(wrong)), wrong.orEmpty())
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        if (item?.type == AnswerDialog.MATERIAL) open(g)
    }

    override fun onAnswer(g: Gamer, question: Int, text: String) {
        val right = answers
        if (right.isEmpty() || question != round || g in solved) return closeAnswer(g)
        if (!matches(text)) {
            g.player.playSound(g.player.location, Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.7f)
            return open(g, text)
        }
        solved += g
        closeAnswer(g)
        val points = maxOf(1, 4 - solved.size)
        g.point(points, "正解!")
        tell("<green>${g.name} が正解! <gray>(+$points)")
        if (solved.size >= minOf(3, gamers.size)) {
            tell("<gray>正解は <white>${right.first()}")
            next()
        }
    }

    /** Nobody gives the answer away in the chat, also when a chat plugin put a conversion next to it. */
    override fun onChat(p: Player, text: String, e: AsyncChatEvent) {
        val said = " ${normalize(text)} "
        if (answers.none { " ${normalize(it)} " in said }) return
        e.isCancelled = true
        p.sendActionBar(mm("<red>答えはチャットではなく、名札を右クリックして入力してください"))
    }

    private fun matches(text: String) = answers.any { normalize(it) == normalize(text) }

    private fun normalize(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC).trim().lowercase()

    override fun sidebar(g: Gamer) = listOf("<gray>第 <white>$round/$rounds<gray> 問") + ranking()

    override val showsTotal get() = false
    override fun phase() = if (answers.isEmpty()) null else Phase("第${round}問", until - ticks)
}

class MathQuiz(c: MatchContext) : AnswerGame(c, 12, 20) {
    override fun ask() {
        val hard = round / 4
        val (text, result) = when (Random.nextInt(3 + minOf(1, hard))) {
            0 -> Random.nextInt(10, 60 + hard * 200).let { a -> Random.nextInt(10, 60 + hard * 200).let { b -> "$a + $b" to a + b } }
            1 -> Random.nextInt(40, 100 + hard * 200).let { a -> Random.nextInt(5, a).let { b -> "$a - $b" to a - b } }
            2 -> Random.nextInt(3, 10 + hard * 6).let { a -> Random.nextInt(3, 10 + hard * 3).let { b -> "$a × $b" to a * b } }
            else -> Triple(Random.nextInt(2, 12), Random.nextInt(2, 12), Random.nextInt(1, 50)).let { (a, b, x) -> "$a × $b + $x" to a * b + x }
        }
        answers = setOf(result.toString())
        question = "<yellow>$text = ?"
        openAll()
        tell("<gold>第${round}問: <white>$text = ?")
    }
}

class TypingRace(c: MatchContext) : AnswerGame(c, 10, 20) {
    private val words = listOf(
        "junkgames", "creeper aw man", "azisaba network", "endermandragora", "netherite pickaxe", "redstone comparator", "do not dig straight down",
        "enchanted golden apple", "waxed oxidized cut copper stairs", "never gonna mine you up", "quick brown fox", "minecraft is a survival game",
        "obsidian", "chorus fruit", "sticky piston", "dragon egg", "totem of undying", "crying obsidian", "shulker box", "lapis lazuli",
        "the end is never the end", "polished blackstone brick wall", "mooshroom", "glow lichen", "suspicious stew", "lightning rod",
    ).shuffled()

    override fun ask() {
        val w = words[round % words.size]
        answers = setOf(w)
        question = "<aqua>$w</aqua><newline><gray>そのまま打ち込め!"
        openAll()
        tell("<gold>第${round}問: <white>$w")
    }
}

/** 並べ替えクイズ: the letters of a Minecraft word in the wrong order. */
class WordScramble(c: MatchContext) : AnswerGame(c, 10, 25) {
    private val words = listOf(
        "クリーパー", "エンダーマン", "ダイヤモンド", "レッドストーン", "ネザーゲート", "ウィザー", "エンチャント", "ビーコン", "ガーディアン", "シュルカー",
        "ホッパー", "ピストン", "ラピスラズリ", "エリトラ", "トライデント", "ファントム", "ウーパールーパー", "コンパレーター", "スケルトン", "ガスト",
        "マグマキューブ", "ピグリン", "ネザライト", "グロウストーン", "ジャックオランタン", "トロッコ", "ディスペンサー", "コンジット", "ブレイズロッド", "マインクラフト",
    ).shuffled()

    override fun ask() {
        val w = words[round % words.size]
        answers = setOf(w)
        var mixed = w
        while (mixed == w) mixed = w.toList().shuffled().joinToString("")
        question = "<light_purple>$mixed</light_purple><newline><gray>並べ替えて言葉にしよう"
        openAll()
        tell("<gold>第${round}問: <white>$mixed")
    }
}

/** ○×クイズ: stand on the right half, the other one opens. */
class TrueFalse(c: MatchContext) : Match(c) {
    private val questions = listOf(
        "ダイヤモンドのツルハシは黒曜石を壊せる" to true, "クリーパーは猫を怖がる" to true, "ネザーで水バケツを使える" to false, "エンダーマンは水に弱い" to true,
        "ネザライトの防具は溶岩で燃える" to false, "ハチは一度刺すと死んでしまう" to true, "村人は雷に打たれるとウィッチになる" to true, "豚は雷に打たれるとホグリンになる" to false,
        "金のツルハシは石のツルハシより長持ちする" to false, "カボチャをかぶるとエンダーマンに怒られない" to true, "ファントムは寝ていない人を襲う" to true, "ウィザーの頭は5つある" to false,
        "エンドラの卵はツルハシで直接回収できる" to false, "シルバーフィッシュは雪玉でダメージを受ける" to false, "ブレイズは雪玉でダメージを受ける" to true, "ピグリンは金が好き" to true,
        "ベッドはエンドで寝ると爆発する" to true, "1スタックは最大64個、卵は16個" to true, "スライムボールはネザーのマグマキューブから出る" to false, "ウォーデンは目が見えない" to true,
        "ヤギは角を落とすことがある" to true, "ニワトリは落下ダメージを受ける" to false, "トロッコは水の中を走れない" to false, "ビーコンは空が見えないと動かない" to true,
        "砂漠の村にはラクダがいることがある" to true, "ガストの涙はエンドクリスタルの材料になる" to true, "ウーパールーパーは死んだふりをする" to true, "オウムにクッキーをあげると喜ぶ" to false,
        "ラマは唾を吐く" to true, "イカはミルクを出す" to false, "リンゴは白樺から落ちる" to false, "コンパスは常に北を指す" to false,
    ).shuffled()
    private var index = -1
    private var until = 60
    private var open = false

    init {
        voidY = 55.0
    }

    override fun build() = floor(null)

    private fun floor(gone: Boolean?) = build.fill(-14, 64, -9, 14, 64, 9) { x, _, _ ->
        if (x in -1..1) (if (gone == null) Material.WHITE_CONCRETE else Material.AIR)
        else if (x < 0) (if (gone == true) Material.AIR else Material.BLUE_CONCRETE)
        else if (gone == false) Material.AIR else Material.RED_CONCRETE
    }

    override fun spawn(g: Gamer, index: Int, total: Int) = at(0.5, 65.0, index % 17 - 7.5)

    override fun onTick() {
        if (ticks < until) return
        when {
            open || index < 0 -> {
                if (index + 1 >= questions.size) return finish(alive)
                index++
                open = false
                floor(null)
                until = ticks + maxOf(100, 200 - index * 10)
                title("", "<yellow>${questions[index].first}", 5, until - ticks)
                tell("<gold>第${index + 1}問: <white>${questions[index].first}<newline><blue>← 青が○</blue> <gray>/</gray> <red>赤が×")
            }
            else -> {
                open = true
                val right = questions[index].second
                val survivors = active.filter { (it.player.x < -1) == right && (it.player.x < -1 || it.player.x > 2) }
                tell("<gray>正解は " + if (right) "<blue><bold>○!" else "<red><bold>×!")
                until = ticks + 60
                if (survivors.isEmpty()) {
                    tell("<yellow>全員不正解! もう1問")
                    return
                }
                floor(!right)
                sound(Sound.BLOCK_PISTON_EXTEND, 0.7f)
            }
        }
    }

    override fun sidebar(g: Gamer) = listOf("<gray>第 <white>${index + 1}<gray> 問")

    override val showsTotal get() = false
    override fun phase() = if (open || index < 0) null else Phase("第${index + 1}問", until - ticks)
}

/** Plots to build on, shared by the building games. */
abstract class PlotGame(c: MatchContext, private val half: Int) : Match(c) {
    protected val plots = HashMap<Gamer, Location>()

    init {
        mode = GameMode.CREATIVE
        moveItems = true
    }

    override fun build() {}

    protected fun plot(index: Int): Location = at((index % 4 - 2) * (half * 2 + 8) + 0.5, 65.0, (index / 4) * (half * 2 + 8) + 20.5)

    protected fun floor(l: Location, m: Material) {
        val x = l.blockX
        val z = l.blockZ
        build.fill(x - half - 1, 64, z - half - 1, x + half + 1, 64, z + half + 1, Material.SMOOTH_STONE)
        build.fill(x - half, 64, z - half, x + half, 64, z + half, m)
    }

    override fun spawn(g: Gamer, index: Int, total: Int): Location {
        val l = plot(index)
        floor(l, Material.WHITE_CONCRETE)
        plots[g] = l
        return l.clone()
    }

    protected fun own(g: Gamer, b: Block): Boolean {
        val l = plots[g] ?: return false
        return kotlin.math.abs(b.x - l.blockX) <= half && kotlin.math.abs(b.z - l.blockZ) <= half && b.y in 65..95
    }

    override fun onFall(g: Gamer) {
        g.player.teleport(plots[g] ?: spectate)
    }

    override fun onDamage(g: Gamer, e: EntityDamageEvent) {
        e.isCancelled = true
    }
}

/** 建築バトル: a theme, a few minutes, then everyone votes on everyone. */
class BuildBattle(c: MatchContext) : PlotGame(c, 10) {
    private val theme = listOf(
        "家", "お城", "ドラゴン", "ラーメン", "クリスマス", "宇宙船", "猫", "海賊船", "遊園地", "すし", "ロボット", "お化け屋敷", "車", "スマホ", "トイレ",
        "雪だるま", "火山", "最強の剣", "学校", "クリーパー", "ハンバーガー", "魔法使いの塔", "電車", "ピザ", "温泉",
    ).random()
    private var showing = -1
    private var voteUntil = 0
    private lateinit var order: List<Gamer>
    private val votes = HashMap<Gamer, Int>()
    private val names = listOf("<red>ひどい" to Material.RED_CONCRETE, "<gold>いまいち" to Material.ORANGE_CONCRETE, "<yellow>ふつう" to Material.YELLOW_CONCRETE, "<green>良い" to Material.LIME_CONCRETE, "<aqua>最高!" to Material.DIAMOND_BLOCK)

    override fun onStart() {
        title("<gold>お題: <yellow>$theme", "<white>自分の土地に建てよう", 5, 100)
        tell("<gold>お題は <yellow><bold>$theme</bold></yellow> です!")
    }

    override fun onPlace(g: Gamer, b: Block, e: BlockPlaceEvent) = showing < 0 && own(g, b) && b.type != Material.TNT
    override fun onBreak(g: Gamer, b: Block, e: BlockBreakEvent) = showing < 0 && own(g, b)

    /** The building time is over; voting runs outside of the time limit. */
    override fun onTimeUp() {
        order = gamers.values.shuffled()
        left = 9999
        gamers.values.forEach { g ->
            g.player.inventory.clear()
            g.player.gameMode = GameMode.ADVENTURE
            g.player.allowFlight = true
            names.forEachIndexed { i, (name, m) -> g.player.inventory.setItem(i + 2, item(m, "$name <gray>(右クリックで投票)")) }
        }
        next()
    }

    private fun next() {
        order.getOrNull(showing)?.let { builder ->
            builder.score += votes.values.sum() * 10 / maxOf(1, votes.size)
            tell("<gray>建築者は <yellow>${builder.name}</yellow> でした")
        }
        votes.clear()
        showing++
        while (showing < order.size && order[showing].id !in gamers) showing++
        if (showing >= order.size) return finishByScore()
        voteUntil = ticks + 240
        val l = plots.getValue(order[showing])
        gamers.values.forEach { it.player.teleport(l.clone().add(0.0, 6.0, -9.0).apply { pitch = 30f; yaw = 0f }); it.player.isFlying = true }
        title("<yellow>作品 ${showing + 1}/${order.size}", "<white>アイテムで投票しよう", 5, 40)
    }

    override fun onTick() {
        if (showing >= 0 && ticks >= voteUntil) next()
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        if (showing < 0) return
        e.isCancelled = true
        val i = names.indexOfFirst { it.second == item?.type }
        if (i < 0) return
        if (order[showing] === g) return g.player.sendActionBar(mm("<red>自分の作品には投票できません"))
        votes[g] = i + 1
        g.player.sendActionBar(mm("<white>投票: ${names[i].first}"))
    }

    override fun sidebar(g: Gamer) = listOf("<gray>お題 <yellow>$theme")

    override val clockName get() = "建築の残り時間"
    override fun phase() = if (showing < 0) null else Phase("作品 ${showing + 1}/${order.size} に投票", voteUntil - ticks)
}

/** スピードビルダーズ: look for a few seconds, rebuild from memory. The worst copy is out. */
class SpeedBuilders(c: MatchContext) : PlotGame(c, 3) {
    private val palette = listOf(Material.OAK_PLANKS, Material.STONE_BRICKS, Material.RED_WOOL, Material.BLUE_WOOL, Material.GOLD_BLOCK, Material.OAK_LOG, Material.BOOKSHELF, Material.LIME_WOOL)
    private var pattern: Map<Triple<Int, Int, Int>, Material> = emptyMap()
    private var round = 0
    private var building = false
    private var until = 0

    init {
        mode = GameMode.SURVIVAL
        pickUp = true
    }

    override fun onStart() = show()

    private fun paste(l: Location, blocks: Boolean) {
        build.fill(l.blockX - 3, 65, l.blockZ - 3, l.blockX + 3, 72, l.blockZ + 3, Material.AIR)
        if (blocks) pattern.forEach { (at, m) -> build.set(l.blockX + at.first, 65 + at.second, l.blockZ + at.third, m) }
    }

    private fun show() {
        round++
        building = false
        val colors = palette.shuffled().take(2 + minOf(4, round / 2))
        // columns, so everything can be placed without scaffolding
        pattern = buildMap {
            repeat(4 + round * 2) {
                val x = Random.nextInt(-2, 3)
                val z = Random.nextInt(-2, 3)
                val y = (0..4).first { y -> Triple(x, y, z) !in this }
                if (y < 3) put(Triple(x, y, z), colors.random())
            }
        }
        until = ticks + 140
        active.forEach { g ->
            g.player.inventory.clear()
            paste(plots.getValue(g), true)
            g.player.teleport(plots.getValue(g).clone().add(0.0, 0.0, -3.5).apply { yaw = 0f; pitch = 20f })
        }
        title("<yellow>よく見て覚えろ!", "<gray>ラウンド $round", 0, 60)
    }

    private fun errors(g: Gamer): Int {
        val l = plots.getValue(g)
        var wrong = 0
        for (x in -3..3) for (y in 0..6) for (z in -3..3) {
            val want = pattern[Triple(x, y, z)] ?: Material.AIR
            if (build.get(l.blockX + x, 65 + y, l.blockZ + z) != want) wrong++
        }
        return wrong
    }

    override fun onTick() {
        if (ticks < until && !(building && active.all { errors(it) == 0 })) return
        if (!building) {
            building = true
            until = ticks + maxOf(300, 700 - round * 40)
            active.forEach { g ->
                paste(plots.getValue(g), false)
                pattern.values.groupingBy { it }.eachCount().forEach { (m, n) -> g.player.inventory.addItem(item(m, null, n + 2)) }
            }
            title("<green><bold>再現しろ!", "", 0, 30)
            return
        }
        val result = active.associateWith { errors(it) }
        val worst = result.values.max()
        result.forEach { (g, n) ->
            val percent = maxOf(0, 100 - n * 100 / maxOf(1, pattern.size))
            g.score += percent
            tell("<white>${g.name} <yellow>$percent%")
        }
        if (worst == 0) tell("<gold>全員パーフェクト! 脱落なし")
        else if (started > 1) {
            val out = result.filterValues { it == worst }.keys
            if (out.size < result.size) out.forEach { kill(it, silent = true) } else tell("<yellow>全員同点! 脱落なし")
        }
        if (state == MatchState.PLAYING) show()
    }

    override fun onPlace(g: Gamer, b: Block, e: BlockPlaceEvent) = building && own(g, b)
    override fun onBreak(g: Gamer, b: Block, e: BlockBreakEvent): Boolean {
        if (!building || !own(g, b)) return false
        e.isDropItems = false
        g.player.inventory.addItem(ItemStack(b.type))
        return true
    }

    override fun onSwing(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        // one hit takes a block away
        val b = e.clickedBlock ?: return
        if (!building || !own(g, b)) return
        g.player.inventory.addItem(ItemStack(b.type))
        b.setType(Material.AIR, false)
    }

    override fun onTimeUp() = finish(alive)

    override val showsTotal get() = false
    override fun phase() = Phase(if (building) "再現しろ!" else "見本が消えるまで", until - ticks)
}

/** お絵描き当て: one draws on the wall, the others guess. */
class DrawAndGuess(c: MatchContext) : Match(c) {
    private val words = listOf(
        "ねこ", "いぬ", "いえ", "くるま", "りんご", "さかな", "ゆきだるま", "たいよう", "とけい", "かさ", "はな", "ふね", "クリーパー", "つるはし", "けん",
        "めがね", "ケーキ", "ロケット", "おばけ", "ピザ", "おにぎり", "てれび", "にんじん", "はし", "やま", "きのこ", "ハート", "ほし", "ぼうし", "でんしゃ",
        "かぼちゃ", "へび", "くも", "かぎ", "すいか", "ぎたー", "ラーメン", "キリン", "ペンギン", "サッカー",
    ).shuffled()
    private lateinit var order: List<Gamer>
    private var turn = -1
    private var until = 0
    private var artist: Gamer? = null
    @Volatile
    private var word = ""
    private val solved = LinkedHashSet<Gamer>()

    override fun build() {
        build.fill(-14, 64, -3, 14, 64, 16, Material.SPRUCE_PLANKS)
        build.walls(-15, 64, -4, 15, 69, 17, Material.GLASS)
        build.fill(-13, 65, -4, 13, 80, -4, Material.BLACK_CONCRETE)
        wipe()
    }

    private fun wipe() = build.fill(-12, 66, -3, 12, 79, -3, Material.WHITE_CONCRETE)

    override fun spawn(g: Gamer, index: Int, total: Int) = at(index % 13 - 5.5, 65.0, 13.5 - index / 13, 180f)

    override fun onStart() {
        order = gamers.values.shuffled().let { it + if (it.size <= 4) it else emptyList() }
        next()
    }

    private fun next() {
        if (word.isNotEmpty()) tell("<gray>答えは <yellow><bold>$word</bold></yellow> でした")
        gamers.values.forEach {
            closeAnswer(it)
            it.player.inventory.clear()
        }
        solved.clear()
        do turn++ while (turn < order.size && order[turn].id !in gamers)
        if (turn >= order.size) return finishByScore()
        wipe()
        val g = order[turn]
        artist = g
        word = words[turn % words.size]
        until = ticks + 60 * 20
        gamers.values.forEach { if (it !== g) it.player.inventory.setItem(0, item(AnswerDialog.MATERIAL, AnswerDialog.ITEM)) }
        Dye.entries.filter { it != Dye.WHITE }.take(7).forEachIndexed { i, d -> g.player.inventory.setItem(i, item(d.block("CONCRETE"), "<${d.tag}>${d.label}")) }
        g.player.inventory.setItem(7, item(Material.WHITE_CONCRETE, "<white>消しゴム"))
        g.player.inventory.setItem(8, item(Material.SPONGE, "<yellow>全部消す"))
        tell("<yellow>${g.name}</yellow> <gray>が描きます。分かったら名札を右クリックして答えよう! (${word.length}文字)")
        g.player.showTitle(titleOf("<gold>お題: $word", "<white>右クリックしたまま壁に描こう", 5, 80))
    }

    override fun onTick() {
        if (ticks >= until || artist?.id !in gamers) return next()
    }

    override fun onUse(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) {
        if (item?.type == AnswerDialog.MATERIAL && g !== artist && g !in solved) askFor(g, turn, "何の絵?", mm("<white>${word.length}文字<newline><gray>ひらがなでもカタカナでも正解です"))
        else draw(g, item)
    }

    override fun onSwing(g: Gamer, item: ItemStack?, e: PlayerInteractEvent) = draw(g, item)

    private fun draw(g: Gamer, item: ItemStack?) {
        if (g !== artist || item == null) return
        if (item.type == Material.SPONGE) return wipe()
        val b = g.player.getTargetBlockExact(40) ?: return
        if (b.z != -3 || b.y !in 66..79 || b.x !in -12..12) return
        b.setType(item.type, false)
    }

    override fun onAnswer(g: Gamer, question: Int, text: String) {
        // closed after a miss as well: the picture is behind it
        closeAnswer(g)
        if (question != turn || g === artist || g in solved) return
        if (!kana(text).contains(kana(word))) {
            g.player.playSound(g.player.location, Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.7f)
            g.player.sendMessage(mm("<red>違います: ").append(Component.text(text)))
            return
        }
        solved += g
        g.player.inventory.clear()
        g.point(maxOf(1, 4 - solved.size), "正解!")
        artist?.let { it.score += 1 }
        tell("<green>${g.name} が正解!")
        if (solved.size >= gamers.size - 1) until = ticks
    }

    /** Neither the artist nor those who know may tell. */
    override fun onChat(p: Player, text: String, e: AsyncChatEvent) {
        val w = word
        if (w.isEmpty() || !kana(text).contains(kana(w))) return
        e.isCancelled = true
        p.sendActionBar(mm("<red>答えはチャットではなく、名札を右クリックして入力してください"))
    }

    /** Katakana and hiragana count as the same. */
    private fun kana(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC).trim().lowercase().map { if (it in 'ァ'..'ヶ') it - 0x60 else it }.joinToString("")

    override fun onFall(g: Gamer) {
        g.player.teleport(spawn(g, 0, 1))
    }

    override fun sidebar(g: Gamer) = listOf("<gray>描く人 <yellow>${artist?.name ?: "-"}") + ranking()

    override val showsTotal get() = false
    override fun phase() = Phase("${artist?.name ?: "-"} の絵は? <gray>(${word.length}文字)</gray>", until - ticks)
}

/** 記憶の道: a path is shown once; walk it from memory or start over. */
class MemoryPath(c: MatchContext) : Match(c) {
    private val path = ArrayList<Pair<Int, Int>>()
    private val at = HashMap<Gamer, Int>()
    private var showing = true
    private var until = 0
    private var round = 0
    private val width = 3

    override fun build() {
        build.fill(-5, 64, -5, 5, 64, -1, Material.QUARTZ_BLOCK)
        build.fill(-5, 64, 21, 5, 64, 25, Material.GOLD_BLOCK)
        field(false)
    }

    private fun field(show: Boolean) = build.fill(-width, 64, 0, width, 64, 20) { x, _, z -> if (show && (x to z) in path) Material.LIME_CONCRETE else Material.GRAY_CONCRETE }

    override fun spawn(g: Gamer, index: Int, total: Int) = start(index)
    private fun start(index: Int) = at(index % 9 - 3.5, 65.0, -2.5)

    override fun onStart() = show()

    private fun show() {
        round++
        showing = true
        path.clear()
        var x = Random.nextInt(-width, width + 1)
        for (z in 0..20) {
            path += x to z
            if (z % 2 == 1) repeat(Random.nextInt(0, 3)) {
                val nx = (x + (if (Random.nextBoolean()) 1 else -1)).coerceIn(-width, width)
                if (nx to z !in path) path += nx to z
                x = nx
            }
        }
        at.clear()
        field(true)
        until = ticks + maxOf(40, 120 - round * 12)
        active.forEachIndexed { i, g -> g.player.teleport(start(i)) }
        title("<yellow>道を覚えろ!", "<gray>ラウンド $round", 0, 40)
    }

    override fun onTick() {
        if (showing) {
            if (ticks >= until) {
                showing = false
                field(false)
                until = ticks + 25 * 20
                title("<green>渡れ!", "", 0, 20)
            }
            return
        }
        val arrived = active.filter { (at[it] ?: 0) == 1 }
        if (ticks < until && arrived.size < active.size) return
        if (arrived.isEmpty()) tell("<yellow>誰も渡れなかった! やり直し")
        else active.filter { it !in arrived }.forEach { kill(it, silent = true) }
        if (state == MatchState.PLAYING) {
            arrived.filter { it.alive }.forEach { it.score++ }
            show()
        }
    }

    override fun onMove(g: Gamer, from: Location, to: Location) {
        if (at[g] == 1) return
        if (to.blockZ > 20) {
            at[g] = 1
            tell("<green>${g.name} が渡りきった!")
            return
        }
        if (to.blockZ < 0) return
        if (!showing && to.blockX to to.blockZ in path) return
        g.player.playSound(to, Sound.BLOCK_GLASS_BREAK, 1f, 0.8f)
        g.player.teleport(start(Random.nextInt(9)))
        if (!showing) g.player.sendActionBar(mm("<red>違う! 最初から"))
    }

    override fun onFall(g: Gamer) {
        g.player.teleport(start(0))
    }

    override fun sidebar(g: Gamer) = listOf("<gray>ラウンド <white>$round")

    override fun phase() = Phase(if (showing) "道が消えるまで" else "渡りきるまで", until - ticks)
}
