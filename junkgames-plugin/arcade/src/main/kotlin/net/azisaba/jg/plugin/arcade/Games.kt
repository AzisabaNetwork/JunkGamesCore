package net.azisaba.jg.plugin.arcade

import net.azisaba.jg.plugin.arcade.games.*
import org.bukkit.Material

private const val AD = "広告のアレ"
private const val SURVIVAL = "サバイバル"
private const val PVP = "PvP"
private const val ACTION = "アクション"
private const val RACE = "レース"
private const val ROLE = "鬼ごっこ・役職"
private const val BRAIN = "頭脳・建築"
private const val PARTY = "パーティー"

/** Every game of the pack, in the order of the selection screen. */
val GAMES: List<GameSpec> = listOf(
    GameSpec("crowdrun", "仲間を増やせ!", Material.PLAYER_HEAD, AD, 1, 8, 180, "左右のゲートを選んで仲間を増やす、広告のアレ", "自分の人数だけ自分に見えない", "数字は撃つと増える") { CrowdRun(it) } best Record.points("人", live = false),
    GameSpec("pinpull", "ピン抜き", Material.TRIPWIRE_HOOK, AD, 1, 8, 400, "広告でよく見る、王様を助けるアレ", "ピンを抜く順番を考えて金を届けろ") { PinPull(it) } best Record.time(),
    GameSpec("holecity", "街を飲み込む穴", Material.BLACK_CONCRETE, AD, 1, 10, 120, "広告でよく見る、穴が街を食べるアレ", "食べるほど大きくなり、小さい穴も飲み込める") { HoleCity(it) } best Record.points("ブロック"),
    GameSpec("numbertower", "数字の塔", Material.RED_TERRACOTTA, AD, 1, 8, 420, "自分より小さい数字を倒すと足し算で強くなる", "下から順に、全部の部屋を片付けろ") { NumberTower(it) } best Record.time(),
    GameSpec("watersort", "水の色分け", Material.POTION, AD, 1, 8, 600, "試験管の水を移して色をそろえろ", "スニークで最初からやり直し") { WaterSort(it) } best Record.time(),
    GameSpec("parkingjam", "駐車場脱出", Material.MINECART, AD, 1, 8, 420, "前が空いている車から順に出発させろ", "ふさがっている車を押すと1秒動けない") { ParkingJam(it) } best Record.time(),
    GameSpec("tripletiles", "3つ消し", Material.MELON, AD, 1, 8, 480, "同じ絵を3つ集めて消せ", "トレイが7つ埋まったら失敗") { TripleTiles(it) } best Record.time(),
    GameSpec("merge2048", "2048", Material.YELLOW_CONCRETE, AD, 1, 8, 150, "同じ数字をくっつけて大きくしろ", "盤の上下左右を見てクリックで寄せる") { Merge2048(it) } best Record.points("点"),
    GameSpec("cookies", "クッキー工場", Material.COOKIE, AD, 1, 8, 150, "連打して稼いで設備を買ってまた稼ぐ", "金色のクッキーを見逃すな") { CookieFactory(it) } best Record.points("枚"),
    GameSpec("powerwash", "高圧洗浄", Material.PRISMARINE_SHARD, AD, 1, 8, 90, "見るだけで泥が落ちる", "一番たくさんきれいにした人の勝ち") { PowerWash(it) } best Record.points("マス"),
    GameSpec("stacktower", "積み上げタワー", Material.BRICK, AD, 1, 8, 120, "ぴったり重なる瞬間にクリック", "はみ出した分は切り落とされる") { StackTower(it) } best Record.points("段"),
    GameSpec("helix", "ヘリックスジャンプ", Material.SLIME_BALL, AD, 1, 16, 180, "すき間から下へ下へ", "赤い床を踏むと2階上に戻される") { HelixDrop(it) } best Record.time(),
    GameSpec("bridgerace", "橋づくり競走", Material.LADDER, AD, 1, 8, 300, "自分の色のブロックを拾って階段を作れ", "一番上まで登った人の勝ち") { BridgeRace(it) } best Record.time(),
    GameSpec("fishtank", "数字の魚", Material.TROPICAL_FISH, AD, 1, 12, 150, "自分より小さい数字の魚を食べて大きくなれ", "大きい魚からは逃げろ") { FishTank(it) } best Record.points("点"),
    GameSpec("oddoneout", "間違い探し", Material.SPYGLASS, AD, 1, 8, 240, "1つだけ違うブロックを探せ", "99%の人が解けない…かもしれない") { OddOneOut(it) } best Record.time(),

    GameSpec("chestsurvival", "チェストサバイバル", Material.CHEST, SURVIVAL, 2, 24, 600, "島を走り回ってチェストから装備を集めろ", "倒された人は墓になり、持ち物を漁れる", "ボーダーが縮む前に最後の1人になれ") { SurvivalGames(it) },
    GameSpec("skywars", "スカイウォーズ", Material.ENDER_PEARL, SURVIVAL, 2, 12, 480, "空の島から橋を架けて最後の1人になれ", "中央の島には良いチェストがある") { SkyWars(it) },
    GameSpec("bedwars", "ベッドウォーズ", Material.RED_BED, SURVIVAL, 2, 16, 1200, "ベッドがある限り何度でも復活できる", "資源を集めて買い物し、敵のベッドを壊せ") { BedWars(it) },
    GameSpec("thewalls", "ザ・ウォールズ", Material.RED_STAINED_GLASS, SURVIVAL, 2, 16, 600, "壁の内側で掘って装備を作れ", "壁が消えたら4チームで決戦") { TheWalls(it) },
    GameSpec("luckyblocks", "ラッキーブロック大戦", Material.SPONGE, SURVIVAL, 2, 12, 360, "黄色いブロックから何かが出る", "当たりもハズレも運次第、最後の1人になれ") { LuckyBlocks(it) },
    GameSpec("zombiewaves", "ゾンビサバイバル", Material.ZOMBIE_HEAD, SURVIVAL, 1, 8, 900, "全員で協力してゾンビの群れを生き延びろ", "ウェーブを越えるたびに装備が強くなる") { ZombieWaves(it) } best Record(Record.Source.GAME) { "${it}ウェーブ" },

    GameSpec("kitbrawl", "キット乱闘", Material.IRON_CHESTPLATE, PVP, 2, 16, 240, "復活するたびにランダムなキットで大乱闘") { KitBrawl(it) },
    GameSpec("quiver", "ワンショットアーチャー", Material.ARROW, PVP, 2, 16, 300, "矢は1本、当たれば一撃", "倒すと矢が1本戻ってくる") { OneInTheQuiver(it) },
    GameSpec("quake", "レールガン", Material.DIAMOND_HOE, PVP, 2, 16, 300, "右クリックで一撃必殺のビーム", "先に25キルした人の勝ち") { Quake(it) },
    GameSpec("gungame", "ガンゲーム", Material.CARROT, PVP, 2, 16, 420, "倒すたびに武器が変わる", "最後の武器はニンジン") { GunGame(it) },
    GameSpec("paintball", "ペイントボール", Material.SNOWBALL, PVP, 2, 20, 300, "ペイント銃で撃ち合うチーム戦", "先に40ヒットしたチームの勝ち") { Paintball(it) },
    GameSpec("bridge", "ザ・ブリッジ", Material.RED_TERRACOTTA, PVP, 2, 8, 600, "1本の橋を渡って敵のゴールに飛び込め", "先に5点取ったチームの勝ち") { TheBridge(it) },
    GameSpec("flag", "旗取り合戦", Material.RED_BANNER, PVP, 2, 20, 480, "敵の旗を自分の陣地に持ち帰れ", "先に3回持ち帰ったチームの勝ち") { CaptureTheFlag(it) },
    GameSpec("turfwars", "陣取り弓合戦", Material.BOW, PVP, 2, 20, 420, "弓で敵を倒すと陣地が広がる", "羊毛で壁を作れる") { TurfWars(it) },
    GameSpec("hill", "キングオブザヒル", Material.GOLD_BLOCK, PVP, 2, 16, 300, "金ブロックの丘を1人で占拠した秒数を競う") { KingOfTheHill(it) },
    GameSpec("titan", "巨人狩り", Material.BONE, PVP, 2, 16, 240, "1人だけ巨人になる", "巨人は全員を踏みつぶせ、小人は弓で倒せ") { TitanHunt(it) },
    GameSpec("soccer", "サッカー", Material.SLIME_BLOCK, PVP, 2, 12, 300, "走って押すかクリックで蹴る", "先に5点取ったチームの勝ち") { Soccer(it) },
    GameSpec("dodgeball", "ドッジボール", Material.EGG, PVP, 2, 16, 240, "当てられたらアウト", "スニークでキャッチすると投げた人がアウト") { Dodgeball(it) },
    GameSpec("sumo", "すもう", Material.SALMON, PVP, 2, 12, 180, "シャケで押し出せ! 土俵はだんだん狭くなる") { Sumo(it) },
    GameSpec("snowsmash", "雪玉スマッシュ", Material.PACKED_ICE, PVP, 2, 8, 300, "殴られるほど吹っ飛びやすくなる", "残機3、落ちたら1つ減る") { SnowSmash(it) },

    GameSpec("spleef", "スプリーフ", Material.DIAMOND_SHOVEL, ACTION, 2, 16, 240, "足元の雪を壊して相手を落とせ") { Spleef(it) },
    GameSpec("bowspleef", "弓スプリーフ", Material.TNT, ACTION, 2, 16, 240, "矢で床を壊して相手を落とせ", "羽根で空中ジャンプ") { BowSpleef(it) },
    GameSpec("blockparty", "ブロックパーティー", Material.MAGENTA_CONCRETE, ACTION, 1, 24, 300, "言われた色の床に乗れ!", "ほかの色の床は消える") { BlockParty(it) } best Record.survival(),
    GameSpec("anvilrain", "金床注意報", Material.ANVIL, ACTION, 1, 16, 180, "空から降ってくる金床をよけ続けろ") { AnvilRain(it) } best Record.survival(),
    GameSpec("lavarising", "溶岩上昇中", Material.LAVA_BUCKET, ACTION, 2, 16, 300, "下から溶岩が迫る! 上へ登れ", "棒と雪玉でじゃまできる") { LavaRising(it) },
    GameSpec("holewall", "壁の穴", Material.RED_CONCRETE, ACTION, 1, 16, 240, "迫ってくる壁の穴をくぐり抜けろ") { HoleInTheWall(it) } best Record.survival(),
    GameSpec("jumprope", "大縄跳び", Material.LEAD, ACTION, 1, 16, 180, "回る炎の棒を跳んでよけろ", "どんどん速くなる") { JumpRope(it) } best Record.survival(),
    GameSpec("creeperhouse", "匠の訪問", Material.CREEPER_HEAD, ACTION, 1, 12, 180, "降ってくる匠から逃げろ", "床が全部なくなる前に…") { CreeperHouse(it) } best Record.survival(),
    GameSpec("meteors", "隕石注意報", Material.MAGMA_BLOCK, ACTION, 1, 16, 180, "炎の輪が出た場所に隕石が落ちる", "足場はどんどん穴だらけに") { Meteors(it) } best Record.survival(),
    GameSpec("linetag", "ライン鬼", Material.LIGHT_BLUE_CONCRETE, ACTION, 2, 14, 180, "歩いた跡が線になる。線を踏んだら脱落", "止まっていても脱落") { LineTag(it) },
    GameSpec("paintfloor", "ぬりぬりバトル", Material.PINK_CONCRETE, ACTION, 2, 13, 90, "走って床を自分の色に塗れ", "一番広く塗った人の勝ち") { PaintFloor(it) },

    GameSpec("parkourrace", "アスレチック競走", Material.LEATHER_BOOTS, RACE, 1, 16, 300, "毎回変わるコースを一番に走りきれ", "金ブロックがチェックポイント") { ParkourRace(it) } best Record.time(),
    GameSpec("dropper", "ドロッパー", Material.WATER_BUCKET, RACE, 1, 12, 180, "穴を抜けて下の水に飛び込め") { Dropper(it) } best Record.time(),
    GameSpec("elytrarings", "エリトラレース", Material.ELYTRA, RACE, 1, 16, 240, "リングを順番にくぐり抜けろ") { ElytraRings(it) } best Record.time(),
    GameSpec("boatrace", "氷上ボートレース", Material.OAK_BOAT, RACE, 1, 12, 300, "氷のコースをボートで3周") { BoatRace(it) } best Record.time(),
    GameSpec("redlight", "だるまさんがころんだ", Material.REDSTONE_LAMP, RACE, 2, 24, 240, "赤のあいだに動いたら最初から", "一番に奥までたどり着け") { RedLight(it) } best Record.time(),
    GameSpec("glassbridge", "ガラスの橋", Material.LIGHT_BLUE_STAINED_GLASS, RACE, 2, 20, 240, "2枚のうち1枚は割れるガラス", "前の人をよく見よう") { GlassBridge(it) } best Record.time(),
    GameSpec("minefield", "地雷原", Material.STONE_PRESSURE_PLATE, RACE, 1, 15, 300, "地雷を避けて向こう側へ", "数字は周りの地雷の数") { Minefield(it) } best Record.time(),

    GameSpec("murder", "マーダーミステリー", Material.IRON_SWORD, ROLE, 3, 16, 300, "1人だけ紛れ込んだ殺人鬼を見つけ出せ", "金を10個集めると弓が手に入る") { MurderMystery(it) },
    GameSpec("prophunt", "かくれんぼ", Material.BOOKSHELF, ROLE, 2, 16, 300, "家具に化けて鬼から隠れきれ", "ブロックを見てスニークすると変身") { PropHunt(it) },
    GameSpec("infection", "ゾンビ鬼ごっこ", Material.ROTTEN_FLESH, ROLE, 2, 24, 180, "触られたらゾンビの仲間入り", "最後まで人間でいられるか") { Infection(it) },
    GameSpec("freezetag", "氷鬼", Material.ICE, ROLE, 3, 20, 180, "鬼に触られると凍る", "仲間に触ってもらうと復活") { FreezeTag(it) },
    GameSpec("wordwolf", "ワードウルフ", Material.WOLF_SPAWN_EGG, ROLE, 3, 9, 150, "1人だけ違う言葉を持っている", "話し合って仲間外れを見つけろ") { WordWolf(it) },
    GameSpec("tnttag", "TNT鬼ごっこ", Material.TNT_MINECART, ROLE, 2, 24, 420, "TNTを殴って押し付けろ", "爆発したとき持っていたら脱落") { TntTag(it) },

    GameSpec("buildbattle", "建築バトル", Material.BRICKS, BRAIN, 2, 12, 300, "お題に沿って建築し、みんなで投票") { BuildBattle(it) },
    GameSpec("speedbuilders", "スピードビルダーズ", Material.OAK_PLANKS, BRAIN, 2, 8, 900, "見本を覚えて同じものを建てろ", "一番似ていない人が脱落") { SpeedBuilders(it) },
    GameSpec("drawing", "お絵描き当て", Material.PAINTING, BRAIN, 2, 12, 1200, "絵を見て何かをチャットで当てよう") { DrawAndGuess(it) },
    GameSpec("truefalse", "○×クイズ", Material.KNOWLEDGE_BOOK, BRAIN, 2, 24, 600, "正しいと思う側に立て", "間違えると床が抜ける") { TrueFalse(it) },
    GameSpec("mathquiz", "早押し計算", Material.COMPARATOR, BRAIN, 1, 16, 400, "計算の答えをチャットに一番乗りで") { MathQuiz(it) },
    GameSpec("typing", "早打ちタイピング", Material.WRITABLE_BOOK, BRAIN, 1, 16, 400, "表示された文字をそのまま打ち込め") { TypingRace(it) },
    GameSpec("scramble", "並べ替えクイズ", Material.NAME_TAG, BRAIN, 1, 16, 400, "バラバラの文字を並べ替えて当てろ") { WordScramble(it) },
    GameSpec("animalcount", "動物カウント", Material.PIG_SPAWN_EGG, BRAIN, 1, 16, 400, "通り過ぎる動物の数を数えて答えろ") { AnimalCount(it) },
    GameSpec("memorypath", "記憶の道", Material.FILLED_MAP, BRAIN, 2, 12, 400, "一瞬だけ見える道を覚えて渡れ") { MemoryPath(it) },

    GameSpec("chickenrace", "チキンレース", Material.BLUE_ICE, PARTY, 1, 18, 180, "氷の上を滑って崖のギリギリで止まれ", "落ちたら0点") { ChickenRace(it) },
    GameSpec("pigderby", "ブタ競馬", Material.PORKCHOP, PARTY, 1, 20, 300, "コインを賭けて1着のブタを当てろ", "遅そうなブタほど倍率が高い") { PigDerby(it) } best Record.points("枚", live = false),
    GameSpec("orders", "注文ラッシュ", Material.BARREL, PARTY, 1, 14, 120, "注文の品を集めて納品しまくれ") { OrderRush(it) } best Record.points("件"),
    GameSpec("reflexes", "反射神経", Material.LIME_CONCRETE, PARTY, 1, 18, 240, "緑になった瞬間にクリック", "フェイントに引っかかると減点") { Reflexes(it) } best Record.time(),
    GameSpec("presents", "プレゼント強盗", Material.RED_SHULKER_BOX, PARTY, 2, 14, 180, "プレゼントを集めて拠点に持ち帰れ", "殴ると相手から奪える") { PresentHeist(it) },
    GameSpec("chairs", "椅子取りゲーム", Material.MINECART, PARTY, 2, 16, 400, "音楽が止まったらトロッコに座れ") { MusicalChairs(it) },
    GameSpec("colorrush", "色さがし", Material.LIME_WOOL, PARTY, 2, 16, 300, "言われた色の羊毛に触れろ", "最後の1人は脱落") { ColorRush(it) },
    GameSpec("sheep", "羊毛刈り競争", Material.SHEARS, PARTY, 1, 16, 90, "羊の毛を刈りまくれ", "金や青の羊は高得点、黒は減点") { SheepShearing(it) } best Record.points("点"),
    GameSpec("mole", "もぐらたたき", Material.MACE, PARTY, 1, 12, 90, "穴から出てくるモグラをたたけ", "匠の顔はハズレ") { WhackAMole(it) } best Record.points("点"),
    GameSpec("chicken", "ニワトリキャッチ", Material.CHICKEN_SPAWN_EGG, PARTY, 1, 12, 90, "落ちてくるニワトリを着地前につかまえろ") { ChickenCatch(it) } best Record.points("点"),
    GameSpec("fishing", "釣り大会", Material.FISHING_ROD, PARTY, 1, 16, 150, "釣った魚の合計の重さで勝負") { FishingContest(it) } best Record(Record.Source.SCORE) { "${it / 10.0}kg" },
    GameSpec("orerush", "鉱石ラッシュ", Material.DIAMOND_ORE, PARTY, 1, 16, 120, "掘って掘って掘りまくれ", "深いほど良い鉱石が出る") { OreRush(it) } best Record.points("点"),
    GameSpec("cakegiants", "ケーキ巨人", Material.CAKE, PARTY, 2, 12, 120, "ケーキを食べると巨大化", "殴ると相手をかじれる") { CakeGiants(it) },
    GameSpec("roulette", "ロシアンボタン", Material.STONE_BUTTON, PARTY, 2, 10, 600, "順番にボタンを押せ。1つだけ爆弾") { RussianButtons(it) },
    GameSpec("masher", "連打王", Material.HEAVY_WEIGHTED_PRESSURE_PLATE, PARTY, 1, 16, 20, "左クリックを連打するだけ", "それ以上でもそれ以下でもない") { ButtonMasher(it) } best Record.points("回"),
)
