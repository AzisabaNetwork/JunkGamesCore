# JunkGamesSample

JunkGames 用プラグインのひな形です。新しく作るときはこのディレクトリをコピーしてください。

| ファイル | 中身 |
|---|---|
| `src/main/resources/plugin.yml` | `depend: [JunkGamesCore]` と `/jgsample` コマンド |
| `src/main/kotlin/.../SamplePlugin.kt` | ブロックの追加（`sample.lightning` と `sample.random_color`）、コマンド、同梱ゲームのコピー |
| `src/main/resources/games/sample_storm.jgame.json` | 追加したブロックを使うゲーム「サンダーストーム」 |
| `src/main/resources/maps/sample_plaza.jmap.json` | サンダーストーム用のマップ |
| `src/test/kotlin/.../SampleGameTest.kt` | サンダーストームがコンパイルできるかのテスト |

起動するとゲームとマップを JunkGamesCore の `games/` と `maps/` にコピーします。すでにファイルがあれば上書きしません。上書きしたいときは `/jgsample install` を使ってください。

2人以上いれば `/play sample_storm` で遊べます。
