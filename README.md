# ZeekrUnleashed Car

[![Latest release](https://img.shields.io/github/v/release/danielnzlz01/zeekr-unleashed-car?label=version&sort=semver)](https://github.com/danielnzlz01/zeekr-unleashed-car/releases/latest) · [⬇ Download Latest APK](https://github.com/danielnzlz01/zeekr-unleashed-car/releases/latest) · [🧪 Rolling Dev Builds](https://github.com/danielnzlz01/zeekr-unleashed-car/releases/tag/dev-latest) · [Companion Phone App (`ZeekrUnleashed`)](https://github.com/danielnzlz01/zeekr-unleashed) · [Feature Guide](docs/FORK_FEATURES.md) · [Credits & License (`NOTICE.md`)](NOTICE.md)

**ZeekrUnleashed Car** is an enhanced head-unit companion, 4-camera dashcam, AR-HUD, and vehicle automation suite for the **ZEEKR 7X**. Built on [**Zeekr Shortcut**](https://github.com/dts88/zeekr-shortcut-car) by **dts88** (GPL-3.0) and engineered to pair over **Bluetooth RFCOMM**, **Wi-Fi**, and **`ntfy`** with [**ZeekrUnleashed**](https://github.com/danielnzlz01/zeekr-unleashed) on your Android phone.

> **Disclaimer:** Independent, unofficial third-party software. Not affiliated with, endorsed by, or supported by ZEEKR, Geely, or ECARX. Always prioritize actual road conditions while driving. Use at your own risk.

---

## What ZeekrUnleashed Car Adds on Top of Upstream Zeekr Shortcut

### 🔗 Self-Healing Phone ↔ Car Bridge (BT RFCOMM + Encrypted `ntfy`)
- **Direct Bluetooth RFCOMM bridge** for instant, zero-cellular-data telemetry, command execution, live dashcam USB clip streaming/trimming, 4-camera **Park Memo** snapshots, and compressed diagnostics (`diag_json`).
- **Automatic `ntfy` fallback + ZUE2 E2E Encryption:** When away from the car, all remote commands, telemetry replies, Sentry/USB photos, automated **Parked/Charging Snapshots (`park_snap`)**, Valet Guard alerts, and WAV clips are authenticated & encrypted with **AES-256-GCM (`ZUE2`)** (auto-strict once paired via BT or QR `?k=`).
- **Layer 2 Safety Interlocks:** Enforces parked-only remote entry (doors/windows/trunk), a 30s entry freshness window, and high-priority tamper alerts after 3+ rejected attempts.
- **Zero-drain wake reliability** surviving overnight head-unit sleep cleanly.

### 🕶️ Windshield AR-HUD & Radxa BT HUD (`tools/radxa-bt-hud`)
- Native **Mirror HUD** and **BT HUD (Radxa)** modes with independent geometry, pan, scale, crop, and day/night brightness presets synced directly from `ZeekrUnleashed` on your phone.
- Includes the cross-compiled ARM64 **`radxa-bt-hud-arm64`** companion binary automatically published alongside every release for offline 2-button OTA updates from the phone.

### 🎙️ Car-Mic Jarvis Voice Capture
- Floating cabin mic overlay with tuned **VAD + AGC** captures your voice directly inside the 7X and hands off to **Jarvis** (Gemini) on `ZeekrUnleashed`, displaying live captions on the head unit and executing multi-step car commands locally.

### 🎛️ Extended 7X Vehicle Controls, Cabin Comfort & Synced Automations
- **Synced Drive Profiles** (steering, suspension, regen, brake assistance with deferred apply), exact factory window venting, charge-port polling, and **Valet Guard** monitoring.
- **Smart Climate Handoff & Cabin Comfort:** **Ready-to-Drive** parked Fan Level 9 pre-cool boost with seamless drive handoff, **Air Recirculation Keeper** (maintains recirc when A/C toggles off), plus automatic seat ventilation/heating, steering-wheel heat, and seat massage routines.
- **Solar Auto-Sunshade & Offline Underground Auto-Sentry:** Uses phone-synced solar elevation/GPS rules and **Trusted Areas** (including covered-zone skip) so Auto-Sentry and sunshade protections keep working even with zero cellular signal underground.
- **Dual-Stage Sentry Deterrence (`DeterAudioStore`):** Independent **Tier 3 Alert** and **Tier 4 Alarm** sound/voice/lights profiles playing preloaded offline WAV clips over the car's exterior speaker.
- **Read-Only Synced Settings Dashboard:** Visual confirmation of all 8 phone-synced automation categories under **Settings → Places & Automation**.
- **Local Trip & Charge Recorder** synced automatically to your phone's Trackers tab.

### 💾 Complete USB Settings Backup & Restore
- **Settings → System → Settings Backup** exports a single self-contained `zeekr_settings_<timestamp>.json` onto your USB drive (`EVCam_Log/`) covering **all** upstream camera/profile settings *plus* fork stores (AR-HUD presets, solar Auto-Sunshade & Trusted Areas state, synced car config, Jarvis floating mic, local trip/charge ring buffer, speed-limit/share prefs) and custom deterrence WAV clips.

---

## Core Upstream Features (Inherited & Continuously Synced)
- **4-Camera Surround Dashcam** (splits the 7X's stitched AVM stream into 4 independent views with loop recording, USB storage, and event markers).
- **Blind-Spot Camera & Turn-Signal HUD Views**, **Smart Buttons / Super Mirror**, **Engine Sound Synthesizer**, **Speed Limit Display**, and **In-App OTA Updater**.

---

## Installation

1. Download **`ZeekrUnleashedCar-*.apk`** from [Releases](https://github.com/danielnzlz01/zeekr-unleashed-car/releases/latest) (or `ZeekrUnleashedCar-dev.apk` from [dev-latest](https://github.com/danielnzlz01/zeekr-unleashed-car/releases/tag/dev-latest)) directly on the 7X head unit (e.g., via Brave) or via USB.
   - Package ID: `com.zeekrunleashed.car` (installs cleanly side-by-side with upstream `io.github.dts88.zeekrshortcut` — force-stop/uninstall the old package once migrated so both don't contend for the surround cameras).
2. Grant camera/overlay/USB permissions and restore your USB settings backup if migrating.
3. Pair with [**ZeekrUnleashed**](https://github.com/danielnzlz01/zeekr-unleashed) on your phone via **Settings → Sentry Alerts → QR Code** (takes 5 seconds).

---

## Building from Source

```bash
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

---

## Credits & License (GNU GPL v3.0)

- **Based on [Zeekr Shortcut](https://github.com/dts88/zeekr-shortcut-car) by dts88** (`GPL-3.0-only` + Section 7 attribution terms — see [`NOTICE.md`](NOTICE.md)).
- **`ntfy` alerts designed by Fab (Fabbbrrr)** — <https://github.com/Fabbbrrr>.
- Camera, recording, and floating-window foundations originally derived from **EVCam** by **suyunkai**.
- Full contributor credits, third-party licenses, and GPL-3.0 Section 7 notices are preserved in [`NOTICE.md`](NOTICE.md) and the in-app **About** screen.
- **License:** GNU General Public License v3.0 — see [`LICENSE`](LICENSE).
