package net.azisaba.jg.plugin.parkour

import org.bukkit.Bukkit
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player

/**
 * Admin commands (`/parkour`, `/parkouredit`, `/parkourregion`, `/parkoursetting`,
 * `/checkarea`, `/coin`) and `/relayout`. Declared in plugin.yml. Course names can be written with `&`
 * color codes or without codes at all. Check area numbers are 1-based.
 */
class Commands(private val game: ParkourGame) : TabExecutor {
    private val courses get() = game.courses

    fun register() {
        listOf("parkour", "parkouredit", "parkourregion", "parkoursetting", "checkarea", "coin", "relayout").forEach {
            game.getCommand(it)!!.apply {
                setExecutor(this@Commands)
                tabCompleter = this@Commands
            }
        }
    }

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        when (command.name.lowercase()) {
            "parkour" -> parkour(sender, args)
            "parkouredit" -> edit(sender, args)
            "parkourregion" -> region(sender, args)
            "parkoursetting" -> setting(sender, args)
            "checkarea" -> checkArea(sender, args)
            "coin" -> coin(sender, args)
            "relayout" -> relayout(sender)
        }
        return true
    }

    private fun courseOrWarn(sender: CommandSender, name: String?): Course? {
        if (name == null) return null.also { sender.warn("コース名を指定して下さい。") }
        return courses.find(name) ?: null.also { sender.warn("${translateAmpersand(name)}§r§cは存在しません。") }
    }

    private fun save(course: Course) = runCatching { courses.save(course) }.onFailure { game.logger.warning("${course.name} を保存できませんでした: ${it.message}") }

    // /parkour list | /parkour <course> create|delete|enable|disable|info
    private fun parkour(sender: CommandSender, args: Array<String>) {
        if (args.firstOrNull()?.equals("list", true) == true) {
            courses.all.forEach { sender.sendMessage(legacy("§7: §r${it.name}§r §7@ ${if (it.enabled) "§b有効" else "§7無効"} §8(${it.category.displayName})")) }
            if (courses.all.isEmpty()) sender.info("コースはまだありません。")
            return
        }
        if (args.size < 2) {
            listOf(
                "/parkour list @ コースの一覧を表示します。",
                "/parkour [course] create @ 指定された名前でコースを作成します。名前の先頭には必ず装飾コード(&b など)を置いて下さい。",
                "/parkour [course] delete @ コースを削除します。",
                "/parkour [course] enable @ 有効化し選択画面に表示します。",
                "/parkour [course] disable @ 無効化し選択画面から非表示にします。",
                "/parkour [course] info @ コースの情報を表示します。",
            ).forEach { sender.warn(it) }
            return
        }
        val name = translateAmpersand(args[0])
        when (args[1].lowercase()) {
            "create" -> {
                if (courses[name] != null || courses.find(name) != null) return sender.warn("$name§r§cは既に存在しています。")
                if (!Regex("^(?i)§[0-9a-f]").containsMatchIn(name)) return sender.warn("コース名の先頭には必ず装飾コードを置いて下さい。")
                val course = courses.create(name)
                (sender as? Player)?.let { p ->
                    // start from where the admin stands; set the regions with /parkouredit and /parkourregion
                    val here = p.location
                    val block = BlockRegion.of(here.world.name, here.blockX, here.blockY, here.blockZ, here.blockX, here.blockY, here.blockZ)
                    course.region = block
                    course.spawn = Pos.of(here)
                    course.startLine = course.newRegion(CourseRegion.Kind.START, block)
                    course.finishLine = course.newRegion(CourseRegion.Kind.FINISH, block)
                    save(course)
                }
                sender.info("$name§r§bのデータを新規作成しました。/parkouredit で範囲を選び、/parkourregion で領域・スタートライン・フィニッシュラインを設定してから有効化して下さい。")
            }
            "delete" -> {
                val course = courseOrWarn(sender, args[0]) ?: return
                game.players.forEach { p -> game.users[p].takeIf { it.currentCourse === course }?.let { game.exitCourse(it) } }
                courses.delete(course)
                sender.info("${course.name}§r§bを削除しました。")
            }
            "enable", "disable" -> {
                val course = courseOrWarn(sender, args[0]) ?: return
                val enable = args[1].equals("enable", true)
                val state = if (enable) "有効" else "無効"
                if (course.enabled == enable) return sender.warn("${course.name}§r§cは既に${state}化されています。")
                courses.update(course) { it.enabled = enable }
                save(course)
                sender.info("${course.name}§r§bを${state}化しました。")
            }
            "info" -> {
                val course = courseOrWarn(sender, args[0]) ?: return
                info(sender, course)
            }
            else -> sender.warn("/parkour [course] <create|delete|enable|disable|info>")
        }
    }

    private fun info(sender: CommandSender, c: Course) {
        listOf(
            "§7: §bName §7@ §f${c.name}",
            "§7: §bState §7@ ${if (c.enabled) "§b有効" else "§7無効"}",
            "§7: §bCategory §7@ §f${c.category.displayName}${c.rank?.let { " (rank $it)" } ?: ""}",
            "§7: §bRegion §7@ §f${c.region.describe()}",
            "§7: §bStart Line §7@ §f${c.startLine.region.describe()}",
            "§7: §bFinish Line §7@ §f${c.finishLine.region.describe()}",
            "§7: §bCheck Areas §7@ §f${c.checkAreas.size}",
            "§7: §bSpawn §7@ §f${c.spawn.serialize()}",
            "§7: §bColor §7@ §f${c.borderColor.serialize()}",
            "§7: §bRewards §7@ §f${c.rewards.joinToString(",")}",
            "§7: §bTime Attack §7@ ${if (c.timeAttack) "§b有効" else "§7無効"}",
            "§7: §bDescription §7@ §f${c.description}",
        ).forEach { sender.sendMessage(legacy(it)) }
    }

    // /parkouredit <course> | /parkouredit finish
    private fun edit(sender: CommandSender, args: Array<String>) {
        val p = sender as? Player ?: return sender.warn("プレイヤーのみ実行できます。")
        val arg = args.firstOrNull() ?: return sender.warn("/parkouredit <course> @ 範囲選択ツールを受け取ります / /parkouredit finish @ 範囲選択を終えます")
        if (arg.equals("finish", true)) {
            game.selections.finish(p)
            return sender.info("範囲選択を終えました。")
        }
        val course = courseOrWarn(sender, arg) ?: return
        game.selections.start(p, course)
        sender.info("${course.name}§r§bの範囲選択を始めました。選択ツールでブロックを左クリック・右クリックして角を選んで下さい。")
    }

    // /parkourregion region|startline|finishline
    private fun region(sender: CommandSender, args: Array<String>) {
        val p = sender as? Player ?: return sender.warn("プレイヤーのみ実行できます。")
        val usage = listOf("/parkourregion region @ コースの領域を設定する", "/parkourregion startline @ スタートラインを設定する", "/parkourregion finishline @ フィニッシュラインを設定する")
        val kind = args.firstOrNull()?.lowercase() ?: return usage.forEach { sender.warn(it) }
        val selection = game.selections[p] ?: return sender.warn("/parkouredit で範囲選択をして下さい。")
        val course = courses[selection.courseName] ?: return sender.warn("選択中のコースは存在しません。")
        val box = selection.region() ?: return sender.warn("範囲の両端を選択して下さい。")
        val regionName = when (kind) {
            "region" -> "領域".also { courses.update(course) { it.region = box } }
            "startline" -> "スタートライン".also { courses.update(course) { it.startLine = it.newRegion(CourseRegion.Kind.START, box) } }
            "finishline" -> "フィニッシュライン".also { courses.update(course) { it.finishLine = it.newRegion(CourseRegion.Kind.FINISH, box) } }
            else -> return usage.forEach { sender.warn(it) }
        }
        save(course)
        sender.info("${course.name}§r§bの${regionName}を${box.describe()}に設定しました。")
    }

    /** `[course] <sub> …`: the course can be omitted while selecting a range. */
    private fun target(sender: CommandSender, args: Array<String>, subs: Set<String>): Pair<Course, List<String>>? {
        val selected = (sender as? Player)?.let { game.selections[it] }?.let { courses[it.courseName] }
        if (selected != null && args.firstOrNull()?.lowercase() in subs) return selected to args.toList()
        val course = courseOrWarn(sender, args.firstOrNull()) ?: return null
        return course to args.drop(1)
    }

    // /parkoursetting [course] info|category|description|spawn|color|rewards|timeattack …
    private fun setting(sender: CommandSender, args: Array<String>) {
        val subs = setOf("info", "category", "description", "spawn", "color", "rewards", "timeattack")
        if (args.isEmpty()) {
            listOf(
                "/parkoursetting [course] info @ 情報を表示する",
                "/parkoursetting [course] category [Normal|Segment|Biome|Update|Extend] @ カテゴリーを設定する",
                "/parkoursetting [course] description [text] @ 説明文を設定する（& で装飾できる）",
                "/parkoursetting [course] spawn @ 現在地点をスポーン地点に設定する",
                "/parkoursetting [course] color [R,G,B] @ パーティクル色を設定する",
                "/parkoursetting [course] rewards [first,after] @ 初回・2回目以降の報酬を設定する",
                "/parkoursetting [course] timeattack [true/false] @ タイムアタックを有効にするかどうか設定する",
                "コースの範囲選択中であれば[course]は省略出来る",
            ).forEach { sender.warn(it) }
            return
        }
        val (course, rest) = target(sender, args, subs) ?: return
        val value = rest.drop(1)
        when (rest.firstOrNull()?.lowercase()) {
            "info" -> return info(sender, course)
            "category" -> {
                val category = CourseCategory.parse(value.firstOrNull())
                    ?: return sender.warn("指定されたカテゴリーは不正です。[Normal, Segment, Biome, Update, Extend]から選んで下さい。")
                if (course.rank != null) return sender.warn("Update/Extend で始まる名前のコースのカテゴリーは名前で決まります。")
                if (category == course.category) return sender.warn("既に同じカテゴリーに設定されています。")
                course.category = category
                sender.info("カテゴリーを${category.displayName}に設定しました。")
            }
            "description" -> {
                if (value.isEmpty()) return sender.warn("説明文を入力して下さい。")
                course.description = translateAmpersand(value.joinToString(" "))
                sender.info("${course.name}§r§bの説明文を書き換えました。")
            }
            "spawn" -> {
                val p = sender as? Player ?: return sender.warn("プレイヤーのみ実行できます。")
                course.spawn = Pos.of(p.location)
                sender.info("${course.name}§r§bのスポーン地点を現在地点に書き換えました。")
            }
            "color" -> {
                val rgb = Rgb.parse(value.joinToString("")) ?: return sender.warn("パーティクル色はRGB形式(例: 0,170,255)で指定して下さい。")
                course.borderColor = rgb
                sender.info("${course.name}§r§bのパーティクル色を書き換えました。")
            }
            "rewards" -> {
                val coins = value.joinToString("").split(',').mapNotNull { it.trim().toIntOrNull() }
                if (coins.size != 2 || coins.any { it < 0 }) return sender.warn("/parkoursetting [course] rewards [first,after]")
                course.rewards = coins.toIntArray()
                sender.info("${course.name}§r§bの報酬を書き換えました。")
            }
            "timeattack" -> {
                val enable = value.firstOrNull()?.lowercase()?.toBooleanStrictOrNull() ?: return sender.warn("/parkoursetting [course] timeattack [true/false]")
                val state = if (enable) "有効" else "無効"
                if (enable == course.timeAttack) return sender.warn("${course.name}§r§cのタイムアタックは既に${state}化されています。")
                course.timeAttack = enable
                sender.info("${course.name}§r§bのタイムアタックを${state}にしました。")
            }
            else -> return sender.warn("/parkoursetting [course] <${subs.joinToString("|")}>")
        }
        save(course)
    }

    // /checkarea [course] add [major] | set major minor | insert major | remove major minor | clear major | list
    private fun checkArea(sender: CommandSender, args: Array<String>) {
        val subs = setOf("add", "set", "insert", "remove", "clear", "list")
        if (args.isEmpty()) {
            listOf(
                "/checkarea add @ CAを追加する",
                "/checkarea add [major] @ 指定メジャーCA番号にCAを追加する",
                "/checkarea set [major] [minor] @ 指定メジャーCA番号、マイナーCA番号のCAを書き換える",
                "/checkarea insert [major] @ 指定メジャーCA番号にCAを挿入する",
                "/checkarea [course] remove [major] [minor] @ 指定メジャーCA番号、マイナーCA番号のCAを削除する",
                "/checkarea [course] clear [major] @ 指定メジャーCA番号のCAを全て削除する",
                "/checkarea [course] list @ CA一覧を表示する",
                "コースの範囲選択中であれば[course]は省略出来る",
            ).forEach { sender.warn(it) }
            return
        }
        val (course, rest) = target(sender, args, subs) ?: return
        val numbers = rest.drop(1).map { it.toIntOrNull()?.minus(1) }
        val areas = course.checkAreas
        fun selectedBox(): BlockRegion? {
            val selection = (sender as? Player)?.let { game.selections[it] }
            if (selection == null || selection.courseName != course.name) return null.also { sender.warn("/parkouredit でこのコースの範囲を選択して下さい。") }
            return selection.region() ?: null.also { sender.warn("範囲の両端を選択して下さい。") }
        }
        fun parseMajor(i: Int, allowNew: Boolean = false): Int? {
            val n = numbers.getOrNull(i)
            val max = if (allowNew) areas.size else areas.size - 1
            if (n == null || n < 0 || n > max) return null.also { sender.warn("指定されたメジャーCA番号は不正です。") }
            return n
        }
        fun parseMinor(major: Int, i: Int): Int? {
            val n = numbers.getOrNull(i)
            if (n == null || n < 0 || n >= areas[major].size) return null.also { sender.warn("指定されたマイナーCA番号は不正です。") }
            return n
        }
        when (rest.firstOrNull()?.lowercase()) {
            "add" -> {
                val box = selectedBox() ?: return
                val major = if (numbers.isEmpty()) areas.size else parseMajor(0, allowNew = true) ?: return
                var minor = 0
                courses.update(course) {
                    if (major == areas.size) areas.add(mutableListOf())
                    areas[major].add(it.newRegion(CourseRegion.Kind.CHECK, box))
                    minor = areas[major].size - 1
                }
                sender.info("${course.name}§r§bにチェックエリア(${major + 1}, ${minor + 1})を追加しました。")
            }
            "set" -> {
                val box = selectedBox() ?: return
                val major = parseMajor(0) ?: return
                val minor = parseMinor(major, 1) ?: return
                courses.update(course) { areas[major][minor] = it.newRegion(CourseRegion.Kind.CHECK, box) }
                sender.info("${course.name}§r§bのチェックエリア(${major + 1}, ${minor + 1})を書き換えました。")
            }
            "insert" -> {
                val box = selectedBox() ?: return
                val major = parseMajor(0, allowNew = true) ?: return
                courses.update(course) { areas.add(major, mutableListOf(it.newRegion(CourseRegion.Kind.CHECK, box))) }
                sender.info("${course.name}§r§bの${major + 1}にチェックエリアを挿入しました。")
            }
            "remove" -> {
                val major = parseMajor(0) ?: return
                val minor = parseMinor(major, 1) ?: return
                courses.update(course) {
                    areas[major].removeAt(minor)
                    if (areas[major].isEmpty()) areas.removeAt(major)
                }
                sender.info("${course.name}§r§bのチェックエリア(${major + 1}, ${minor + 1})を削除しました。")
            }
            "clear" -> {
                val major = parseMajor(0) ?: return
                courses.update(course) { areas.removeAt(major) }
                sender.info("${course.name}§r§bのチェックエリア(${major + 1}, All)を削除しました。")
            }
            "list" -> {
                if (areas.isEmpty()) return sender.info("このコースにチェックエリアは存在しません。")
                areas.forEachIndexed { major, list ->
                    sender.sendMessage(legacy("§7: §b${major + 1}"))
                    list.forEachIndexed { minor, area -> sender.sendMessage(legacy("  §7: §f${minor + 1} §7- §f${area.region.describe()}")) }
                }
                return
            }
            else -> return sender.warn("/checkarea [course] <${subs.joinToString("|")}>")
        }
        save(course)
    }

    // /coin <player> deposit|withdraw|see [coins]
    private fun coin(sender: CommandSender, args: Array<String>) {
        if (args.size < 2) {
            listOf("/coin [player] deposit [coins] @ コインを与えます", "/coin [player] withdraw [coins] @ コインを奪います", "/coin [player] see @ 所有コイン数を表示します").forEach { sender.warn(it) }
            return
        }
        val name = args[0]
        val target = Bukkit.getPlayerExact(name) ?: Bukkit.getOfflinePlayerIfCached(name)
        if (target == null || !game.users.exists(target.uniqueId)) return sender.warn("${name}はParkourで遊んだ事がありません。")
        val user = game.users[target.uniqueId]
        when (args[1].lowercase()) {
            "deposit", "withdraw" -> {
                val coins = args.getOrNull(2)?.toIntOrNull()?.takeIf { it >= 0 } ?: return sender.warn("コイン数を指定して下さい。")
                if (args[1].equals("deposit", true)) {
                    user.deposit(coins)
                    sender.info("${name}に${coins}コインを与えました。")
                } else {
                    user.withdraw(coins)
                    sender.info("${name}から${coins}コインを奪いました。")
                }
                if (target !is Player) game.users.save(user)
            }
            "see" -> sender.info("${name}は${user.coins}コイン持っています。")
            else -> sender.warn("/coin [player] <deposit|withdraw|see> [coins]")
        }
    }

    private fun relayout(sender: CommandSender) {
        val p = sender as? Player ?: return sender.warn("プレイヤーのみ実行できます。")
        if (!game.isPlayer(p)) return sender.warn("ここではこのコマンドを使用することはできません")
        game.hotbar.giveAll(p)
        p.actionBar("§bホットバー上のアイテムを再生成しました", "§bRegenerated items on hotbar")
    }

    override fun onTabComplete(sender: CommandSender, command: Command, label: String, args: Array<String>): List<String> {
        val names = courses.all.map { it.name.replace('§', '&') }
        val result = when (command.name.lowercase()) {
            "parkour" -> when (args.size) {
                1 -> listOf("list") + names
                2 -> listOf("create", "delete", "enable", "disable", "info")
                else -> emptyList()
            }
            "parkouredit" -> if (args.size == 1) listOf("finish") + names else emptyList()
            "parkourregion" -> if (args.size == 1) listOf("region", "startline", "finishline") else emptyList()
            "parkoursetting" -> when (args.size) {
                1 -> names + listOf("info", "category", "description", "spawn", "color", "rewards", "timeattack")
                2 -> listOf("info", "category", "description", "spawn", "color", "rewards", "timeattack")
                3 -> if (args[1].equals("category", true)) CourseCategory.entries.map { it.displayName } else if (args[1].equals("timeattack", true)) listOf("true", "false") else emptyList()
                else -> emptyList()
            }
            "checkarea" -> when (args.size) {
                1 -> names + listOf("add", "set", "insert", "remove", "clear", "list")
                2 -> listOf("add", "set", "insert", "remove", "clear", "list")
                else -> emptyList()
            }
            "coin" -> when (args.size) {
                1 -> Bukkit.getOnlinePlayers().map { it.name }
                2 -> listOf("deposit", "withdraw", "see")
                else -> emptyList()
            }
            else -> emptyList()
        }
        return result.filter { it.startsWith(args.last(), true) }
    }
}
