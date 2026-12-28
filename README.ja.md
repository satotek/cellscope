[English](README.md) | 日本語

# CellScope

CellScope は、Kotlin + Jetpack Compose（Material 3 Expressive）で実装した Android 向けのネイティブセル情報モニタです。主に Pixel 11（Tensor G6）を対象に、NetMonster 系の無線情報を端末で取得できる限界まで引き出すことを目的にしています。通常・root・`priv-app` の 3 段階で取得範囲と制御機能が広がります。

## 機能

- **ホーム**: 接続セル（RSRP / RSRQ / SINR / CQI / TA、PCI / TAC / ECI / NCI、バンド・周波数）、キャリアアグリゲーション（LTE nCC + NR mCC、帯域幅）、ネットワーク状態（NR 状態 / EN-DC / IMS / VoNR）を表示。
- **ホームのカスタマイズ**: ホームを長押しすると、カードをドラッグで並べ替えたり隠したりでき、接続セル・ネットワーク・近隣セルのカードに出す項目も選べる。
- **デュアル SIM**: **ホーム** の SIM タブに加え、**待受側の SIM** カードで待受側の RSRP / RSRQ / SINR・バンド・PCI・TA 距離・近隣セルを表示。待受側も 5 秒ごとに測り直すため、ほかの監視アプリが動いていなくても値が古くならない。
- **セル一覧**: 接続中・追加接続・近隣のセルをすべて表示し、RAT ごとに絞り込み可能。
- **電波**: RSRP / RSRQ / SINR および近隣セルの時系列グラフ（1〜60 分）、セル切替イベント、横スワイプ / ピンチでの時間軸操作、OpenStreetMap 上の直近の軌跡マップ（RSRP 色分け）。グラフをタップすると拡大グラフ・測定詳細シートが開き、なぞって時刻を選択したり横向き全画面で閲覧したりできる。
- **通信**: モバイル通信速度・Ping RTT の時系列グラフ、NDT7 速度測定（M-Lab またはカスタムサーバ）、測定履歴と CSV 共有。
- **統計**（**その他 → 統計**）: 時間加重による RAT / バンド在圏比率、信号品質分布、CA 比率、スループット / RTT の集計。
- **基地局とセルの記録**（**セル一覧 → 基地局 / セル**）: 各 SIM が接続した基地局とセルを端末内に蓄積。キャリア・RAT・バンドでの絞り込み、近い順・強い順などの並べ替え、日ごとの新規発見、基地局の名前とメモ、使った日のマップ表示、KML / GeoJSON / CSV の書き出しに対応。
- **ログ**（**その他 → ログ**）: CSV と JSONL の同時記録、ピンチズーム対応のログ再生、RSRP で色分けした走行マップ（OpenStreetMap）、他端末ログのインポート。
- **スナップショット**（**その他 → スナップショット**）: 現在地の地図（OpenStreetMap）付きカード画像を保存・共有（`Pictures/CellScope/` にも書き出すため Google フォト等に表示される）。
- **バックアップ**（**その他 → バックアップ**）: ログ・スナップショット・訪問セル台帳・設定を 1 つの `.zip` にまとめて書き出し・復元。選んだフォルダへ週 1 回、自動で保存することも可能。
- **PiP / オーバーレイ HUD**: 他アプリを使いながら接続セルやスループットを常時表示。**CellScope HUD** のクイック設定タイルからも出し入れ可能。
- **無線制御**（**その他 → 設定 → 権限と無線の操作**）: **ネットワーク種別**（RAT 固定: 自動 / 5G+4G / 5G SA / 4G / 4G+3G / 3G、`priv-app` が必要）、Wi-Fi・機内モード切替・再登録（root が必要）。**ネットワーク種別** のクイック設定タイルでも主要プリセット（自動 / 5G+4G / 5G / 4G）を切り替え可能。
- **設定**（**その他 → 設定**）: 見た目 / ホームと通知 / 計測 / 記録と保存 / 権限と無線の操作 の目的別グループと、該当する行へ移動する検索。電波の色分けのしきい値を手動で設定でき、常駐通知に出す値はプレビューを見ながら選べる。
- **アプリ内アップデート**（**その他 → アプリ情報**）: GitHub Releases を 1 日 1 回確認して変更内容を表示。APK の署名を照合したうえで、root 環境では確認なしに更新（`priv-app` 有効時はモジュールも自動で再生成）、非 root 環境ではシステムのインストーラーから更新。
- **表示・UI**: 日本語 / 英語、ダイナミックカラー対応の **システム / ライト / ダーク / ブラック**（AMOLED）テーマ（壁紙由来の色のほか、グラファイトや、背景にも色が付くパステル 4 色を選択可能）、アダプティブナビゲーション（縦向きスマホはボトムバー、横向き・大画面はナビゲーションレール）、アニメーション付きスプラッシュ画面。

