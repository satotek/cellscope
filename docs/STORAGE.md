# 計測データの保存設計（0.4.0）

## 目的

計測データの置き場所を 1 つの SQLite データベースにまとめ、常に追記する。
「記録」はファイルを作る操作ではなく、データベースの時間範囲に印（セッション）を付ける操作にする。

これで次の要望が同じ仕組みで満たせる。

- 今あるデータをあとから保存する（範囲に印を付けるだけ）
- 記録開始時に、直近 N 分をさかのぼって含める
- アプリのプロセスが終了させられても履歴が残る
- 日・週単位の統計
- イベントの前後を自動で残す（ドラレコ方式）
- 計測マーカー
- 基地局の位置推定を同じデータから計算する

## 置き換えるもの

| 今 | 新しい形 |
|---|---|
| `HistoryStore`（メモリ、SIM ごと 60 分） | データベースの直近範囲を読むキャッシュ。起動時にデータベースから埋める |
| `LogRecorder`（記録中だけ CSV / JSONL を書く） | 廃止。書き出しはセッションや任意範囲から生成する |
| `logs/` のファイル一覧 | セッション一覧。既存の `.jsonl` / `.csv` は起動時にセッションへ移行し、検証後に削除する |
| `LogReader`（リプレイ） | セッションをデータベースから読む。CSV / JSONL のパーサーは移行とインポートに集約する |

段階 1〜3 では訪問セル（`visits/`）とスナップショットのメタデータ、速度測定履歴を残していたが、段階 3.5（スキーマバージョン 2）でこれらも `cellscope.db` へ統合した。設定（`SharedPreferences`）だけはそのまま維持する。

## 実装方針

- Android 標準の `SQLiteOpenHelper` を使う。Room は KSP の導入が必要なので、今は入れない。
  - テーブルは少なく、クエリも範囲読み出しが中心なので、薄いリポジトリで足りる。
- WAL モードで開く。書き込みと UI からの読み出しが互いを待たないようにするため。
- 書き込みは、計測ごとに 1 件ずつではなく、数秒ぶんをまとめて 1 トランザクションで入れる。
  - プロセスが終了させられたときに失うのは、最後の数秒ぶんだけになる。
- 変更の通知は、書き込みのたびに更新する `StateFlow<Long>`（最新の書き込み時刻）で行う。
  - UI はそれを受けて範囲を読み直す。

## テーブル

時刻は Unix ミリ秒（`INTEGER`）。値が取れないときは `NULL` を入れる。

### samples

計測 1 回、SIM 1 枚につき 1 行。

| 列 | 内容 |
|---|---|
| `id` | 主キー |
| `t` | 計測時刻 |
| `sub_id`, `slot`, `sim_label` | SIM |
| `passive` | 待ち受け側 SIM の受動的な値か |
| `rat`, `override_type`, `nr_state` | RAT、表示上の種別、NR の接続状態 |
| `mcc`, `mnc`, `operator` | 事業者 |
| `cell_id`, `site_id`, `sector_id` | ECI / NCI、eNB / gNB、セクター |
| `pci`, `tac`, `arfcn`, `band`, `dl_mhz`, `bw_khz` | セルの識別と周波数 |
| `rsrp`, `rsrq`, `sinr`, `cqi`, `ta`, `level` | 在圏セルの電波（`level` は 0..4 の強度段階） |
| `nr_rsrp`, `nr_rsrq`, `nr_sinr`, `nr_pci` | NSA のときの NR 側 |
| `cc_lte`, `cc_nr` | キャリアアグリゲーションの数 |
| `rx_bps`, `tx_bps`, `rtt_ms` | 通信量と RTT（`rtt_ms` が -1 は無応答） |
| `lat`, `lon`, `acc_m` | 位置（位置を含めない設定なら `NULL`） |

索引：`(t)`、`(sub_id, t)`、`(site_id)`。

### neighbours

| 列 | 内容 |
|---|---|
| `sample_id` | `samples.id` への参照（親が消えたら一緒に消える） |
| `rat`, `band`, `pci`, `arfcn`, `rsrp`, `rsrq`, `sinr` | 近隣セル |

索引：`(sample_id)`。

### events

| 列 | 内容 |
|---|---|
| `id`, `t`, `sub_id` | |
| `kind` | `cell_change`, `rat_change`, `no_service`, `stall`（パケ止まり）など |
| `detail` | 変化前後などの JSON |

索引：`(t)`、`(sub_id, t)`。

### sessions

