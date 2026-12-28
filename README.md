English | [日本語](README.ja.md)

# CellScope

CellScope is a native Android cellular radio monitor built with Kotlin and Jetpack Compose (Material 3 Expressive). Primarily targeting Pixel 11 (Tensor G6), it is designed for network enthusiasts and engineers who want NetMonster-style radio telemetry pushed as far as the device allows across three privilege tiers: normal, root, and `priv-app`.

## Features

- **Home**: Serving cell metrics (RSRP, RSRQ, SINR, CQI, TA, PCI, TAC, ECI, NCI, band, frequency), carrier aggregation (`LTE nCC + NR mCC`, bandwidth), and network state (NR state, EN-DC, IMS, VoNR).
- **Customisable Home**: Long-press Home to drag cards into order, hide them, and choose what the serving, network, and neighbour cards show.
- **Dual-SIM**: SIM tabs on **Home** plus an **Other SIM** card with the standby line's RSRP, RSRQ, SINR, band, PCI, TA distance, and neighbours. Standby SIMs are rescanned every 5 s, so their figures stay current without another monitoring app running.
- **Cells**: All visible serving, secondary serving, and neighbour cells, filterable by RAT.
- **Signal**: Serving and neighbour RSRP, RSRQ, and SINR charts over 1–60 min windows with cell-change markers, swipe/pinch time navigation, a recent RSRP track map (OpenStreetMap), and a tap-to-inspect detail sheet with a scrub cursor and landscape fullscreen view.
- **Traffic**: Live mobile throughput and ping RTT charts, NDT7 speed tests (M-Lab or custom server), test history, and CSV export.
- **Stats** (**More → Stats**): Time-weighted RAT/band share, signal-quality distribution, CA ratios, and throughput/RTT aggregates.
- **Site and cell records** (**Cells → Sites / Cells**): On-device ledger of every site and cell each SIM has connected to. Filter by carrier, RAT, or band, sort by distance, strength, or use, see new finds per day, name sites, open any day a site was used on the map, and export KML, GeoJSON, or CSV.
- **Logs** (**More → Logs**): Simultaneous CSV and JSONL recording, log **Replay** with pinch-to-zoom, an RSRP-colored drive map (OpenStreetMap), and import of logs from other devices.
- **Snapshots** (**More → Snapshots**): Captures and shares a summary card image with an OpenStreetMap map of the current location (also saved to `Pictures/CellScope/` for gallery apps such as Google Photos).
- **Backup** (**More → Backup**): Exports and restores all logs, snapshots, the visited-cell ledger, and settings in a single `.zip` archive. Can also do so by itself once a week, into a folder you choose.
- **PiP and Overlay HUD**: Persistent serving/throughput HUD over other apps via picture-in-picture or a draggable overlay, plus a **CellScope HUD** Quick Settings tile.
- **Radio control** (**More → Settings → Privileges and radio control**): **Network type** (RAT lock: `Auto`, `5G+4G`, `5G` SA, `4G`, `4G+3G`, `3G`, requiring `priv-app`), plus **Wi-Fi**, **Airplane mode**, and **Re-register** toggles (requiring root). A **Network type** Quick Settings tile cycles the main presets (`Auto`, `5G+4G`, `5G`, `4G`).
- **Settings** (**More → Settings**): Grouped by task (Appearance, Home and notifications, Measurement, Recording & storage, Privileges and radio control) with search that jumps to the matching row. Signal-colour thresholds can be set by hand, and the ongoing notification's figures are chosen against a live preview.
- **In-app updates** (**More → About**): Checks GitHub Releases once a day, displays release notes, verifies the APK signing certificate, and installs silently via root (rewriting the `priv-app` module as well when active) or through the system package installer without root.
- **UI and display**: English and Japanese, **System / Light / Dark / Black** (AMOLED) themes with dynamic colors or preset accents (including Graphite and four pastel palettes that tint the background in both light and dark), adaptive navigation (bottom bar on phones, navigation rail on wide or landscape windows), and an animated splash screen.

