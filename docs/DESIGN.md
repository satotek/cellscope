# CellScope 設計メモ

README はアプリの説明にとどめ、実装の判断・落とし穴はここに置く。

## 構成

```
app/src/main/kotlin/dev/satotek/cellscope/
├── CellScopeApp.kt / AppDependencies.kt  プロセス単位の依存生成・共有（手動DI）
├── MainActivity.kt / MainViewModel.kt   権限・画面操作の窓口。計測そのものは engine/ に委譲
├── engine/
│   ├── SamplingEngine.kt                ポーリング・サンプル生成・通信量・Ping・root取得・位置・SIM切替
│   └── HistoryStore.kt                  SIMごと直近60分のメモリキャッシュ（DBへのバッチ書き込み元）
├── data/
│   ├── model/                           CellEntry / NetworkState / Snapshot / HistoryWindow（Android リソース非依存）
│   ├── telephony/                       TelephonyCallback、CellInfo→CellEntry、バンド表、SIM、RAT固定
│   ├── root/                            su、dumpsys / logcat パーサ、priv-app 自己導入
│   ├── storage/                         SQLite（cellscope.db）、リポジトリ、書き出し。migration/ は旧形式の移行
│   ├── settings/SettingsStore.kt        設定（SharedPreferences）。各値を Pref<T> として監視可能にする
│   ├── speed/ stats/ map/ visits/ …     速度測定、統計、地図・軌跡、訪問セルと基地局推定
│   └── backup/                          ZIP バックアップ・復元
├── monitor/ overlay/ tile/              常駐サービスと通知、オーバーレイHUD、クイック設定タイル
└── ui/
    ├── CellScopeRoot.kt                 タブ構成。タブごとに必要な StateFlow だけを購読する
    ├── overview/ cells/ signal/ map/    機能ごとの画面（comm/ replay/ stats/ hud/ raw/ snapshot/ も同様）
    ├── more/ settings/                  その他タブと設定のサブ画面（1ペイン / 1セクション = 1ファイル）
    ├── components/                      複数の機能で使う部品・フォーマッタ
    └── theme/
ksu-module/                              /system/priv-app + privapp-permissions allowlist
```

- **計測はエンジン、画面操作は ViewModel。** オーバーレイと常駐サービスがActivityなしでも計測を続けるため、
  `SamplingEngine` は `AppDependencies` が持ち、独自の `CoroutineScope` で動く。`MainViewModel` も `CellScopeApp` が
  プロセス単位で持ち、`Application` / `Context` は直接保持しない。エンジンは時計・通信量・Ping を注入できる。
- **状態は分けて配信する。** `state`（セル・ネットワーク・root・位置）と `history`（`HistoryWindow`）は別の StateFlow。
  毎ティック更新される履歴を全画面が受け取ると、履歴を使わない画面まで毎秒再コンポーズされるため。
  `HistoryWindow` の等価判定は `version` で O(1)、サンプル列は128件単位のチャンクを共有するので毎ティックの全件コピーは無い。
- **設定は SettingsStore が唯一の持ち主。** ViewModel は `Pref.flow` をそのまま公開し、副作用（ポーリング再起動、
  テーマ適用、保持期間など）は flow を購読して起こす。バックアップ復元は同じ SharedPreferences に書くので変更リスナーが発火し、
  手動変更と同じ経路で反映される。設定キー・バックアップ形式は維持する。
- **グローバルな可変シングルトンを置かない。** `HistoryStore` / `CellMapper`（gNB ビット長）はインスタンスとして渡す。
  純粋な計算だけの `object`（`BandTables`、`StatsAggregator` など）は可。
- **data は Android リソースに依存しない。** 表示文字列は UI で解決する（例: `PrivilegeLevel.labelRes()`、`SpeedErrorKind`）。
- 速度測定は CoroutineScope・計測関数・保存先・時計を注入でき、実通信なしで単体テストできる。
- Compose の `ui-tooling` は debug ビルドに限定する。