| 列 | 内容 |
|---|---|
| `id` | 主キー |
| `start_t`, `end_t` | 範囲。記録中は `end_t` が `NULL` |
| `kind` | `record`（手動の記録）、`saved`（あとから保存）、`auto`（イベントの前後） |
| `name` | 一覧に出す名前。既定は開始日時 |
| `sub_id` | 対象の SIM。`NULL` なら全 SIM（リプレイ・書き出しでは重複時刻を避けるため能動計測 `passive = 0` を優先） |

索引：`(start_t)`。

### marks

| 列 | 内容 |
|---|---|
| `id`, `t`, `sub_id` | |
| `label` | 任意の文字列 |
| `lat`, `lon` | その時点の位置 |

索引：`(t)`。

## 保存期間と容量上限

- 既定は「7 日、かつ合計 500 MB まで」。設定（記録と保存）で保存期間（1 / 3 / 7 / 14 / 30 日）と容量上限（100 / 200 / 500 MB / 1 GB）を変えられる。
- 古い順に消す。ただし、どれかのセッションの範囲に入る行は消さない。容量上限による削除後は `VACUUM` と `PRAGMA wal_checkpoint(TRUNCATE)` で実ファイルサイズを回収する。
- セッションだけで容量上限を超えている場合は自動削除せず、設定画面に警告を出す。設定画面では現在のデータベース使用量（WAL・SHM を含む）と最古のサンプル時刻も確認できる。
- 間引きは 1 時間に 1 回、アプリの起動時、および保存期間・容量上限の変更時に行う。
- 「常時記録」（既定オン）をオフにすると、記録中のセッションの範囲だけをデータベースに書く。
  - ライブのグラフはメモリ内の `HistoryStore`（直近 60 分）から動き続ける。
  - 「直近を保存」と「さかのぼり開始」はメモリ内の未保存サンプルをデータベースへ書き出してからセッションを作る（対象はメモリ内の直近 60 分までに限られる）。

## セッションの操作

- **記録開始**：`sessions` に `start_t = 今`（さかのぼる設定なら `今 - N 分`）で 1 行足す。
- **記録停止**：`end_t` を入れる。
- **直近を保存**：`start_t = 今 - N 分`、`end_t = 今` の行を足すだけ。データはすでにある。
- **ドラレコ**：イベントが起きたら、`start_t = イベント - 前 N 分` で行を足す。`後 N 分` が経ったら閉じる。
- **削除**：セッションの行を消す。サンプルは保存期間の間引きで、そのうち消える。

## 書き出し

セッションまたは任意の範囲から生成する。サンプルは `forEachSessionPage` で 2,000 行ずつ読んでは書き、全体をメモリに置かない（バックアップも同じ）。

- CSV：今のログと同じ列。全項目がそろう。
- JSONL：今のリプレイ形式。旧版のアプリでも読めるよう、項目名は変えない。
- GPX / KML：軌跡。KML には基地局の推定位置も含められる。

## 移行とバックアップ

### 旧ログの移行

- 起動時（`Dispatchers.IO`、ファイル単位で完了状態を記録）に、`logs/*.jsonl` と `logs/*.csv` をセッション（`kind = record`、ファイル名のタイムスタンプから命名）として取り込む。
  - 同じベース名の `.csv` と `.jsonl` がペアになっている場合は、近隣セルを持つ `.jsonl` を優先する。
  - 移行中はログ画面に進捗（「移行中…」）を表示する。
- 取り込み後に、セッションへ追加されたサンプル数がパース対象のデータ行数と一致することを検証する。一致した場合だけ元のファイル（ペアなら両方）を削除する。
- パースや検証に失敗したファイルは削除せず `logs/` に残し、サイズ・更新時刻が変わらない限り次回起動時はスキップする。該当ファイルはログ画面の通知に一覧表示する。
- UI からは「旧ログ」一覧とファイルの直接リプレイを外した。CSV / JSONL パーサーは、ログ画面のインポート操作（外部ファイルを同じ仕組みでセッション化）の裏にだけ残す。

### バックアップ

- バックアップ画面で計測データの含め方を「なし / セッションのみ / すべて」（既定：セッションのみ）から選べる。
- SQLite ファイルそのものではなく、スキーマバージョンに依存しない JSONL 形式でアーカイブに含める。
  - `measurements/sessions.json`：セッションのメタデータ配列
  - `measurements/session-XXXX.jsonl`：セッションごとの JSONL（旧リプレイキーを維持しつつ DB の拡張列も保持）
  - `measurements/unprotected.jsonl`：「すべて」を選んだときのセッション外サンプルの JSONL