## Requirements

- **Android**: Android 14 or later (`minSdk 34`, `targetSdk 37`).
- **Permissions**: Phone (`READ_PHONE_STATE`) and Location (`ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION`) are required by Android to read cell identifiers. Overlay HUD requires "Display over other apps".
- **Device notes**: Built and tested primarily on Pixel 11 (Tensor G6). Standard Android telephony features work on other Android 14+ devices; root probes and modem property filters are tuned around Tensor / AOSP output.
- **Root / `priv-app` (optional)**: KernelSU (including KernelSU Next) or Magisk for `root` and `priv-app` tiers.

## Installation

Download the latest release assets from [GitHub Releases](https://github.com/satotek/cellscope/releases):

- **Normal (no root)**: Install `cellscope-v<version>.apk` and grant Phone and Location permissions on launch.
- **Root mode**: Grant `su` permission to CellScope in KernelSU Manager (or Magisk). Root mode can be toggled under **More → Settings → Privileges and radio control → Root mode**.
- **`priv-app` mode** (choose either method):
  - **In-app (requires root)**: Open **More → Settings → Privileges and radio control → priv-app mode**, tap **Enable**, then **Reboot**. CellScope writes the module directly to `/data/adb/modules/cellscope_privapp`. You can remove it from the same row.
  - **Manual**: Flash `cellscope-privapp-v<version>.zip` in KernelSU Next Manager (or Magisk) and reboot.

See [docs/DESIGN.md](docs/DESIGN.md#priv-app-モジュール) for how the `priv-app` module mounts into `/system/priv-app`.

### Updates

- **In-app**: Release builds check GitHub Releases once a day and install verified updates from **More → About**. Debug builds cannot update from releases.
- **KernelSU / Magisk Manager**: Release modules set `updateJson` to `releases/latest/download/update.json`, so KernelSU and Magisk Manager automatically detect new releases once a build containing `updateJson` is installed. Modules generated in-app by a release build include the same `updateJson`.

## Privilege tiers

CellScope runs without root and unlocks additional telemetry and controls at higher privilege tiers. In practice, `priv-app` is installed via KernelSU/Magisk on a rooted device, so `root` and `priv-app` are normally used together.

| Tier | Permissions / requirements | What it unlocks |
| --- | --- | --- |
| `normal` | `READ_PHONE_STATE` + Location | Serving and neighbour cells (NR, LTE, WCDMA, GSM); RSRP, RSRQ, SINR, CQI, TA; PCI, TAC, ECI, NCI; EARFCN / NR-ARFCN / UARFCN to band and frequency; `TelephonyDisplayInfo` (`NR_NSA`, `LTE_CA`, etc.); `ServiceState` flags (EN-DC availability, DCNR restricted, CA status, derived NR state) |
| `root` | Above + `su` | `dumpsys telephony.registry` parsing for `PhysicalChannelConfig` (PCC/SCC, bandwidth, band, PCI) and PDN data calls (APN, IP, DNS, P-CSCF, MTU, QoS); IMS registration and transport; `logcat -b radio`; modem/RIL properties; Wi-Fi, Airplane mode, and Re-register controls; in-app `priv-app` module installer; silent in-app updates |
| `priv-app` | `READ_PRIVILEGED_PHONE_STATE`, `READ_PRECISE_PHONE_STATE`, `MODIFY_PHONE_STATE` (via `/system/priv-app` module) | Event-driven `PhysicalChannelConfigListener` (no `dumpsys` polling), VoNR state, **Network type** (RAT lock) |

## Limitations

- **RRC / NAS Layer 3 messages**: Not available. Tools such as Network Signal Guru read these directly from a modem diagnostic interface (e.g., Qualcomm DIAG), which is not exposed on Pixel 11 (Tensor G6 with a MediaTek modem). This is a hardware/platform constraint that an app cannot bypass.
- **Band locking and cell locking**: Not available. Android provides no API for band or cell locks, only RAT-level restrictions (`Network type` in `priv-app` mode).

## Building from source

### Build prerequisites

- JDK 17+ (the Gradle daemon toolchain targets JVM 21)
- Android SDK with `compileSdk 37.1`
- `adb` on `PATH` when using `install.sh`

### Commands

Run from the repository root:

```bash
./install.sh          # Build and adb-install the debug app (dev.satotek.cellscope.debug); coexists with release
./install.sh release  # Build and adb-install the release-signed app; updates a release priv-app in place
./make-module.sh      # Build app/build/outputs/apk/release/app-release.apk and dist/cellscope-privapp-v<version>.zip
```

Both `./install.sh release` and `./make-module.sh` pass `-Pcellscope.requireReleaseSigning` and require a configured release signing key.

`make-module.sh` is a thin wrapper around `./gradlew :app:packagePrivappModule`, the task the release workflow runs. `install.sh` uses Gradle's `installDebug` / `installRelease`, which install to every attached device; set `ANDROID_SERIAL` to pick one.

## Signing and release

Release builds use the release key, while debug builds use the per-machine debug key and install as a separate package (`dev.satotek.cellscope.debug`, label `CellScope Debug`) with its own `priv-app` module (`cellscope_privapp_debug`). Keys are kept separate so a debuggable APK can never overwrite a release install and expose its private data through `run-as`.

### Signing configuration

- **Local keystore config**: Place `storeFile`, `storePassword`, `keyAlias`, and `keyPassword` in `~/.config/cellscope/keystore.properties`, or pass `-Pcellscope.signing=<path>`.
- **Fallback**: When no release key is configured (for example, in standard CI builds), Gradle falls back to the per-machine debug key unless `-Pcellscope.requireReleaseSigning` is passed.
- **Backup**: Back up `release.jks` and its passwords (for example, in a password manager). Losing the release key makes in-place updates impossible.

### Versioning and release workflow

The version is defined in one place: `cellscope.versionName` in `gradle.properties`. `versionCode` is calculated automatically as `major * 10000 + minor * 100 + patch`.

To publish a release:

```bash
# After updating cellscope.versionName in gradle.properties and committing
git tag v0.2.0 && git push origin v0.2.0
```

Pushing a `v*` tag triggers [`.github/workflows/release.yml`](.github/workflows/release.yml):

1. Verifies that the tag matches `cellscope.versionName` and that the built APK is signed with the certificate matching `CELLSCOPE_CERT_SHA256`.
2. Generates release notes using [`release-notes.sh`](release-notes.sh) from Conventional Commits (`feat`, `fix`, `perf`) since the previous tag.
3. Publishes a GitHub Release with `cellscope-v<version>.apk`, `cellscope-privapp-v<version>.zip`, `changelog.md`, and `update.json` (used by KernelSU and Magisk Manager via `module.prop`'s `updateJson`).

CI signing credentials live in the GitHub `release` environment (restricted to `v*` tags):
- **Secrets**: `CELLSCOPE_KEYSTORE_BASE64`, `CELLSCOPE_KEYSTORE_PASSWORD`, `CELLSCOPE_KEY_ALIAS`, `CELLSCOPE_KEY_PASSWORD`
- **Variable**: `CELLSCOPE_CERT_SHA256`

All GitHub Actions in the workflows are pinned by commit SHA.

## Documentation

- [docs/DESIGN.md](docs/DESIGN.md) — Architecture, per-screen implementation notes, and Android telephony pitfalls (Japanese).

## License

MIT — see [LICENSE](LICENSE). Third-party software and data notices are listed in [THIRD_PARTY.md](THIRD_PARTY.md). Map tiles are © OpenStreetMap contributors (ODbL).