## 動作環境

- **Android**: Android 14 以降（`minSdk 34`、`targetSdk 37`）。
- **権限**: セル識別子を取得するため、Android の仕様上「電話」（`READ_PHONE_STATE`）と「位置情報」（`ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION`）の許可が必要です。オーバーレイ HUD を使うには「他のアプリの上に表示」の許可も必要です。
- **端末について**: 主に Pixel 11（Tensor G6）で開発・動作確認しています。標準 Telephony API を使う機能は他の Android 14 以降端末でも動作しますが、root 取得やモデムプロパティの抽出は Tensor / AOSP の出力に合わせています。
- **root / `priv-app`（任意）**: `root` モードおよび `priv-app` モードの利用には KernelSU（KernelSU Next を含む）または Magisk が必要です。

## インストール

[GitHub Releases](https://github.com/satotek/cellscope/releases) から最新版をダウンロードしてください。

- **通常（非 root）**: `cellscope-v<version>.apk` をインストールし、起動時に電話と位置情報の権限を許可します。
- **root モード**: KernelSU Manager（または Magisk）で CellScope に `su` を許可します。**その他 → 設定 → 権限と無線の操作 → root モード** からオン / オフを切り替えられます。
- **`priv-app` モード**（いずれかの方法）:
  - **アプリ内（root が必要）**: **その他 → 設定 → 権限と無線の操作 → priv-app モード** から **有効化** → **再起動**。アプリ自身が `/data/adb/modules/cellscope_privapp` にモジュールを書き出します。解除も同じ行から行えます。
  - **手動**: `cellscope-privapp-v<version>.zip` を KernelSU Next Manager（または Magisk）から flash して再起動します。

`priv-app` モジュールが `/system/priv-app` にマウントされる仕組みは [docs/DESIGN.md](docs/DESIGN.md#priv-app-モジュール) を参照してください。

### アップデート

- **アプリ内**: release 版は GitHub Releases を 1 日 1 回確認し、**その他 → アプリ情報** から署名検証済みの更新をインストールできます。debug 版はリリースからの更新に対応していません。
- **KernelSU / Magisk Manager**: release 版モジュールの `module.prop` には `releases/latest/download/update.json` を指す `updateJson` が含まれており、`updateJson` 入りの版を導入したあとはマネージャー側からも新しいリリースを更新として検出できます。release 版のアプリ内 `priv-app` 化で作ったモジュールも同じく `updateJson` を持ちます。

## 権限レベルと取得範囲

root 無しでも動作し、権限段階を上げるほど取得できる情報と無線制御が広がります。通常 `priv-app` は root 端末上の KernelSU / Magisk モジュールとして導入するため、`root` と `priv-app` を併用する構成になります。

| 段階 | 権限・条件 | 取得・利用できる機能 |
| --- | --- | --- |
| 通常 | `READ_PHONE_STATE` + 位置情報 | 接続・近隣セル（NR / LTE / WCDMA / GSM）、RSRP / RSRQ / SINR / CQI / TA、PCI / TAC / ECI / NCI、EARFCN / NR-ARFCN / UARFCN からのバンド・周波数算出、`TelephonyDisplayInfo`（`NR_NSA` / `LTE_CA` 等）、`ServiceState`（EN-DC 可否 / DCNR 制限 / CA 有無 / 推定 NR 状態） |
| root | 上 + `su` | `dumpsys telephony.registry` からの `PhysicalChannelConfig`（PCC / SCC・帯域幅・バンド・PCI）および PDN データ接続詳細（APN / IP / DNS / P-CSCF / MTU / QoS）、IMS 登録状態・経路、`logcat -b radio`、モデム / RIL プロパティ、Wi-Fi・機内モード切替・再登録、アプリ内 `priv-app` モジュール生成、確認なしのアプリ内更新 |
| priv-app | `READ_PRIVILEGED_PHONE_STATE` / `READ_PRECISE_PHONE_STATE` / `MODIFY_PHONE_STATE`（`/system/priv-app` モジュール経由） | イベント駆動の `PhysicalChannelConfigListener`（`dumpsys` ポーリング不要）、VoNR 状態、**ネットワーク種別**（RAT 固定） |

## 制限事項

- **RRC / NAS の L3 メッセージ**: 取得できません。Network Signal Guru のようなツールはモデムの診断インターフェース（Qualcomm DIAG 等）から直接読み取りますが、Pixel 11（Tensor G6、MediaTek モデム）は非対応です。アプリ側では回避できない構造的な制約です。
- **バンド固定・セル固定**: 利用できません。Android に該当する API が無く、`priv-app` モードで制御できるのは RAT 単位の制限（**ネットワーク種別**）までです。

## ソースからのビルド

### ビルド要件

- JDK 17 以上（Gradle デーモンのツールチェーン設定は JVM 21）
- `compileSdk 37.1` が入った Android SDK
- `install.sh` を使う場合は `PATH` 上の `adb`

### コマンド

リポジトリ直下で実行します。

```bash
./install.sh          # debug 版（dev.satotek.cellscope.debug）をビルドして adb install。release 版と共存する
./install.sh release  # release 鍵の版をビルドして adb install。release の priv-app をそのまま更新できる
./make-module.sh      # release APK（app/build/outputs/apk/release/app-release.apk）と dist/cellscope-privapp-v<version>.zip を生成
```

`./install.sh release` と `./make-module.sh` は `-Pcellscope.requireReleaseSigning` を渡すため、リリース署名鍵の設定が必要です。

`make-module.sh` は、リリースのワークフローも実行する `./gradlew :app:packagePrivappModule` を呼ぶだけの薄いラッパーです。`install.sh` は Gradle の `installDebug` / `installRelease` を使うので、接続中のすべての端末にインストールします。1 台に絞るときは `ANDROID_SERIAL` を指定してください。

## 署名とリリース

release 版はリリース鍵、debug 版はマシンごとの debug 鍵で署名します。debug 版は別アプリ（`dev.satotek.cellscope.debug`、ラベル「CellScope Debug」）として入り、アプリ内の `priv-app` 化でも別モジュール（`cellscope_privapp_debug`）になります。debuggable な APK をリリース鍵で署名すると、release 版を上書きして `run-as` でデータを読めてしまうため、鍵を分離しています。

### 署名鍵の設定

- **ローカル設定**: `~/.config/cellscope/keystore.properties` に `storeFile` / `storePassword` / `keyAlias` / `keyPassword` を記載します。別パスを使う場合は `-Pcellscope.signing=<path>` を指定します。
- **鍵が無い環境**: 通常の CI ビルドなど鍵が未設定の環境では、`-Pcellscope.requireReleaseSigning` を付けない限りマシンごとの debug 鍵にフォールバックします。
- **バックアップ**: 鍵を失うと同じアプリとして上書き更新できなくなります。`release.jks` とパスワードはパスワードマネージャー等に保管してください。

### バージョン管理とリリース手順

バージョンは `gradle.properties` の `cellscope.versionName` のみで管理し、`versionCode` は `major * 10000 + minor * 100 + patch` で自動計算されます。

```bash
# gradle.properties の cellscope.versionName を上げてコミットしたあと
git tag v0.2.0 && git push origin v0.2.0
```

`v*` タグの push で [`.github/workflows/release.yml`](.github/workflows/release.yml) が実行されます。

1. タグ名と `cellscope.versionName` の一致、および APK の署名証明書（`CELLSCOPE_CERT_SHA256`）を検証。
2. [`release-notes.sh`](release-notes.sh) で前のタグからの Conventional Commits（`feat` / `fix` / `perf`）からリリースノートを生成。
3. `cellscope-v<version>.apk`、`cellscope-privapp-v<version>.zip`、`changelog.md`、`update.json`（KernelSU / Magisk Manager の `updateJson` 向け）を GitHub Release に公開。

CI の署名情報は GitHub Environment `release`（`v*` タグからのみ利用可）に置いています。
- **Secrets**: `CELLSCOPE_KEYSTORE_BASE64`、`CELLSCOPE_KEYSTORE_PASSWORD`、`CELLSCOPE_KEY_ALIAS`、`CELLSCOPE_KEY_PASSWORD`
- **Variable**: `CELLSCOPE_CERT_SHA256`

ワークフロー内の GitHub Actions はすべてコミット SHA で固定しています。

## ドキュメント

- [docs/DESIGN.md](docs/DESIGN.md) — 構成、各画面の実装メモ、Android telephony の落とし穴。

## ライセンス

MIT — [LICENSE](LICENSE)。第三者ソフトウェアおよびデータの権利表記は [THIRD_PARTY.md](THIRD_PARTY.md) を参照してください。地図タイルは © OpenStreetMap contributors（ODbL）です。
