# LYL SpeedTest

A native Android speed test for mobile and Wi‑Fi networks. Built as a single-activity Java app with zero third-party dependencies — the APK is only ~50 KB.

- **App name:** LYL SpeedTest
- **Version:** 2.0 (versionCode 11)
- **Min Android:** 11 (API 30) · **Target:** Android 16 (API 36)

## Features

- **Live graphs** — three large, separate charts stacked in the test card: **download on top** (green), **upload in the middle** (purple), and **ping & jitter below** (ping in blue, jitter in amber on one combined chart, y-axis in ms). Each graph has its own timeline and auto-scaled y-axis (throughput charts in Mbps, switching to Gbps from 1000 Mbps), gradient fill, pulsing live dot, and live numeric read-outs in its header (speeds switch to Gbps from 1000 Mbps; ping and jitter in ms). Each chart runs during its phase, freezes at the end of that phase and then shows the whole phase. Drawn in memory only.
- **Connection mode detection** — header pill shows the active network: `MOBILE DATA`, `WI-FI`, `HOTSPOT`, `ETHERNET`, `VPN` or `OFFLINE`. The connection card adapts to the mode:
  - **Mobile data** — operator, network type (for example LTE or 5G NR), RSRP, RSRQ, SNR/band chips, bars, data SIM.
  - **Wi‑Fi** — SSID, Wi‑Fi generation (Wi‑Fi 4/5/6/7), RSSI, band (2.4 / 5 / 6 GHz) and link speed.
  - **Hotspot / tethering** — on Android 16 (API 36+) the app listens to the public `TetheringManager` callback, so an active Wi‑Fi hotspot, USB or Bluetooth tether is flagged as `HOTSPOT` with the upstream connection still shown (e.g. LTE + signal). On older Android versions the app still reports the underlying mobile/Wi‑Fi/Ethernet link.
- **Dual SIM / eSIM detection** — the connection card lists every active SIM subscription in a `SIM CARDS` section. With two or more active lines it is badged `DUAL SIM`; each tile shows the slot, carrier name, physical SIM or eSIM, network type (for example LTE or 5G NR), RSRP and signal bars, plus its role (`DATA`, `VOICE`, `DATA + VOICE` or `STANDBY`). The default data line is highlighted in green, and the section stays visible on Wi‑Fi as well.
- **Signal strength scale** — a five-band bar from `VERY POOR` to `EXCELLENT` with the dBm range of each band; the band matching the current reading is highlighted and named next to the scale, so a raw value like −111 dBm is instantly readable as very poor.
- **Bufferbloat grade** — tiny 1 KB probes fired during download and upload measure loaded latency; the worst loaded latency is compared with idle ping and graded A–F. The test card shows a colour-coded A–F scale with the added-latency range of each grade (`<30` … `≥400` ms), marked `BEST · low lag` to `WORST · high lag`, with the achieved grade highlighted.
- **Use-case verdict lights** — instead of a text verdict, a row of five LED indicators shows at a glance how the connection handles **HD Video**, **Browsing**, **Social Media**, **Calls** and **Gaming**: green = *Smooth*, amber = *Fair*, red = *Poor*. Each light is worked out from the measured download/upload speed, idle ping, jitter and bufferbloat grade (see the table below). All lights stay dark until a test finishes.
- **One test card, button in between** — the screen reads top to bottom as **connection card → START TEST / TEST AGAIN button → result card**. The connection card holds the network info, signal scale and SIM details. The button sits between the two cards as a normal full-width button with the progress line above it. Below it, the test card holds status and date/time at the top, then the download, upload and ping & jitter graphs. The verdict lights, bufferbloat box with grade scale, a data-used box (download and upload MB for the test) and the server line stay hidden until a test finishes and then appear below the graphs in the same card. There is no separate result card or stat tiles; the final download, upload, ping and jitter values are shown in the graph headers (speeds in Gbps from 1000 Mbps). When a test finishes the page glides down to the results; after scrolling back up, the button reads `TEST AGAIN`.
- **Light on slow links, speed-adaptive on fast ones** — short phases and byte caps. Slow links stay on the small base caps (25 MB download, 8 MB upload); when the measured rate is high the budget grows so a full measurement window fits, up to a hard ceiling (500 MB download, 250 MB upload). A slow test uses ~5–33 MB; a gigabit test can use a few hundred MB (see the table below).
- **No logs, no files** — nothing is written to the phone; results live on screen only. Any cache/temp folders are wiped on start and after every test.