- 復元時は `(start_t, end_t, kind, sub_id)` で既存セッションと照合し、重複するセッションはスキップする。サンプルも `(t, sub_id, passive)` で重複を避ける。
- `measurements/` を持たない旧形式（format 1）のバックアップもそのまま復元できる（旧 `logs/` エントリがあればセッションとして取り込む）。

### 自動バックアップ（AutoBackup）

- 選んだフォルダ（SAF）へ週 1 回、充電中に書く。`AutoBackupJob`（JobScheduler）が 1 日 1 回、前回の成功から 7 日たったかを見るので、失敗した回は翌日やり直す。
- 書いた後に ZIP を読み直して確かめ、成功したときだけ古いものを消して 3 個にする。消すのは自分で書いたファイルだけ。フォルダを別の端末と共有していたり、手で書き出したものが置いてあったりするため。
- 書きかけのファイルは名前を先に控えておき、プロセスが落ちていたら次回に消す。
- 設定とは別の `auto_backup` に状態を持ち、バックアップには含めない。フォルダの権限はその端末のそのインストールだけのもので、復元しても使えない。
- 失敗はその他タブの「バックアップ」の行にも出す。

## 段階 3.5：構造化データの SQLite 統合（スキーマバージョン 2）

残っていた 3 種類の構造化データ（速度測定結果・訪問セルと推定基地局・スナップショットのカタログ）を `cellscope.db` へ統合し、`SCHEMA_VERSION` を 1 から 2 へ上げた（`CellScopeSchema.upgradeStatements(1, 2)` で既存テーブルを壊さず新規テーブルと索引のみ追加する）。

### 追加テーブル

#### speed_tests

| 列 | 内容 |
|---|---|
| `id` | 主キー |
| `t` | 測定開始時刻（Unix ミリ秒、`UNIQUE`） |
| `sub_id`, `sim_label` | 測定した回線の SIM |
| `dl_mbps`, `ul_mbps`, `min_rtt_ms` | 下り・上り速度（Mbps）と最小 RTT（ms） |
| `server`, `via_cellular` | サーバ表示名とモバイル回線経由フラグ |
| `rat`, `band`, `pci`, `cell_id`, `rsrp`, `sinr` | 測定時点の接続セル情報 |
| `lat`, `lon` | 測定時点の位置（将来の地図表示・電波履歴結合用） |

索引：`(t)`。CSV 書き出し機能は維持し、DB から `cacheDir/exports/speed.csv` を都度生成して共有する。

#### visited_cells / visited_sites

- `visited_cells`（主キー `cell_key`）：訪問セル（PLMN・RAT・セル ID・バンド・PCI・ARFCN・初回/最終観測時刻・最高 RSRP・観測回数・SIM ラベル JSON・メモ・更新時刻・eNB/gNB・セクター）。索引：`(last_seen)`。
- `visited_sites`（主キー `site_key`）：基地局位置推定用の加重集計値（観測数・重み和・緯度経度の加重和/分散・範囲・最高 RSRP 座標・初回/最終観測・TA サンプル JSON）。索引：`(last_observed_at)`。
- `cell_days`（主キー `cell_key, day`、スキーマバージョン 4）：セルを使った日（端末の暦での 1970-01-01 からの日数）・その日の最初と最後の時刻・最高 RSRP。サンプルの保存期間とは独立に残す。既存のサンプルからの埋め合わせは起動後に行う（`VisitedCellsStore.fillDays`）。`onUpgrade` で行うと、終わるまで DB を使えないため。
- `site_labels`（主キー `site_key`、スキーマバージョン 4）：基地局に付けた名前とメモ。GPS 観測の無い基地局は `visited_sites` に行を持たず、また推定のやり直しで名前を失わないように、別テーブルにしている。
- 観測時（`VisitedCellsStore.observe`）は変化した 1 セル（と更新があった 1 基地局）の行だけを 1 トランザクションで upsert し、メモ編集（`setNote`）も対象 1 行だけを更新する。

#### snapshots

| 列 | 内容 |
|---|---|
| `id` | 主キー |
| `t` | 撮影時刻（Unix ミリ秒） |
| `file_path` | PNG 画像への相対パス（例：`snapshots/cellscope-20260101-120000.png`、`UNIQUE`） |
| `lat`, `lon` | 撮影位置 |
| `sub_id`, `sim_label` | SIM |
| `rat`, `band`, `pci`, `cell_id`, `rsrp`, `sinr`, `serving_summary` | 撮影時点の接続セル要約 |
| `session_id` | 記録中セッションがあれば参照（`REFERENCES sessions(id) ON DELETE SET NULL`） |
| `detail_json` | JSON 共有用の詳細ペイロード |

