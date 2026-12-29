# JunkGamesCore

[アジ鯖](https://www.azisaba.net) のミニゲームサーバー JunkGames のコアプラグインです。

やっていることは大きく2つあります。

- ロビー、ゲーム選択画面、ゲームごとのワールド分けと、プラグインでゲームを作るための SDK
- Web のブロックエディタで組んだゲームを読み込んで動かすエンジン（コードを書かずにミニゲームを作れるようにするのが目的）

SDK で作ったゲームもブロックで作ったゲームも、同じ選択画面に並びます。

```yaml
Version: 1.0.0-SNAPSHOT
Server: Paper 26.3 / Folia / ChiyoMixin
Language: Kotlin 2.4 (JVM 25)
```

エンジンの設計は「ブロック式ミニゲームエンジン 仕様書 v0.2」に沿っています。文中の §番号はこの仕様書の節番号です。

## モジュール

| モジュール | 中身 | 使い方 |
|---|---|---|
| `junkgames-platform-api` | Provider のインターフェース（§12） | ChiyoMixin などのサーバーフォークが `compileOnly` で使う |
| `junkgames-api` | ゲーム SDK、ブロックの API、IR のモデル | ゲームやアドオンのプラグインが `compileOnly` で使う |
| `junkgames-core` | プラグイン本体（`JunkGamesCore.jar`） | サーバーに入れる |
| `junkgames-plugin/*` | JunkGames 用の個別プラグイン | それぞれの jar をサーバーに入れる。[一覧](junkgames-plugin/README.md) |

パッケージはだいたいこうなっています。

```
net.azisaba.jg
├── JunkGames       JunkGames.getPlugin() などの入口
├── sdk             JunkGame, JunkGameCommand, イベント
├── ui              InventoryUI, CLI
├── user            IUser, Sara
├── util            Typing ほかユーティリティ
├── platform        Provider（world / structure / view / tick / execution）
├── api             IR、型、実行時の値、ブロックの API
└── core
    ├── ir          IR の読み込みと検証
    ├── compile     IR のコンパイル
    ├── runtime     実行（Runner, InstanceRuntime）
    ├── block       ブロックの登録と標準ブロック
    ├── instance    試合の管理
    ├── provider    Provider の選択と Paper 用の実装
    ├── hub         ロビー、選択画面、SDK ゲームの登録
    ├── session     セッション（続けて遊ぶ、投票、得点）
    ├── definition  ゲーム・マップ定義の読み込み
    ├── map         マップ設定ツール
    ├── server      再起動予約、ヘルプ、NG ワード、投票など
    ├── listener    Bukkit のイベントをトリガーに変換
    └── command     コマンド
```

## セッション

`/session`（またはメニューの「セッション」）で、最大8人が続けてゲームを遊び、ポイントを競います。

- 次のゲームは、3つの候補から投票する「投票で選ぶ」か、毎回ランダムの「おまかせルーレット」で決めます。
- 投票中はほかのゲームも提案できます。過半数（`session.proposal-needs: all` なら全員）が賛成すると、そのゲームに決まります。
- 同じゲームを続けるのは、全員が賛成したときだけです。
- ポイントの総量は「人数 × プレイ時間 × 100」で、順位は分け方だけを決めます。20分のゲーム2回と40分のゲーム1回は同じ価値です。

### ゲームを候補に入れる

JunkArcade に足したゲームと、ブロックで作ったゲームは、何もしなくても候補に入ります。
自分のプラグインのゲームは、`SessionGame` を実装します。

```kotlin
class MyGame : JunkGame(), SessionGame {
    override val sessionPlayers = 2..8

    override fun startSession(players: List<Player>, finished: (SessionResult) -> Unit): Boolean {
        // この人たちだけで試合を始める。終わって全員をロビーに戻したら、順位とプレイ時間を渡す
        startMatch(players) { ranking, millis -> finished(SessionResult(ranking, millis)) }
        return true
    }
}
```

点数の計算はコアがするので、ゲーム側で決めるのは順位だけです。

## 進み具合

仕様書のフェーズごとの状況です。

| フェーズ | 内容 | 状況 |
|---|---|---|
| P0 | IR、コンパイラ、ランタイム | 済み。サンプルとして TNT ラン入り |
| P1 | 試合の管理、ロビー、マップツール | 済み |
| P2〜P4 | 定義リポジトリ、Web エディタ、テストプレイ、版管理 | まだ。コア側の受け口だけある |
| P5 | アドオン API | 済み（`junkgames-api`） |
| P6 | Provider と Paper 用の実装 | 済み。Multiverse・FAWE・PacketEvents 用の Provider はまだ |
| P7 | ChiyoMixin の Native Provider | `execution` は済み。ほかの能力はまだ |
| P8〜P9 | AI 生成 | まだ |

## 導入

`./gradlew build` を実行すると `junkgames-core/build/libs/` に jar ができます。JDK 25 が必要です。

できた jar を `plugins/` に入れて起動すると、`plugins/JunkGamesCore/` にこういうファイルが作られます。

```
plugins/JunkGamesCore/
├── config.yml          設定
├── providers.yml       Provider の優先順
├── games/              ゲーム定義（*.jgame.json）
├── maps/               マップ定義（*.jmap.json）
├── templates/<map>/    マップのテンプレートワールド
├── schematics/         ストラクチャー（.nbt）
├── schema/             定義ファイルの JSON Schema
├── snapshots/          試合中のプレイヤーの持ち物（落ちたとき用）
├── export/blocks.json  エディタ用のブロック定義
├── logs/errors.log     ゲームの実行時エラー
├── ngwords.yml         プレイヤーごとの NG ワード
└── votes.yml           投票ポイント
```

サンプルの TNT ランはテンプレートなしでも動くので、入れてすぐ `/play tnt_run` で遊べます。

Kotlin の標準ライブラリはこの jar に入っています。`junkgames-plugin/` のプラグインは `depend: [JunkGamesCore]` を書いて、これを使います。


### 本番サーバーの自動更新

`rewrite` に push すると、テストのあとプラグイン一式が `ghcr.io/azisabanetwork/junkgames:26.3` として公開されます（`sample` と `sdk-sample` 以外の全部）。
jg サーバーは起動のたびにこのイメージを取り直して jar を入れ替えるので、反映に必要なのは再起動だけです。

戻したいときは、マニフェストのタグを `26.3-b12` のように番号付きのものに固定して再起動してください。

## コマンド

プレイヤー向けのコマンドです。権限はどれも `junkgames.play`（全員）です。

| コマンド | 説明 |
|---|---|
| `/jg` | メニューを開く（`/junkgames` でも同じ）。[JunkGamesQuickMenu](junkgames-plugin/quick-menu) を入れると G キーでも開ける |
| `/jg <ゲーム> [マップ]` | そのゲームに参加する |
| `/<ゲーム名>` | SDK のゲームに参加する。ゲームの登録時に自動で作られる |
| `/play [ゲーム] [マップ]` | ブロック製のゲームに参加する。引数なしだと一覧 |
| `/party [プレイヤー]` | パーティーのメニューを開く / 招待する。`/party leave` で抜ける |
| `/leave` | 試合や待ち列から抜ける。SDK のゲームではロビーに戻る |
| `/help [項目]` | ヘルプを見る |
| `/wiki` | Wiki のリンクを見る |
| `/vote` | 投票サイトと自分の投票ポイントを見る |
| `/ngword <add/remove/clear/list> [ワード]` | 自分用の NG ワードを設定する |
| `/restartextend` | 自動で予約された再起動を延ばす投票をする |

管理用のコマンドです。

| コマンド | 権限 | 説明 |
|---|---|---|
| `/jgadmin list` | `junkgames.admin` | ゲーム定義の一覧 |
| `/jgadmin info <ゲーム>` | `junkgames.admin` | ゲーム定義の詳細 |
| `/jgadmin validate <ゲーム>` | `junkgames.admin` | ゲーム定義を検証し直す |
| `/jgadmin instances` | `junkgames.admin` | 開催中の試合の一覧 |
| `/jgadmin start <id>` / `stop <id>` | `junkgames.admin` | 試合を強制的に始める / 終わらせる |
| `/jgadmin debug <id>` | `junkgames.admin` | 試合のエラーを見る |
| `/jgadmin reload` | `junkgames.admin` | 設定と定義を読み込み直す |
| `/jgadmin export-blocks` | `junkgames.admin` | エディタ用のブロック定義を書き出す |
| `/jgadmin providers` | `junkgames.admin` | 使われている Provider を見る |
| `/jgadmin errors` | `junkgames.admin` | 最近のエラーを見る |
| `/jgmap edit <マップ>` | `junkgames.map` | マップの編集を始める |
| `/jgmap point add <名前>` / `point clear <名前>` | `junkgames.map` | 今いる場所を地点として登録 / 削除 |
| `/jgmap region add <名前>` / `region clear <名前>` | `junkgames.map` | ワンドで選んだ範囲を領域として登録 / 削除 |
| `/jgmap game add <ゲーム>` | `junkgames.map` | このマップで遊べるゲームを追加 |
| `/jgmap info` / `save` / `exit` | `junkgames.map` | 足りない設定の確認 / 保存 / 編集をやめる |
| `/schedulerestart <分>` | `junkgames.restart` | 再起動を予約する。秒で指定するときは `90s` のように書く |
| `/schedulerestart cancel` / `status` | `junkgames.restart` | 予約の取り消し / 残り時間 |
| `/debugvote <プレイヤー> [サイト名]` | `junkgames.vote.debug` | 投票が届いたときの動きを試す |

## ロビーとメニュー

どれも準備はいりません。

### メニュー

`/jg` や G キーで開きます。カテゴリー、検索（ひらがなとカタカナは区別しません）、ゲームの説明、自己ベスト、ランキングが見られます。参加者を募集中のゲームはいちばん上に出ます。

昔のチェスト画面がいいときは、`config.yml` の `menu` を `chest` にしてください。

### 遊び方の説明

はじめて入ったゲームでは、遊び方が1場面ずつ表示されます。「← 前へ」「次へ →」でめくり、いつでもスキップできます。2回目からは出ません。見返したいときは、メニューのゲームのページから開けます。

自動で出したくないときは、`config.yml` の `guide-on-first-join` を `false` にしてください。

### 広場

ロビーのワールドが空なら、広場を自動で作ります。

- カテゴリーごとに案内役が立っていて、クリックするとゲームを選べます。画面上のロケーターバーに、それぞれの方角が色で出ます。
- 表彰台には、ランキングの1位から3位の人が本人の姿で立ちます。12秒ごとに別のランキングに変わります。
- 広場ではダメージを受けず、ブロックは壊せません（クリエイティブなら可）。落ちるとスポーンに戻ります。

**すでに何か建っているロビーには、何も置きません。** 広場がいらないときは `lobby.plaza` を `never` にしてください。

### パーティー

招待した人は、リーダーがゲームに入ると一緒に移動します。ほかのゲームで遊んでいる最中の人は、そのまま残ります。

### ESC メニューのリンク

`links.wiki` と `vote.sites` の URL が、ESC メニューの「サーバーリンク」に出ます。

## サーバー運用まわり

### 再起動の予約

`/schedulerestart 10` で10分後に再起動します。残り時間は区切りのいいタイミングで全体に流れます。再起動の2分前（`server.restart.whitelist-before-seconds`）からはホワイトリストがかかって入れなくなり、時間になると全員をキックしてサーバーを止めます。試合中だった人の持ち物は、普通に抜けたときと同じように戻ります。

### GC の監視

フル GC が短い間隔で何度も起きたら、メモリが足りていないとみなして再起動を予約します。プレイヤーはチャットのメッセージをクリックすると延長に投票でき、5人集まると延びます。最初はオフなので、使うときは `server.restart.gc-watchdog.enabled` を `true` にしてください。

### そのほか

- 起動してから10秒間は、ほかのプラグインの準備が終わっていないことがあるので接続を断ります。
- ゲームモードが変わったときはコンソールにログを出します。
- インベントリを閉じたときにインベントリを送り直します。キャンセルしたクリックのアイテムが手元に残って見える問題への対策です。

### ヘルプと Wiki

`/help` と `/wiki` で出す内容は `config.yml` の `help` と `links.wiki` に書きます。書式は MiniMessage です。`/help` だけ打ったときは `help.menu` が出ます。

### NG ワード

`/ngword add <ワード>` で登録した言葉は、その人に見えるチャットの中だけ `*` に置き換わります。ほかの人のチャットには影響しません。

### 投票

`/vote` で投票サイトのリンクを出します。NuVotifier が入っていれば投票を受け取って全体にお知らせし、報酬を渡します。オフラインのときに投票した分は、次にログインしたときに受け取れます。

報酬は `vote.rewards` に書きます。今は仮で、投票ポイント +1、花火、お礼のメッセージだけです。`type: command` を足せばコンソールでコマンドを実行できます。

## SDK でゲームを作る

JunkGames 0.x の SDK とパッケージ名・クラス名・メソッド名を揃えてあるので、0.x 向けに Java で書いたゲームはほぼそのままビルドできます。`plugin.yml` で `provides: [JunkGames]` を宣言しているため、`depend: [JunkGames]` のままでも動きます。

```kotlin
class Example : JunkGame() {
    override val displayName = Component.text("Example", NamedTextColor.GREEN)
    override val favicon = Material.DIAMOND
    override val category = "PvP"
    override val lore = listOf(Component.text("説明", NamedTextColor.GRAY))
    override val priority = 10

    // 選択画面で選ばれたときや /Example を打ったときに呼ばれる
    override fun onJunkGameCommand(player: Player) { player.teleportAsync(...) }

    override fun onEnable() {
        addWorld("example")
        addListener(ExampleListener())
    }
}
```

- `addWorld` で指定したワールドにいるプレイヤーが、そのゲームの参加者になります。後から読み込まれたワールドも対象です。
- ゲームを登録すると `/<ゲーム名>` のコマンドが自動で作られます。これだけは `plugin.yml` に書かなくていいコマンドです。
- `JunkGameCommand` を継承したコマンドは、そのゲームの中でしか使えません。
- チャットは、試合中ならその試合の中だけ、SDK のゲームならそのゲームのワールドの中だけ、それ以外は同じワールドの中だけに届きます。
- `/leave` を打たれるとロビーに戻します。自分で後始末をしたいときは `onJunkGameLeave` を上書きして `true` を返します。
- 遊び方の説明は `guide` に `GuidePage`（アイコン、見出し、本文）を4〜5枚返すだけで、初回に自動で出ます。
- 待機中の人数を `waitingPlayers`、参加前に見せたい一言（自己ベストなど）を `about` で返すと、メニューに出ます。
- `JunkGamesSdk.get().addLeaderboard(...)` でランキングを足すと、メニューとロビーの表彰台に出ます。`id` をゲーム名と同じにすると、そのゲームのページからも開けます。
- `Typing` で入力を待っているプレイヤーの発言はチャットに流れず、`onTyped` に渡されます。

もっと細かい例は [`sdk-sample`](junkgames-plugin/sdk-sample) と [`junk-survival`](junkgames-plugin/junk-survival) を見てください。

### 0.x と動きが違うところ

| 項目 | 0.x | 今 |
|---|---|---|
| プラグイン名 | JunkGames | JunkGamesCore（JunkGames としても依存できる） |
| ゲームへの参加 | `/<ゲーム名>` | `/<ゲーム名>` に加えて `/jg <ゲーム名>` |
| 選択画面 | 全部のゲームが同じ枠に重なっていた | ゲームごとに枠が分かれる。ブロック製のゲームも並ぶ |
| ロビーのチャット | 受け取った人の名前で表示されていた | 発言した人の名前で表示 |
| SDK イベント | クラスが完全に一致するハンドラしか呼ばれず、例外は握りつぶされていた | 親クラスのハンドラも呼ばれ、例外はログに出る |
| 同じゲーム内でのワールド移動 | 退出と参加のイベントが出ていた | 出ない |
| `Typing#onTyped` | チャットのスレッドで呼ばれていた | プレイヤーのスレッドで呼ばれる |
| `ResourceUtility.exists` | 常に false だった | ちゃんと判定する |
| `JunkGame.getPlugin()` | 最後に作られたゲームを返していた | 同じだが非推奨 |

## ブロックでゲームを作る

エディタができるまでは、ゲーム定義の JSON を直接書きます。形式は §5 のとおりで、`schema/game.schema.json` で検証できます。

```json
{
  "id": "s_floor",
  "trigger": { "type": "event.player_move_onto_block", "fields": { "filter": "in_region" },
               "inputs": { "region": { "lit": { "regionRef": "floor" } } } },
  "body": [
    { "id": "n_1", "type": "control.wait_ticks", "inputs": { "ticks": { "lit": 8 } } },
    { "id": "n_2", "type": "world.set_block",
      "inputs": { "location": { "type": "event.block_location" },
                  "block": { "lit": { "material": "minecraft:air" } } } }
  ]
}
```

待機、カウントダウン、試合、結果表示、リセットの流れや、チーム分け、持ち物の預かり、チャットとスコアボードの分離はコアがやります。ブロックで書くのはゲームのルールだけです。

ブロック破壊や PvP などの基本ルールは `meta.rules` で決めて、細かいところはスクリプトの `event.cancel` / `event.allow` で上書きします。使えるブロックは `/jgadmin export-blocks` で書き出される `export/blocks.json` に全部載っています。

### 実行のしくみ（§7）

イベントが1回起きるごとに `Runner` を1つ作って実行します。`Runner` はスレッドを持たないコルーチンで、待機ブロックのところで止まって次の tick 以降に続きから動きます。

暴走対策として、1 tick に使えるステップ数に上限があります（Runner ごとに 1,000、試合ごとに 20,000）。200 tick 続けて上限まで使った Runner は止めます。ループは1周ごとに1 tick 待つのが標準です（`meta.loopYield`）。

実行時エラーが起きたときは、その Runner だけを止めてノード ID と一緒にログに残します。1分間に10回を超えたら試合を無効にします。

## アドオンでブロックを足す（§6.3）

アドオンも `junkgames-plugin/` に置きます。ひな形は [`sample`](junkgames-plugin/sample) です。

```kotlin
class MyAddon : JavaPlugin() {
    override fun onEnable() {
        JunkGamesApi.get().blocks.register(this,
            BlockBuilder.stack("myaddon.lightning")
                .category(Category.WORLD)
                .label("%location に雷を落とす", "strike lightning at %location")
                .input("location", ValueType.LOCATION)
                .exec { _, a -> a.location("location")?.let { it.world.strikeLightningEffect(it) } })
    }
}
```

登録したブロックは `export/blocks.json` に自動で入り、読み込み済みのゲームはコンパイルし直されます。ゲームの `requires.addons` に書いたアドオンが入っていないサーバーでは、そのゲームは無効になります。

## Provider と ChiyoMixin（§12）

ワールドの作成やスケジューラなど、サーバーの実装によってやり方が変わる部分は Provider に分けてあります。能力ごとに `providers.yml` の順で、使えるものが1つ選ばれます。何が選ばれたかは `/jgadmin providers` で見られます。

| 能力 | 入っている Provider | メモ |
|---|---|---|
| `execution` | `native`、`folia`、`paper` | `native` は ChiyoMixin 用。試合ごとに別スレッドで動く |
| `world` | `paper` | 26.x のワールドフォルダ構成に対応 |
| `structure` | `paper` | `.nbt` のみ。`.schem` には FAWE か WorldEdit の Provider が要る |
| `view` | `paper` | プレイヤーごとの発光には PacketEvents か Native の Provider が要る |

### ChiyoMixin で動かすとき

設定はいりません。ChiyoMixin の上で起動すると `execution` に `native` が選ばれ、ブロック製ゲームの試合が**ワールドごとのスレッドで並列に**動きます。中身は、ChiyoMixin の `WorldTickScheduler`（tick フックと handoff）を使う Provider です。

SDK で作ったゲーム（JunkArcade や Parkour など）の進行は、ChiyoMixin の上でもメインスレッドで動きます。

`chiyomixin.yml` に次のように書くと、コアのリスナーがイベントロックを待たなくなり、試合が多いときに有利です。書かなくても動きます。

```yaml
thread-safety:
  event-lock-bypass:
    plugins:
      - JunkGamesCore
```

このため、コアのリスナーは複数のワールドのスレッドから同時に呼ばれることがあります。コアに手を入れるときは、共有する状態を並行コレクションに置くか、`runGlobal`（メインスレッド）で変更してください。`Bukkit.isPrimaryThread()` はワールドのスレッドでも `true` になるので、メインスレッドかどうかの判定には使えません。

## 開発

```bash
./gradlew build
```

コアと全プラグインのビルドとテストをします。`junkgames-plugin/` のプラグインの jar だけを `build/plugins/` に集めたいときは、次を実行します。

```bash
./gradlew :junkgames-plugin:pluginJars
```

コマンドは必ず `plugin.yml` に書いてください。Brigadier の `registerCommand` だけで登録するのはなしです。

`junkgames-core/src/test` には、サーバーを立てずに動くコンパイラとランタイムのテストがあります。