## How it measures

All traffic goes from the phone over its own connection (Wi‑Fi or mobile data) to Cloudflare's public speed-test endpoints.

| Phase | Endpoint | Method |
|---|---|---|
| Latency / jitter | `https://speed.cloudflare.com/__down?bytes=1000` | 1 warm-up probe discarded, then 6 fresh HTTPS requests timed to first byte. Jitter = mean absolute difference between consecutive samples. Each sample and the running jitter are plotted live on the ping & jitter graph. |
| Download | `https://speed.cloudflare.com/__down?bytes=50000000` | 4 parallel streams, 600 ms warm-up excluded (capped at 40 MB), measurement window up to 5 s. Starts with a 25 MB budget that grows with the measured rate to fit a 2 s window, hard ceiling 500 MB. |
| Upload | `https://speed.cloudflare.com/__up` | Fixed-length POSTs confirmed with HTTP 200, 400 ms chunk-ramp warm-up excluded, window up to 5 s. One stream below 100 Mbps download, 4 parallel streams from 100 Mbps. Starts with an 8 MB budget that grows with the measured rate to fit a 2 s window, hard ceiling 250 MB. POST size adapts between 16 KB and 16 MB. |
| Loaded latency | `https://speed.cloudflare.com/__down?bytes=1000` | During both the download and the upload window, a 1 KB probe is fired every ~150 ms (1.2 s timeout each) while the streams are active. Mean time to first byte is compared with the idle ping. |

Server location is decided by Cloudflare's anycast routing (nearest edge to the carrier). The app does not pick a server; the `server` line in the test card shows the Cloudflare colo/city when available.

### Bufferbloat grading

`added latency = worst loaded latency (download or upload) − idle ping average`

| Grade | Added latency | Meaning |
|---|---|---|
| A | < 30 ms | Low latency under load |
| B | 30–59 ms | Slight increase under load |
| C | 60–99 ms | Noticeable increase under load |
| D | 100–199 ms | High latency under load |
| E | 200–399 ms | Very high latency under load |
| F | ≥ 400 ms | Severe latency under load |

A probe that hits the 1.2 s timeout is counted at the timeout value and marked with `≥`, so a saturated link that cannot answer still shows up as high loaded latency instead of disappearing from the average. If the idle baseline or all loaded probes fail, bufferbloat is shown as "Not graded" and the use-case lights are still set from the other metrics.

### Signal quality bands

RSRP on mobile data (dBm):

| Band | Range |
|---|---|
| Excellent | ≥ −80 |
| Good | −90 … −81 |
| Fair | −100 … −91 |
| Poor | −110 … −101 |
| Very poor | ≤ −111 |

Wi‑Fi RSSI (dBm):

| Band | Range |
|---|---|
| Excellent | ≥ −50 |
| Good | −60 … −51 |
| Fair | −70 … −61 |
| Poor | −80 … −71 |
| Very poor | ≤ −81 |

### Use-case indicators

Each of the five verdict lights is graded green (*Smooth*), amber (*Fair*) or red (*Poor*):

| Indicator | Smooth (green) | Fair (amber) | Poor (red) |
|---|---|---|---|
| HD Video | ↓ ≥ 10 Mbps, bufferbloat not F | ↓ ≥ 5 Mbps | slower or severe bufferbloat |
| Browsing | ↓ ≥ 3 Mbps and ping ≤ 250 ms | ↓ ≥ 1 Mbps and ping ≤ 500 ms | slower or higher ping |
| Social Media | ↓ ≥ 5 Mbps, ↑ ≥ 1 Mbps, ping ≤ 300 ms | ↓ ≥ 2 Mbps, ↑ ≥ 0.3 Mbps | slower |
| Calls | ping ≤ 80 ms, jitter ≤ 30 ms, ↑ ≥ 1.5 Mbps, bufferbloat A/B | ping ≤ 200 ms, jitter ≤ 60 ms, ↑ ≥ 0.5 Mbps, bufferbloat not F | higher latency, jitter or weak upload |
| Gaming | ping ≤ 60 ms, jitter ≤ 25 ms, bufferbloat A/B | ping ≤ 200 ms, jitter ≤ 50 ms, bufferbloat not F | higher latency or jitter |