## priv-app モジュール

KernelSU Next 3.x は `system/` のマウントを「メタモジュール」に委譲しており、未導入だと
モジュールは何もマウントされない。そのためモジュールには `post-fs-data.sh` の自前マウント
（tmpfs にステージ → overlayfs で `/system/priv-app` と `/system/etc/permissions` に重ねる）
が入っている。メタモジュールが既に配置してくれていれば何もしない。`/data` は casefold f2fs
なので overlayfs の lowerdir に直接は使えない、というのが tmpfs を挟む理由。

## UI: Material 3 Expressive

- `compose-bom-beta 2026.10.00`（Material 3 1.5.0-beta01、Compose UI / Runtime 1.13.0-beta01）。
  Expressive の部品（`MaterialExpressiveTheme`, `ToggleButton` / `ButtonGroup`, `LoadingIndicator`）を
  維持するため、Material 3 1.4.0 を使う安定版BOMではなくベータ版を選ぶ。`compileSdk 37.1` が必要。
  BOMは各Composeライブラリのバージョンを揃える対応表で、Kotlin / Composeコンパイラは別途管理する。
- 配色は壁紙由来のダイナミックカラー（`dynamicDark/LightColorScheme`）。ライト/ダーク自動追従
- RAT色・good/fair/poor は意味色として固定。ライト時は暗いバリアント（`Palette` の composable getter）
- `ShortNavigationBar`、トーナルカード（`shapes.extraLarge`、ボーダー無し）、接続トグルグループ

## Home タブ

接続セル・電波品質・CA・ネットワーク状態を常時表示するダッシュボード。セルID / TA / IMS / VoNR も折りたたまない。
通信速度・Ping・速度測定は通信タブへ分離。APN / DNS などの接続詳細は Raw で確認する。
RSRP を主要な数値として強調し、詳細値は画面幅・文字倍率に応じて 4 / 2 / 1 列へ切り替える。
キャプチャはヘッダーのボタン、記録 / PiP はオーバーフローメニュー。最終更新日時と記録中の状態はヘッダーに表示し、権限モードはホームには表示しない。

## DSDSサマリー・5G判定

ホームのサマリーは有効なSIMごとに ServiceState / DisplayInfo / SignalStrength を受動購読する。
詳細の選択SIMだけがセルスキャンを要求し、非選択SIMの近隣スキャンは追加しない。
サマリーのRSRPが届かない場合は未取得とし、別SIMの値で埋めない。SIMの追加・削除で購読も更新する。

グラフ履歴（`HistoryStore`）はSIMごとに直近60分を保持し、SIM切替で消さない。
選択SIMはセルスキャン由来の完全なサンプル、非選択SIMはサマリー由来の簡易サンプル（`passive`:
RSRP/RSRQ/SINRとRATのみ、PCI・バンド・近隣・CAなし）を同じ周期で積む。簡易区間はグラフで点線、
PCIが無いのでセル変更イベントは出さず、統計のCA比率からも除く。通信量とPingは端末全体の値なので
全SIMの履歴に同じ値を入れる。無効になったSIMの履歴は破棄する。

`NR_NSA` / `NR_ADVANCED` の表示は5G利用可能の根拠であり、接続中の根拠にはしない。
データRATがNRならSA、鮮度のあるNR接続セルまたはNR物理チャネルがあればNSA接続中とする。
根拠がなければ利用可 / 制限 / 不明に分け、古いradioログの接続遷移では現在状態を上書きしない。

## セル一覧タブ

「いま / 基地局 / セル」の3面。基地局ページは1階層下で、戻るジェスチャーは `PagedContent`（その他タブと共通）が扱う。
検索・絞り込み・開いているページは、マップへ移って戻っても残る。開いているタブをもう一度押すと、ページを閉じるか先頭へ戻る。
基地局ページはマップのパネルとホームのコンパスからも開け、戻ると元のタブへ帰る（開いている基地局は `CellScopeRoot` が持つ）。

