# Maps Route for Amazfit Active 2 Round

Lightweight turn-by-turn navigation & real-time street mini-map for **Amazfit Active 2 Round (466×466 px)**, designed for **solo motorcycle riding** using **Google Maps + TWS** in your helmet.

> Forked and trimmed from [`just-era/amazfit-balance2-nav`](https://github.com/just-era/amazfit-balance2-nav) (**MIT License**). All credit for the original Zepp OS + Android companion architecture goes to `just-era`.

---

## Features

- **Google Maps Sync (Primary Mode)** — keep using **Google Maps + TWS** as usual. `GmapsNotificationListener` automatically reads turn direction, distance, and street/alley name from Google Maps notifications (Indonesian & English) and overlays them with a **live dark-mode OSM street & alley mini-map** rendered from your phone's GPS + bearing. Built-in TTS is automatically muted in this mode to prevent double voice prompts.
- **Smart Auto-Wake (Default, Battery-Saving)** — the watch screen dims/sleeps on straight roads and **automatically wakes up + vibrates** when approaching a turn (configurable trigger distances and wake duration from Android).
- **Directional Vibration Patterns** — **2×** left, **3×** right, **4×** U-turn / arrival so you can read turns even faster while riding.
- **Always-On Dark Mode (Optional)** — toggle on from `⚙️ Pengaturan` if you prefer an AMOLED dark-mode screen that stays awake throughout the ride.
- **Tap-to-Wake** — tap anywhere on the watch map area to wake the screen and refresh your position immediately.
- **Optional OSM/Valhalla Fallback Routing** — built-in destination search, motorcycle no-toll routing, and offline tile caching remain available when you aren't using Google Maps.
- **Trimmed for Active 2 Round** — removed Huawei Watch SDK/apps, legacy universal watch notifications (GTR 1 / GTS 2e), and 27 unused Amazfit watch targets/assets.

---

## Architecture

```mermaid
flowchart LR
    GM["Google Maps + TWS"] -.->|Turn Notification| NLS["GmapsNotificationListener"]
    GPS["Phone GPS + Bearing"] --> App["Android Companion"]
    NLS --> App
    OSM["OSM Tile Cache (Dark 360x360)"] --> App
    App --> Server["Local HTTP 127.0.0.1:8765<br/>/nav & /map.png"]
    Server <--> Side["Zepp OS Side Service (@zeppos/zml 0.0.43)"]
    Side <-->|BLE + File Transfer| Watch["Amazfit Active 2 Round"]
```

---

## Build & Install

### 1. Android Companion (`android-companion/`)
- **Via GitHub Actions (easiest):** open the **Actions** tab → run **`Build Android APK`** → download and install **`z-navigation-active2.apk`**.
- **Via Android Studio:** open `android-companion/` → **Build APK**.

After installing:
1. Grant **Location** and **Notifications** permissions.
2. Open **⚙️ Pengaturan → Buka Izin Akses Notifikasi Android** and enable **Z-Navigation**.
3. Disable **Battery Optimization** for both **Z-Navigation** and **Zepp App** so background updates stay alive when your screen is locked.

### 2. Zepp OS Watch App (`watch-zepp/`)
> **Note:** Keep `"@zeppos/zml": "0.0.43"` pinned in `watch-zepp/package.json` to avoid an upstream `qjsc` compiler bug in newer versions.

- **Via GitHub Actions:** open the **Actions** tab → run **`Build Zepp OS Watch Packages & QR`** → scan **`qr-active-2-round.png`** in Zepp App (**Profile → Device → Developer Mode → Scan**).
- **Via Zeus CLI (local):**
  ```bash
  npm install -g @zeppos/zeus-cli
  cd watch-zepp
  npm install
  zeus preview
  ```

---

## How to Use While Riding

1. Connect your **TWS** and make sure **Zepp App** is paired with your **Amazfit Active 2 Round**.
2. Open **Z-Navigation** on your watch.
3. Start navigation in **Google Maps** on your phone as usual.
4. Watch footer shows **`GM • AW`** (Google Maps + Auto-Wake) or **`GM • AOD`** (Always-On Dark). Switch to built-in OSM routing anytime if needed (**`OSM`**).

### Configurable Defaults
| Setting | Default | Options |
|---|---|---|
| Google Maps Sync | On | On / Off |
| Watch Display Mode | Smart Auto-Wake | Auto-Wake / Always-On Dark |
| Primary Wake Distance | `200 m` | 100 / 150 / 200 / 300 / 400 m |
| Final Wake Distance | `50 m` | 30 / 50 / 80 / 100 m |
| Wake Duration | `12 s` | 8 / 12 / 15 / 20 / 30 s |
| Backup Auto-Wake Notification | Off | On / Off |

---

## License

MIT License — see [`LICENSE`](LICENSE). Originally created by `just-era`; modified for Amazfit Active 2 Round.
