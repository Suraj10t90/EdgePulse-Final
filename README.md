# EdgePulse

EdgePulse is an Android app that measures, records and exports network and device telemetry in real time. It is built for field and lab work on cellular and Wi-Fi networks: watching the radio link, measuring latency to a server of your choice, and capturing sessions for later analysis.

## What it measures

| Group | Metrics |
|---|---|
| Throughput | Downlink, uplink and combined traffic rate from the kernel byte counters |
| Latency | Round-trip time, jitter, median, 95th percentile, estimated one-way delay and probe loss, against a configurable target (TCP handshake or ICMP echo) |
| Cellular radio | RSRP, RSRQ, SINR, RSSI, SS-RSRP, SS-RSRQ, SS-SINR, CQI, ASU, timing advance, band, frequency, bandwidth, subcarrier spacing, PCI, plus operator, PLMN, TAC, cell ID, ARFCN and SA/NSA mode |
| Wi-Fi | RSSI, link rate, channel frequency, SSID and Wi-Fi generation |
| Device | CPU load, GPU load, battery level and temperature, memory, storage, IP address |

A reading that cannot be measured is recorded as missing. Values are never substituted.

Some quantities are limited by what Android exposes, and the app says so where it applies:

- **CPU load** uses kernel counters where readable. On current Android versions they are not, so the value is the average clock-scaling level across cores.
- **GPU load** is available only on chipsets whose driver exposes it to apps (Adreno and some Mali devices).
- **NR subcarrier spacing** is the standard value for the band, because the configured numerology is not exposed.
- **One-way delay** is half the round-trip time and assumes a symmetric path.

## Features

- **Live dashboard** with a chart per metric, quality indication, and cards you can reorder, hide and inspect.
- **Session recording** in a foreground service. Readings are written to the database as they arrive, so a session survives the app being closed or killed.
- **Recycle bin**: deleting a session can be undone on the spot, and deleted sessions stay restorable for 30 days.
- **Glass interface**: floating controls bend and reveal the live screen behind them (Android 13 and later; earlier versions fall back to blur or a plain pane).
- **Export** to CSV, JSON or a PDF report, saved to `Downloads/EdgePulse` or shared to another app.
- **Local HTTP API** for pulling live readings over the network, protected by a bearer token.
- **FTP upload**, on demand or automatically while recording.
- **Latency probe** to any host and port, optionally forced over cellular or Wi-Fi regardless of the default route.

## Requirements

- Android 10 (API 29) or later
- JDK 17 and the Android SDK (platform 35) to build

## Build

```sh
./gradlew :app:assembleDebug        # build a debug APK
./gradlew :app:testDebugUnitTest    # run the unit tests
./gradlew :app:installDebug         # install on a connected device
```

The debug APK is written to `app/build/outputs/apk/debug/`.

A signed release build reads its keystore from the environment, so no key material is stored in the repository:

```sh
export EDGEPULSE_KEYSTORE=/path/to/release.jks
export EDGEPULSE_KEYSTORE_PASSWORD=...
export EDGEPULSE_KEY_ALIAS=...
export EDGEPULSE_KEY_PASSWORD=...
./gradlew :app:assembleRelease
```

## Permissions

| Permission | Why |
|---|---|
| Location | Android only reports the serving cell, band and Wi-Fi network name to apps that hold it. EdgePulse does not read or store the device's position. |
| Phone state | Reports the data network type (LTE, 5G). |
| Notifications | Shows the ongoing notification while a session is recording. |

The app works without the first two, with cellular readings limited to signal strength.

## Local HTTP API

Enable it under **Remote › Local API**. The server runs while EdgePulse is open or recording.

| Endpoint | Returns |
|---|---|
| `GET /api/v1/status` | App version, device ID, recording state |
| `GET /api/v1/latest` | The most recent reading |
| `GET /api/v1/samples?n=50&since=<epoch_ms>` | Up to `n` recent readings (1 to 1000), optionally only those newer than `since` |
| `GET /logs?n=50` | Recent readings using the field names of EdgePulse 1.x |

Send the token as `Authorization: Bearer <token>` or as a `token` query parameter:

```sh
curl -H "Authorization: Bearer <token>" "http://<phone-ip>:8080/api/v1/samples?n=20"
```

Adding `device_id=<id>` makes the request fail with 403 unless it matches the phone's device ID, which guards against querying the wrong handset. `host_id=<name>` is recorded in the access log.

HTTP and FTP are unencrypted. Use them on networks you trust.

## Export formats

- **CSV**: one row per reading. Columns are the metrics selected in Settings, named with their unit (`rtt_ms`, `rsrp_dbm`), followed by cell identity columns. Timestamps are ISO 8601 with offset and epoch milliseconds.
- **JSON**: a single document with session details and every field of every reading.
- **PDF**: a report with per-metric minimum, mean and maximum, and time-series charts.

Recordings always store every measurement, whatever is selected for display, so the selection can be changed after the fact.

## Project layout

```
app/src/main/java/io/edgepulse/
  model/       Sample (one reading) and the Metric catalogue
  telemetry/   Collectors for radio, Wi-Fi, link, device; latency prober; TelemetryEngine
  data/        Room database, session repository, settings store
  recording/   Recorder and the foreground service
  export/      CSV, JSON and PDF writers
  remote/      HTTP server and FTP client
  ui/          Compose screens, components and theme
app/src/main/res/font/   Geist and Geist Mono (SIL Open Font License; see licenses/)
app/src/test/  Unit tests
```

`TelemetryEngine` is owned by the application, not a screen. It produces one reading per interval while the UI is visible or a recording is running; the recorder, HTTP server and UI all consume the same stream.