### いま

接続中 / 追加接続 / 近隣の順に区分し、バンドのチップで絞り込める。
近隣は3 dB刻みの強い順で、わずかな変動では行を動かさない。行をタップすると詳細シートを開く。

### 基地局 / セル（訪問記録）

各SIMの登録済み接続セルを、PLMN / RAT / セルIDでまとめて `cellscope.db` に保存する。近隣セルは記録しない。
待機側SIMはエンジンがサンプル用にすでに読んでいるセルを使うので、追加のスキャンは無い。登録情報には時刻が無いため、同じセルに居る間の書き込みは10秒に1回。
ICCID・電話番号・加入者IDは取得しない。
初回 / 最終観測、最高RSRP、観測回数、SIM名、メモを保持する。回数はセル変更・圏外からの復帰・プロセス起動後の最初の観測をSIMごとに数える。
基地局位置は同じ観測から推定する（`data/visits/SiteLocationEstimator.kt`）。
結合結果は `MainViewModel.siteSummaries` の1本を各画面で共有し、推定は観測が変わった基地局だけ計算し直す（`SiteEstimates`）。

- 絞り込み・並べ替え・検索・新規発見の集計は `ui/cells/Ledger.kt`（Compose 非依存）。同じ種類の条件は OR、種類どうしは AND
- 「近い順」は推定位置まで、未推定なら最も強かった観測地点までの距離で、後者には「約」を付ける
- 時刻で並べる順（最近使った順・新しく見つけた順）は日付の見出しで区切り、行には時刻だけを出す
- 削除は編集ボタンと押し間違えないよう「その他の操作」の中に置く
- 「日ごとの最良 RSRP」は端末の居場所にも左右されるので、点を主にして細い線でつなぐ。7日を超える空きはつながない
- 基地局ページの「使った日」は `cell_days` から出すので、サンプルが自動削除された後も残る。軌跡がまだある日だけマップを開ける
- 書き出しは一覧に出ているものだけ。基地局は KML / GeoJSON、セルは CSV
- 削除は記録だけで、測定サンプルには触れない。「推定をやり直す」は位置の集計だけを捨てる

## Signal タブ

- 時間軸固定ウィンドウ（2m/5m/15m/60m）、毎秒サンプリング、プロセス生存の履歴（1h）
- RSRP / RSRQ / SINR: serving（青）と NR SCC（緑、NSA時）を同一軸に重ね描き、good/fair/poor の背景帯
- 縦の破線 = セル変化（HO / BAND / RAT）。下に変化イベント一覧
- 近隣セル別 RSRP 時系列: ウィンドウ内で出現回数上位6セル（band/PCI）を serving と重ね描き
- グラフをタップ → 全グラフ共通のカーソルを置き、各グラフの見出しがその時刻の値になる（表示範囲は固定）。
  下のバーで1サンプルずつ移動・詳細シート・カーソル解除。長押ししてなぞると時刻を移動（パンはしない）。
- 全画面: 選んだ指標（RSRP / RSRQ / SINR / スループット / RTT / 近隣）を縦に積み、カーソルを共有。
  指標の定義（系列・軸・読み値）は `ui/signal/ChartMetrics.kt` の `ChartMetric` にまとめ、シートと全画面で共有する。
  選んだパネルは設定（`stack_panels`）に保存されバックアップにも含まれる。

## 通信タブ

モバイル通信速度・Pingの時系列（2m/5m/15m/60m）、NDT7速度測定と測定履歴をまとめる。
履歴から CSV 共有・結果削除ができる。通信量は端末全体のモバイル通信、Pingは現在の接続。
SIM切替後も、そのSIMの履歴として続けて表示される。

