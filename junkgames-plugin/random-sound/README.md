# RandomSound

ランダムに音を鳴らすだけのプラグインです。

- サーバーに入って7秒たつと、ランダムな音が鳴ります。
- リズムワールド（`config.yml` の `rhythm-world`、最初は `RhythmWorld`）で棒を持って左クリックすると、ランダムな音が鳴って、音の名前がアクションバーに出ます。

元は [AzisabaNetwork/RandomSound](https://github.com/AzisabaNetwork/RandomSound)（作者: 46kuri_）です。

## 元のプラグインと違うところ

- 参加時の音を別スレッドのタイマーではなく、プレイヤーのスケジューラで鳴らすようにしました。Folia や ChiyoMixin でも問題なく動きます。
- 感圧板を踏んだときなどにも鳴っていたのを、左クリックのときだけにしました。
- 音の一覧をサウンドのレジストリから取るようにしました。鳴らしたくない音は `config.yml` で外せます。
- ワールド名と待ち時間を `config.yml` で変えられるようにしました。
