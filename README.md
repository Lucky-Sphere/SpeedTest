# LYL SpeedTest

A native Android speed test for mobile networks. Built as a single-activity Java app with zero third-party dependencies — the APK is only ~29 KB.

- **App name:** LYL SpeedTest
- **Package:** `com.luckysphere.speedtest`
- **Version:** 1.2 (versionCode 3)
- **Min Android:** 11 (API 30) · **Target:** Android 16 (API 36)

## Features

- **Live speed dial** — gradient gauge that updates in real time during the download and upload phases (logarithmic 0–100 Mbps scale).
- **Connection panel** — operator, network type badge (LTE / 5G NR / …), and signal chips: RSRP, RSRQ, SNR, band, bars, data SIM.
- **Result card** — Download, Upload, Ping, Jitter, date/time of the test, data used, and server location.
- **Light on data** — short phases and hard byte caps (see below). A full test on a slow 4G link uses only ~5 MB.
- **No logs, no files** — nothing is written to the phone; results live on screen only. Any cache/temp folders are wiped on start and after every test.

| Idle | Testing | Result |
|---|---|---|
| ![Idle](docs/screenshots/1-idle.png) | ![Live](docs/screenshots/2-live.png) | ![Result](docs/screenshots/3-result.png) |

## How it measures

All traffic goes from the phone over its own connection (Wi‑Fi or mobile data) to Cloudflare's public speed-test endpoints.

| Phase | Endpoint | Method |
|---|---|---|
| Latency / jitter | `https://speed.cloudflare.com/__down?bytes=1000` | 1 warm-up probe discarded, then 6 fresh HTTPS requests timed to first byte. Jitter = mean absolute difference between consecutive samples. |
| Download | `https://speed.cloudflare.com/__down?bytes=50000000` | 4 parallel streams, 600 ms warm-up excluded, 5 s measurement window, stops early after 25 MB transferred. |
| Upload | `https://speed.cloudflare.com/__up` | Sequential fixed-length POSTs for 5 s (max 8 MB). A payload is counted only after the server confirms it with HTTP 200. Chunk size adapts between 16 KB and 1 MB to the link speed. |

Server location is decided by Cloudflare's anycast routing (nearest edge to the carrier). The app does not pick a server; the `server` line in the result card shows the Cloudflare colo/city when available.

### Test profile

| Setting | Value |
|---|---|
| Ping samples | 6 (+ 1 warm-up) |
| Download window / warm-up / cap | 5 s / 0.6 s / 25 MB |
| Upload window / cap | 5 s / 8 MB |
| Parallel download streams | 4 |
| Typical duration | ~12–15 s |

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

# optional: pre-grant the permissions used for signal stats (otherwise the app asks at first launch)
adb shell pm grant com.luckysphere.speedtest android.permission.ACCESS_FINE_LOCATION
adb shell pm grant com.luckysphere.speedtest android.permission.READ_PHONE_STATE
adb shell am start -n com.luckysphere.speedtest/.MainActivity
```

## Permissions

| Permission | Why |
|---|---|
| `INTERNET` | Run the speed test |
| `ACCESS_NETWORK_STATE` | Detect whether the active network is mobile data |
| `ACCESS_FINE_LOCATION` | Required by Android to read LTE/5G cell signal strength and band |
| `READ_PHONE_STATE` | Required by Android to read the current data network type |

If Location/Phone permissions are denied, the app still works; the signal chips simply show "Signal info unavailable".

## Project layout

```
AndroidManifest.xml
java/com/luckysphere/speedtest/
  MainActivity.java     test engine, network/signal info, programmatic UI
  GaugeView.java        Canvas-drawn speed dial
res/
  drawable/ic_launcher_foreground.xml
  mipmap-anydpi-v26/ic_launcher.xml
  values/{strings,colors,themes}.xml
build.ps1               aapt2 + javac + d8 + zipalign + apksigner build script
docs/screenshots/       app screenshots
```
