# パタパタ日付時計 (Android)

添付図を基準にしたAndroidホーム画面用デジタル時計ウィジェットです。英字にはDSEG14 Modern、数字にはDSEG7 Modernを使用します。どちらも公式フォントのLightを65%、Regularを35%の割合で画素合成し、Light寄りの中間ウェイトにしています。数字は一桁ずつ中央からめくれます。

Androidのホーム画面ウィジェットでも安定して表示できるよう、文字を240px高の透過画像として生成してImageViewに配置します。装飾の接点もRemoteViewsがサポートするImageViewで描画し、汎用Viewは使用しません。画像には色を焼き込まず、ライト・ダークモードの文字色を適用します。Uの縦線中央には白い接点を残しています。

西暦は `"yy/MM/dd`、和暦は元号略号と年号を別々に算出し、令和なら `R08/MM/dd` の形式です。曜日は `MON` など英語3文字です。24時間制の時刻と内閣府公式CSVから取得する祝日名を表示します。設定画面で西暦・和暦を切り替えられます。

DSEG14 ModernとDSEG7 ModernのLight・Regularフォントファイルは[公式DSEGプロジェクト](https://github.com/keshikan/DSEG)のv0.46配布物を未改変で`assets/source-fonts/`に同梱しています。フォントはSIL Open Font License 1.1で提供され、ライセンス全文を`DSEG-LICENSE.txt`に収録しています。中間ウェイト画像は`tools/generate_segment_glyphs.py`で再生成できます（Pillowが必要です）。

祝日は内閣府の公式CSV `https://www8.cao.go.jp/chosei/shukujitsu/syukujitsu.csv` を1日1回取得し、Shift_JIS互換のMS932として読み込みます。取得に失敗した場合は最後のキャッシュを保持します。

## 更新と表示

分境界に合わせた正確なWakeupアラームを使用し、再起動・アプリ更新時に再登録します。ホーム画面ウィジェットはRemoteViewsの制約上、動画と同一の3D機械式フリップではなく、各セルの中央縮小・展開による近似アニメーションです。AndroidのDozeや端末メーカー独自の省電力機能が更新時刻に影響する場合があります。

レイアウトの最小寸法は340dp × 100dpです。ホーム画面で追加後、横幅を広げて表示すると数字を読みやすくできます。

## ビルド

GitHub Actionsの`.github/workflows/main.yml`でAPKをビルドします。Android SDK 35とJDK 17を使用します。
