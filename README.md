# XL6 Black Diamond Launcher (v2.0 — Worldtech T100 / Android 10 QP1A)

Custom minimal Car Launcher built specifically for your black **Maruti Suzuki Nexa XL6 (`KA 71 M 2676`)** on **Worldtech Diamond 2K** (`1280×720`, `T100 / A100`, real Android 10 `QP1A.191105.004`).

## What's Inside
1. **XL6 Boot Animation + Deep Male "Suzuki Airlines" Voice** (`res/raw/xl6_welcome_voice.wav`):
   - Plays automatically on startup with your black studio XL6 (`KA 71 M 2676`).
   - **Swap the entire voice anytime**: Tap **SET** on the top right to pick *any* custom `.mp3`/`.wav` file from your USB/storage OR type any custom greeting for deep-pitch TTS!
2. **Live Animated XL6 Dashboard (`LiveCarCanvasView`)**:
   - Your black XL6 driving on the road with GPS speed-reactive road motion lines.
   - **Auto Night Headlights**: Pixel-aligned quad-LED headlights & fog lamp beams turn on automatically at night (6 PM – 6 AM) or manually via `LIGHTS`.
   - **Open Door Alert**: Listens to T100 CAN-bus door broadcasts (once a Maruti CAN-bus box is connected) + tap the car anytime to test/cycle modes.
3. **In-Built Android Auto Receiver** (No ZLINK required):
   - Direct USB AOA2 handshake + Wireless TCP `:5277` receiver (`AndroidAutoActivity`).
4. **True Default Launcher** (`CATEGORY_HOME`) + **Hotspot Quick-Settings** to disable Android 10's hotspot auto-off timer.

---

## Build the APK in 2 Minutes (Zero PC Setup via GitHub Actions)
1. Unzip this folder and upload it to a new GitHub repository.
2. Open the **Actions** tab → click **Build XL6 Black Diamond APK** → **Run workflow**.
3. Download **`XL6-BlackDiamond-Launcher-APK`** (`app-debug.apk`), copy to USB, and install on your XL6 head unit.
4. Open **XL6 Black Diamond** → tap **SET → Set XL6 as Default Home Launcher**.

*(Or open the folder directly in Android Studio → **Build → Build APK(s)**.)*

## Hardware Boot Logo (Before Android Boots)
Copy `XL6_BlackDiamond_BootLogo_1280x720.png` to a FAT32 USB drive → on your head unit go to **Settings → Factory** (PINs: `8888`, `1234`, `1617`, or `3368`) → **Boot Logo** → select image → **Save & Reboot**.