- スループット: `TrafficStats`、0なら `/sys/class/net/wwan*` をフォールバック
- Ping: `/system/bin/ping -c1`（非rootで可）、失敗時 TCP:443。RTT推移 + min/avg/max/jitter/loss

## Stats（その他 → 統計）

`Snapshot.history` / `events` からの集計のみ（新しいデータ源は無い）。期間は 2m/5m/15m/60m。
サンプルは等間隔でないので「次サンプルまでの経過時間」を重みにした時間シェア。

- RAT / バンドの在圏時間シェア（横積みバー + 行ごとの滞在時間・%）、セル変更の種別別回数 + 直近 10 件
- RSRP / SINR のヒストグラムは Signal と同じ poor / fair / good の帯を背景に描き、下に **品質別の時間比率バー**。CA は LTE / NR 別
- スループット / RTT の max / avg / p95（重み付き）、RTT loss%

## スナップショット

Home ヘッダーの 📷 で「今この場所でこう見えた」を 1 枚のカード（1080×1760 PNG）+ 同名 JSON に保存。
画面のスクショではなく `GraphicsLayer.toImageBitmap()` で専用 Composable を offscreen 描画（常時ダーク、固定レイアウト）。

- 地図: OpenStreetMap タイル z16 を 5×3 枚合成して現在地中心に切り出し（3×3 だと ×1.4 拡大時に端が欠ける）。
  `User-Agent` 必須、`cacheDir/osm/` に 7 日キャッシュ、取得失敗時は座標のみ
- 内容: serving（ゲージ）/ CA（LTE nCC + NR mCC）/ ネットワーク / 近隣セル上位 6 / フッター
- 保存先 `files/snapshots/`（More → スナップショット で一覧・共有・削除）。同時に MediaStore 経由で
  `Pictures/CellScope/` にもコピーするので Google フォトに自動で出る
- 共有は `ACTION_SEND` に **Uri を 1 つだけ**（`ArrayList` を入れると Files/Photos が受け取れない）。JSON は別ボタン

## PiP / オーバーレイ HUD

- Home ヘッダーの PiP ボタン、または（Setup で自動 PiP を ON にすると）ホームに戻ったときに 4:3 の PiP へ。
  タップで serving ↔ スループットのページ切替、PiP のアクションボタンでも切替。
- オーバーレイ（`TYPE_APPLICATION_OVERLAY` + specialUse の FGS）はドラッグ移動・× で閉じる。「他のアプリの上に表示」の許可が要る。
- どちらも `PipHud` を描く。`MainViewModel` は `CellScopeApp` に process-wide で持たせ、Activity が消えてもポーリングが続く。
- 小さい窓では合計帯域だけ出す（`20+20+15+100` のような per-CC 列挙は入らない）。CC 表記は `3+1CC`（LTE+NR）。

## ログ再生（Replay）

計測は SQLite に常時追記し、記録はその時間範囲にセッションの印を付ける操作（詳細は `docs/STORAGE.md`）。旧形式の CSV / JSONL はインポートで取り込む。
More → ログ → タップで Replay: Signal タブと同じパネル（`ui/signal/SignalPanels.kt` に共通化）を全区間で表示、
**ピンチで時間軸ズーム・ドラッグでパン**（最小 10 秒）、タップで `SampleSheet`。CSV しか無い古いログは serving 系列だけで開く。
Replay の `SampleSheet` は `pinned = true` で常に上端まで開く: なぞって時刻を選ぶとサンプルごとに近隣セル数が変わり、
内容に合わせてシートが伸縮するとグラフが指の下で動いてしまうため。下スワイプでシートを閉じる操作はそのまま使える。
`SignalChart` / `RatStrip` の `range` 引数がズーム用（null なら従来どおり最新から `windowMs`）。
1 週間分はメモリに載らないので、8,000 サンプルを超えるセッションは読みながら `ReplayThinner` で間引く。区間ごとに両端と各指標の最大・最小を
残すためピークや落ち込みは消えない。拡大すると見えている範囲を、タップすると前後 30 分を、改めて DB から読む。間引いたサンプルからは
分からなくなるもの（件数・記録の途切れ・Ping の統計）は、間引く前に数えて `ReplayData.Thinned` に入れる。