If the idle ping could not be measured, Calls and Gaming show red; Browsing and Social Media are then judged on speed only. If a test cannot complete, the lights are replaced by a short failure message.

### Test profile

| Setting | Value |
|---|---|
| Ping samples | 6 (+ 1 warm-up) |
| Download window / warm-up | 5 s max / 0.6 s (40 MB cap) |
| Download data budget | 25 MB base → rate × 2 s window → 500 MB ceiling |
| Upload window / warm-up | 5 s max / 0.4 s (40 MB cap) |
| Upload data budget | 8 MB base → rate × 2 s window → 250 MB ceiling |
| Parallel streams | 4 download; 1 upload below 100 Mbps download, 4 upload from 100 Mbps |
| Loaded-latency probes | 1 KB every ~150 ms during download and upload |
| Live graphs | Three separate charts (download, upload, ping & jitter); 8 s scrolling window, ~5 samples/s, whole phase shown when finished |
| Typical duration | ~8–15 s |

### Adaptive data budget

| Link speed | Download data (approx.) | Upload data (approx.) |
|---|---|---|
| 10 Mbps | ~6 MB (5 s window) | ~3 MB (5 s window) |
| 40 Mbps | ~25 MB | ~8 MB |
| 100 Mbps | ~32 MB | ~28 MB |
| 120 Mbps | ~39 MB | ~34 MB |
| 500 Mbps | ~160 MB | ~135 MB |
| 1 Gbps | ~290 MB | ~250 MB |
| 2 Gbps and above | up to ~500 MB (shorter window) | up to ~250 MB (shorter window) |

Above roughly 105 Mbps download / 34 Mbps upload the budget grows with the measured rate; below that the base caps apply unchanged. The ceilings bound the worst case on a very fast link.

## Building

Requirements:

- JDK 17 (only `javac`, `jar`, `keytool` are used)
- Android SDK command-line tools with `platforms;android-36` and `build-tools;36.0.0`
- PowerShell 5+ (Windows)

No Gradle or Android Studio project is needed; `build.ps1` drives `aapt2`, `javac`, `d8`, `zipalign` and `apksigner` directly:

```powershell
# toolchain (once)
sdkmanager "platforms;android-36" "build-tools;36.0.0"

# build (defaults: -Sdk C:\Android\sdk -OutName LYL-SpeedTest.apk)
.\build.ps1 -Sdk C:\Android\sdk
```

Output: `LYL-SpeedTest.apk` (signed with a local self-signed key, APK Signature Scheme v3).

The signing keystore (`lyl-speedtest.jks`) is generated on first build and is **not** committed to the repository. Pass `-StorePass` to use your own password.

### Install on a connected phone

```powershell
adb install -r .\LYL-SpeedTest.apk
```

Then open **LYL SpeedTest** from the app drawer. On first launch the app asks for Location and Phone permissions; grant them to see cell signal details and the connected Wi‑Fi name.

## Permissions

| Permission | Why |
|---|---|
| `INTERNET` | Run the speed test |
| `ACCESS_NETWORK_STATE` | Detect the active network type and, on Android 16+, receive hotspot/tethering state from `TetheringManager` |
| `ACCESS_FINE_LOCATION` | Required by Android to read LTE/5G cell signal strength and band, and to read the connected Wi‑Fi SSID |
| `READ_PHONE_STATE` | Required by Android to read the current data network type, the active SIM / eSIM subscriptions, their roles and per-SIM signal |

If Location/Phone permissions are denied, the app still works; the signal chips simply show "Signal info unavailable" and the Wi‑Fi name falls back to "Wi‑Fi network".

## Project layout

```
AndroidManifest.xml
MainActivity.java     test engine, bufferbloat probes, use-case verdict logic, network/signal info, SIM/eSIM details, programmatic UI
GraphView.java        live chart (single- or two-trace; instances for download, upload and ping & jitter)
LedView.java          LED indicator light used by the use-case verdict lights
TetherMonitor.java    hotspot/tether detection via TetheringManager (Android 16+ only)
res/                  launcher icon and theme resources
build.ps1             aapt2 + javac + d8 + zipalign + apksigner build script
```
