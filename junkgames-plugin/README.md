# junkgames-plugin

JunkGames で使う個別のプラグインはここに置きます。プラグインごとにリポジトリを作らず、ディレクトリを足していく形です。

| ディレクトリ | プラグイン名 | 中身 |
|---|---|---|
| [`sample/`](sample) | JunkGamesSample | ブロックを追加するプラグインのひな形 |
| [`sdk-sample/`](sdk-sample) | JunkGamesSdkSample | SDK でゲームを作るときのひな形 |
| [`arcade/`](arcade) | JunkArcade | ミニゲーム詰め合わせ（83 個） |
| [`junk-survival/`](junk-survival) | JunkSurvival | めちゃくちゃサバイバル |
| [`parkour/`](parkour) | Parkour | アスレチック |
| [`pack/`](pack) | JunkPack | 全プラグインの `assets/` を1つのリソースパックにして配る |
| [`quick-menu/`](quick-menu) | JunkGamesQuickMenu | G キーと ESC メニューから遊べるようにする |
| [`random-sound/`](random-sound) | RandomSound | ランダムに音が鳴る（リズムワールド） |

JunkArcade、JunkSurvival、Parkour、RandomSound は SDK のゲームなので、`/jg` の選択画面に出てきます。

ワールドやコースは、どのプラグインも起動時に自動で用意します。運営が事前に作るものはありません。

## プラグインを追加する

1試合ずつ区切って遊ぶミニゲームなら、新しいプラグインを作らずに [`arcade/` に足す](arcade/README.md#ゲームを追加する)のが簡単です。

それ以外のゲームを作るなら `sdk-sample/`、ブロックを足すだけなら `sample/` をコピーして、名前を変えます（例: `junkgames-plugin/my-game/`）。`build.gradle.kts` があるディレクトリは自動でビルド対象になるので、`settings.gradle.kts` を触る必要はありません。

コピーしたら、`build.gradle.kts` の `version` と `archiveBaseName`、`plugin.yml` の `name` と `main`、パッケージ名（`net.azisaba.jg.plugin.<名前>`）を書き換えてください。

ビルドはこうします。

```bash
./gradlew :junkgames-plugin:my-game:build
```

jar は `junkgames-plugin/my-game/build/libs/` にできます。全プラグインの jar をまとめて `build/plugins/` に集めたいときは `./gradlew :junkgames-plugin:pluginJars` です。

## 守ってほしいこと

- `plugin.yml` には `depend: [JunkGamesCore]` を書いてください（`quick-menu` だけは起動の仕組みの都合で例外です）。Kotlin の標準ライブラリと `junkgames-api` は JunkGamesCore に入っているものを使います。自分の jar に Kotlin を入れてしまうと、API の関数型が別のクラス扱いになって動きません。
- コマンドと権限は `plugin.yml` に書いて、`getCommand("...")!!.setExecutor(...)` でつなぎます。Brigadier の `registerCommand` だけで登録するのはやめてください。
- ブロックを足すときは `BlockBuilder` に `.owner(name)` を付けます。こうしておくと、プラグインが無効になったときにブロックも外れます。
- 追加したブロックを使うゲームを同梱するなら、そのゲームの `requires.addons` にプラグイン名を書きます。
- `testImplementation(project(":junkgames-core"))` を足すと、サーバーなしでゲームのコンパイルまでテストできます。`sample/src/test` が例です。