索引：`(t)`、`(session_id)`。PNG 画像本体は引き続き `snapshots/`（および設定により `Pictures/CellScope`）にファイルとして保存し、`.json` サイドカーは新規出力しない。JSON 共有時は DB の `detail_json`（無ければ列から生成）を `cacheDir/exports/` へ書き出して共有する。

### 保存期間・容量上限との関係

- `speed_tests`、`visited_cells`、`visited_sites`、`cell_days`、`site_labels`、`snapshots` は計測データの保存期間・容量上限による自動削除（`pruneOlderThan` / `deleteOldestUnprotected` / `clearUnprotected`）の対象外とする。
- 設定画面の「ストレージ使用量」には、これらのテーブルを含む DB 実サイズ（WAL/SHM 込み）に加え、`snapshots/*.png` の画像ファイル合計サイズも含めて表示する。容量上限判定と自動間引きは引き続き DB サイズ基準で行う。

### 起動時の検証付き移行（StructuredDataMigrator）

旧ログ移行（`LegacyLogMigrator`）と同じ仕組み（`PrefsMigrationStateStore("structured_data_migration")`）で、起動時に 1 回だけ移行する。

1. **速度測定**：旧 `SharedPreferences` の `speed_results` と旧 `logs/speed.csv` をパースして `speed_tests` へ挿入（`t` で重複排除）。DB を読み戻して対象タイムスタンプ件数が一致することを検証した後にだけ、`speed_results` キーを削除・`logs/speed.csv` を削除する。
2. **訪問セル・推定基地局**：`visits/*.json` をパースして `visited_cells` / `visited_sites` へマージ。すべてのセルキー・基地局キーが DB に存在することを検証した後にだけ元の `.json` を削除する。
3. **スナップショット**：`snapshots/*.json` サイドカーをパースして `snapshots` へ登録。`file_path` と `t` の読み戻し検証が通った後にだけ `.json` サイドカーを削除する（PNG 画像は削除しない）。サイドカーを持たない既存 PNG も最小メタデータでカタログ登録する。

パースや検証に失敗したソースは削除せずそのまま残し、変更がない限り次回起動時はスキップしつつ、速度測定履歴・訪問セル・スナップショット・ストレージ設定の各画面に警告を表示する。

### バックアップ形式 3（BackupArchive）

SQLite ファイル本体は含めず、すべてスキーマ非依存の JSON / JSONL としてアーカイブする。

- `manifest.json`（`format = 3`）
- `settings.json`（旧 `speed_results` キーを除外した `SharedPreferences`）
- `snapshots/cellscope-*.png`（PNG 画像のみ）
- `snapshots/catalogue.jsonl`（`snapshots` の行と、復元先で再結合できるセッション識別子）
- `speed_tests.jsonl`（`speed_tests` の行）
- `visits/cells.jsonl`、`visits/sites.jsonl`、`visits/days.jsonl`、`visits/labels.jsonl`（`visited_cells` / `visited_sites` / `cell_days` / `site_labels` の行）。後の 2 つを知らない旧版は読み飛ばす
- `measurements/sessions.json`、`measurements/session-XXXX.jsonl`、`measurements/unprotected.jsonl`（形式 2 と同様）

復元は形式 1・2・3 すべてを受け付ける。形式 1 / 2 の `visits/*.json`、`snapshots/*.json`、`logs/speed.csv`、`settings.json` 内の `speed_results` もディスクへ戻さず直接 SQLite テーブルへ取り込む。再復元時は速度測定は `t`、訪問セル・基地局は `merge`、スナップショットは `file_path`、セッションは `(start_t, end_t, kind, sub_id)` で重複をスキップする。

## 段階

1. データベースの土台、まとめ書き込み、`HistoryStore` の置き換え
2. セッション（記録、直近を保存、さかのぼり）、書き出し、ログ画面をセッション一覧に
3. 保存期間と容量の設定、既存ログの取り込み、バックアップ
3.5. 速度測定・訪問セル/推定基地局・スナップショットカタログの SQLite 統合、検証付き移行、バックアップ形式 3
4. 上に載せる機能：イベント通知、パケ止まり、ドラレコ、マーカー、位置推定の付け替え