## More タブ

右端は一覧メニュー。3 グループ + 終了:

- **設定**: 計測 / 表示 / 無線 / 権限 / 記録 — 1 グループ = 1 サブ画面（`SettingsScreen(section = …)` で絞る）
- **データ**: ログ / スナップショット — **左スワイプで削除**（Gmail 式、スナックバーで元に戻す。実削除はスナックバーが消えてから）、
  見出しに件数・合計サイズと「すべて削除」。タップで共有 / 再生、長押しでも削除できる。
  ログは **インポート**（SAF、複数選択可。`.csv` / `.jsonl` を `logs/` にコピー、同名は `-1` 連番）で他端末のログも再生できる
- Raw / **アプリ情報**（バージョン・端末・権限、作者 / ソース / ライセンス / OSS ライセンス。`AppInfo` に URL 等をまとめてある。
  ライセンス本文は `assets/LICENSE`（ルートの `LICENSE` はそのシンボリックリンク）。OSS 一覧は AboutLibraries の Gradle プラグインがビルド時に依存グラフから生成する `R.raw.aboutlibraries` を `OssLibraries`（`org.json` で読む。実行時ライブラリは入れない）経由で `OssPane` に出す。ライセンス本文は `assets/licenses/<SPDX>.txt`、著作権表示が要る MIT / BSD は `assets/licenses/<group>_<artifact>/<SPDX>.txt` にプロジェクト自身の LICENSE を置く（プラグインの本文は著作者欄が空の SPDX テンプレートのため）。Maven に無い同梱物（OkHttp 内の Public Suffix List）は `app/aboutlibraries/libraries/` に定義する。本文の欠けは `OssLibrariesTest` が検出する。地図・速度測定の帰属表示は `OssPane` に手書き）
- **終了**: `vm.shutdown()` → `finishAndRemoveTask()` → プロセス kill。ホームに戻るだけでは計測が続く（オーバーレイ HUD のため）

サブ画面は `BackHandler` で戻る（Navigation ライブラリ無し）。`FileProvider` authority は `dev.satotek.cellscope.files`。

## 設定（More → 設定）

設定は 1 つのハブ（`ui/settings/SettingsHub.kt`）から、目的別の 5 グループ（見た目 / ホームと通知 / 計測 /
記録と保存 / 権限と無線の操作）に分かれる。グループと中身のブロックの対応は `SettingsCatalog.kt` の
`SettingsGroup`、検索対象は `SETTINGS_INDEX`。検索結果を開くと、その行が `Modifier.settingAnchor` で画面内に
スクロールして光る。

説明の書き方は `SettingRows.kt` のコメントに従う: 各設定は名前と「何をするか」の 1 行。ⓘ は行の末尾にだけ置き、
補足だけを入れる。見出しは 2 つ以上の設定をまとめるときだけ使う。

- **表示**: テーマ（システム / ライト / ダーク、`MainViewModel.themeMode` を Activity とオーバーレイの両方が読む。
  強制テーマ時はステータスバーのアイコン色も `WindowInsetsController` で追従）、
  言語（`LocaleManager.applicationLocales`。OS の「アプリの言語」と同期し、Activity 再生成で即反映）

## Data calls（root）

`dumpsys telephony.registry` の `mPreciseDataConnectionStates` から PDN ごとに
APN / 種別 / 状態 / RAT / iface / IPアドレス / DNS / P-CSCF / MTU / QoS（5QI or QCI, maxDL）/ fail cause を表示。

## Telephony の落とし穴

