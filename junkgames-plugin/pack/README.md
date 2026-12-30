# JunkPack

全プラグインの見た目を1つのリソースパックにまとめて配ります。組み立ては [Packed](https://github.com/AzisabaNetwork/Packed) です。

- JunkGamesCore に `depend` しているプラグインの jar の `assets/` は、置くだけで入ります。登録はいりません。
- ModelEngine、BetterModel、MythicMobs が作ったパックも、あれば取り込みます（`include-zips`）。
- 断っても遊べます。ゲーム側は `JunkGamesSdk.get().hasResourcePack(player)` を見て、持っていない人には普通のブロックを見せてください。

## 配るには

外から `port`（8085）につながる URL を、環境変数 `JUNKPACK_PUBLIC_URL` か `config.yml` の `public-url` に書きます。空の間は何も配りません。
素材を変えたら `/junkpack reload` か再起動で反映されます。中身が同じなら、プレイヤーがダウンロードし直すことはありません。

## 有料の素材について

このリポジトリも、ここから作られるイメージも公開されています。購入したモデルや有料プラグインの jar は入れずに、サーバーの `plugins/` に直接置いてください。ModelEngine などのパックとして取り込まれます。
