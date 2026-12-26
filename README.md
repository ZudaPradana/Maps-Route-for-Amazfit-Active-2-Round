# Maps Route for Amazfit Active 2 Round

Pure full-screen, Android Auto–style dark mini-map for **Amazfit Active 2 Round (466×466 px)**, designed for **solo motorcycle riding** with **Google Maps + TWS** in your helmet.

> Forked and trimmed from [`just-era/amazfit-balance2-nav`](https://github.com/just-era/amazfit-balance2-nav) (**MIT License**). All credit for the original Zepp OS + Android companion architecture goes to `just-era`.

---

## Features

- **100% Pure Full-Screen Watch Map (Android Auto Dark Style)** — no header, no footer, no status text, no speed, no ETA. Just an AMOLED dark map (`#0A0F18` base, muted thin roads, bold `#009EFF` route line with `#003A70` casing), a blue oval puck with white directional arrow positioned at the lower third (`cy = 67%`), and a small centered `HH:mm` clock near the bottom curve.
- **Responsive Floating Zoom Controls** — `+` / `-` buttons on the watch (`16x–20x`, default **`18x`**) with smart overzooming so close-up street/alley levels (`19x–20x`) stay crisp and never turn blank, haptic tap confirmation, a pill zoom toast (`1.5 s`), and instant re-render queuing.
- **Google Maps Sync + Pure TWS Audio** — keep using **Google Maps + TWS** for voice guidance. `GmapsNotificationListener` reads turn direction, distance, and street name from Google Maps notifications (Indonesian & English). Built-in TTS is automatically muted while Google Maps Sync is active to avoid double voice prompts.
- **1-Tap Share from Google Maps → Z-Navigation** — share a destination location card from Google Maps straight to Z-Navigation (`ACTION_SEND` / `ACTION_VIEW`) to preview and load a precise OSM/Valhalla motorcycle (no-toll) curved route on your watch while keeping Google Maps audio on your TWS.
- **Adaptive Render Cadence** — updates sharply near turns (**`1.5 s / 10 m`** when `<= 500 m` from a maneuver) and relaxes on long straight roads/idle (**`6 s / 35 m`**) to cut battery & BLE load roughly in half.
- **Fast Auto-Reroute (`40 m`)** — automatically recalculates the OSM route if you deviate more than `40 m` (including when riding with a shared route alongside Google Maps Sync) and notifies your wrist with a gentle **vibrate-only** alert.
- **Alley-Only Auto-Wake (Default) & Vibrate-Only Checkpoints** — on straight roads and regular main-road turns the screen stays dark (use normal wrist-raise or tap to peek). The screen **auto-wakes only when entering a narrow alley / unnamed road** (Indonesian & English keywords such as `Gg.`, `Gang`, `Lorong`, `Komp.`, `Perum.`, `Blok`, `Alley`, `unnamed`, or bare turn prompts). Checkpoints at **`200 m`, `100 m`, `50 m`**, **arrival**, and **reroute (`> 40 m`)** use **vibrate-only** alerts to maximize battery life. Optional **Wake Semua Belokan** and **Always-On Dark Mode** toggles remain in `⚙️ Pengaturan`.
- **50 MB Auto-LRU Offline Tile Cache** — automatically evicts the oldest tiles (checked every `30` writes) so 200+ km rides never bloat phone storage.
- **Minimalist Companion UI** — clean Settings dialog with `ⓘ` info tips and a recenter GPS button that jumps straight to your current fix without resetting active location listeners.
- **Trimmed for Active 2 Round** — removed Huawei Watch SDK/apps, legacy universal watch notifications (GTR 1 / GTS 2e), and 27 unused Amazfit watch targets/assets.

---

## Architecture

```mermaid
flowchart LR
    GM["Google Maps + TWS"] -.->|Turn Notification| NLS["GmapsNotificationListener"]
    GM -.->|1-Tap Share Location| Parser["GoogleMapsLinkParser"]
    GPS["Phone GPS + Bearing"] --> App["Android Companion"]
    NLS --> App
    Parser --> Router["OSM / Valhalla Router (40m Reroute)"]
    Router --> App
    OSM["OSM Tile Cache (50 MB LRU)"] --> App
    App --> Render["Dark Map Renderer (360×360)"]
    Render --> Server["Local HTTP 127.0.0.1:8765<br/>/nav & /map.png"]
    Server <--> Side["Zepp OS Side Service (@zeppos/zml 0.0.43)"]
    Side <-->|BLE + File Transfer| Watch["Amazfit Active 2 Round<br/>Pure Map + HH:mm + +/-"]
```

---

## Download & Install

### Direct Links (GitHub Actions Builds)
- **Android APK:** [`z-navigation-active2.apk`](https://github.com/ZudaPradana/Maps-Route-for-Amazfit-Active-2-Round/raw/builds/dist/z-navigation-active2.apk) (from `builds` branch)
- **Watch App QR (Active 2 Round):** [`qr-active-2-round.png`](https://github.com/ZudaPradana/Maps-Route-for-Amazfit-Active-2-Round/raw/watch-builds/dist/qr-active-2-round.png) (from `watch-builds` branch)

> Updating the watch code overwrites the **same** QR URL above — just refresh and re-scan in Zepp App.

### 1. Android Companion (`android-companion/`)
- Install **`z-navigation-active2.apk`** from the link above, or build via **Actions → `Build Android APK`** / Android Studio (`android-companion/`).
- After installing:
  1. Grant **Location** and **Notifications** permissions.
  2. Open **`⚙️ Pengaturan`** → enable **Notification Access** for **Z-Navigation**.
  3. Set **Allow background activity** (unrestricted/background run) for **both** **Z-Navigation** and **Zepp App** so Android keeps updating while the screen is locked. *(You do not need to disable phone-wide Power Saving Mode; per-app background permission is enough on most OEM skins such as ColorOS/Oppo.)*

> **Android 13–17 Sideload Tip ("Restricted setting"):**  
> If the Notification Access toggle is greyed out for the sideloaded APK (common on ColorOS / Oppo Find X8), you can enable it once via ADB over USB debugging:
> ```bash
> # 1. Read existing listeners first (preserve everything already listed!)
> adb shell settings get secure enabled_notification_listeners
>
> # 2. Append Z-Navigation to the colon-separated list
> adb shell settings put secure enabled_notification_listeners "<existing_list>:id.amazfit.navcompanion/id.amazfit.navcompanion.GmapsNotificationListener"
> ```

### 2. Zepp OS Watch App (`watch-zepp/`)
> **Note:** Keep `"@zeppos/zml": "0.0.43"` pinned in `watch-zepp/package.json` to avoid an upstream `qjsc` compiler bug in newer versions.

- **Via Zepp App (easiest):** open **Zepp App → Profile → Settings → Developer Mode (ON)**, then **Device → Amazfit Active 2 → Developer Mode → Scan** the [`qr-active-2-round.png`](https://github.com/ZudaPradana/Maps-Route-for-Amazfit-Active-2-Round/raw/watch-builds/dist/qr-active-2-round.png) code.
- **Via Zeus CLI (local):**
  ```bash
  npm install -g @zeppos/zeus-cli
  cd watch-zepp
  npm install
  zeus preview
  ```

---

## How to Use While Riding

### Recommended: Google Maps + TWS + 1-Tap Share (Full Curved Route)
1. Connect your **TWS** and confirm **Zepp App** is paired with your **Amazfit Active 2 Round**.
2. In **Google Maps**, search your destination and open the **location card** (before pressing Start).
3. Tap **Share → Z-Navigation**. Wait for the route preview on the companion app, then tap **`Mulai`** to lock the OSM/Valhalla motorcycle route.
4. Open **Z-Navigation** on your watch.
5. Go back to **Google Maps** and tap **Start** so turn-by-turn voice plays through your **TWS**.
6. Ride! Listen to Google Maps in your helmet — the watch screen stays dark on straight/main roads (raise your wrist or tap anytime to peek), buzzes gently at **`200 / 100 / 50 m`** and on **reroute (`3×`)**, and **auto-wakes only when entering a narrow alley**. Use `+` / `-` to adjust zoom (`16x–20x`, `18x` default).

### Quick Mode: Google Maps Notification Only
If you skip the Share step and only start navigation in **Google Maps**, Z-Navigation still syncs your turn direction, street context, and live dark OSM road map around your GPS heading (with a bold directional maneuver path instead of the full trip polyline).

### Honest Limitations
- Third-party apps cannot read Google Maps' proprietary live route polyline or live traffic-based alternative route switches from notifications.
- Narrow alley auto-wake uses Indonesian/English street-name & unnamed-turn heuristics because notification text does not include physical road width in meters.
- When using a shared route, OSM/Valhalla computes the best motorcycle path to the exact shared `lat,lon`; if you take a different route that Google Maps picks, Z-Navigation automatically **reroutes within `40 m`**.
- On Zepp OS 3.0+, deep sleep may throttle JS polling timers; enable **Backup Auto-Wake Notification** in Settings if your watch misses wake triggers.

---

## Configurable Defaults

| Setting | Default | Options |
|---|---|---|
| Google Maps Sync | On | On / Off *(mutes built-in TTS when On)* |
| Watch Display Mode | Alley-Only Wake + Vibrate | Default / `Wake Semua Belokan` / `Always-On Dark` |
| Turn Checkpoints | `200 / 100 / 50 m` (vibrate only) | Screen wakes once on narrow alleys |
| Adaptive Render Cadence | `1.5 s` (`<=500 m`) / `6 s` (straight) | `10 m` near turn / `35 m` straight |
| Wake Duration | `12 s` | 8 / 12 / 15 / 20 / 30 s |
| Default Watch Zoom | `18x` | `16x–20x` via `+` / `-` *(smart overzoom at 19x–20x)* |
| Auto-Reroute Threshold | `40 m` | Fixed *(10 s cooldown, 3× vibrate only)* |
| Offline Tile Cache Cap | `50 MB` | Auto-LRU *(pruned every 30 writes)* |
| Backup Auto-Wake Notification | Off | On / Off |

---

## License

MIT License — see [`LICENSE`](LICENSE). Originally created by `just-era`; modified for Amazfit Active 2 Round.