- `CellInfo` は位置情報権限が無いと空リストになる（Android 10+ の仕様）。
- `ServiceState.toString()` の文字列パースは @hide フィールドを非rootで読む唯一の手段。
  OSアップデートでキー名が変わる可能性あり（`nrState=`, `isEnDcAvailable=` など）。
- NR の gNB / cell 分解に使う gNB ID 長は Setup で選択（22〜32 bit、既定 24。事業者依存。NCI そのものも表示する）。
- バンド表は 3GPP の全バンド（LTE B1〜B88、NR n1〜n104 + FR2、UMTS I〜XXV）。モデムが `CellIdentity.bands` を返す場合はそちらを優先し、表は近隣セル等で空のときの補完。
- Setup「無線」: RAT 固定（自動 / 5G+4G / 5G(SA のみ) / 4G / 4G+3G / 3G、`setAllowedNetworkTypesForReason`、priv-app）、Wi‑Fi・機内モード切替と再登録（root）。
  バンド固定・セル固定は Android に API が無く Pixel 11 では不可（NSG の band lock はモデムの診断インターフェース依存）。
- `PhysicalChannelConfigListener` の登録は **`CellInfoListener` と同じコールバックに同居**させる。位置権限の評価は
  位置系イベントを含むレコードでしか行われず、単独登録だと PCI が `PHYSICAL_CELL_ID_UNKNOWN` に伏せられて届く。
- `PhysicalChannelConfigListener` は TelephonyRegistry 上 `READ_PRECISE_PHONE_STATE` グループ。これが無いと登録は
  黙って落ち、`notifyNow` の初回値だけ残る（CA 表示が更新されない症状）。allowlist に 3 権限とも入れること。
- UI は英語（既定）と日本語。文言は `res/values{,-ja}/strings.xml`、システムのアプリ別言語設定にも対応（`localeConfig`）。
- セッションの CSV / JSONL / GPX 書き出しは `cacheDir/exports/` に作ってから共有シートで渡す（`files/logs/` は旧形式の移行元）。

## テスト

JVM のテスト（`app/src/test`）は、ロジックのユニットテスト、`SamplingEngine` のテスト（偽の情報源と `kotlinx-coroutines-test` の仮想時間）、Robolectric 上の Compose 操作テストからなる。

- **実行**: `./gradlew :app:testDebugUnitTest`
- **カバレッジ**: `./gradlew :app:createDebugUnitTestCoverageReport`（HTML は `app/build/reports/coverage/test/debug/index.html`）。
  Robolectric は独自のクラスローダーでクラスを読むため、JaCoCo の `includeNoLocationClasses` を有効にしないと UI テストが計測されない。スクリーンショットテストは計測対象外。
- Robolectric の実行 SDK は `app/src/test/resources/robolectric.properties` で指定する。

UI の見た目回帰は公式の Compose Preview Screenshot Testing（AGP test-suites 統合、`debug` バリアント対象）で検証する。テストは `app/src/screenshotTest/kotlin/dev/satotek/cellscope/ui/` に置き、`app/src/debug` の `PreviewData` を再利用する（`release` ビルドには含まれない）。

- **リファレンス画像**: `app/src/screenshotTestDefaultDebug/reference/`（リポジトリにコミットする）
- **リファレンス更新**: `./gradlew :app:updateDebugScreenshotTestDefaultTestSuite`
- **検証実行**: `./gradlew :app:testDebugScreenshotTestDefaultTestSuite`（差分レポートは `app/build/reports/tests/testDebugScreenshotTestDefaultTestSuite/index.html`）
- **決定性**: `ScreenshotFixtures` でタイムゾーンを UTC・ロケールを `Locale.US` に固定し、`OverviewScreen` の相対経過時間は固定時刻 `nowMillis` を渡してホスト環境に依存しない画像にする。
- **静的解析・整形**: `./gradlew :app:lintDebug`（`app/lint.xml` の除外以外は警告もエラー扱い）、`./gradlew spotlessCheck` / `./gradlew spotlessApply`（ktlint）。
