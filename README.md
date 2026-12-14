# SSLauncher

**Super Simple Launcher** for Android picture frames, wall displays, kiosks, and low-RAM tablets when you just need a dead-simple home screen with almost no features.

[![Install with Obtainium](https://img.shields.io/badge/Install%20with-Obtainium-6c47ff?style=for-the-badge&logo=android&logoColor=white)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/maxfridbe/SSLauncher)
[![Latest Release](https://img.shields.io/github/v/release/maxfridbe/SSLauncher?style=for-the-badge&color=0284c7)](https://github.com/maxfridbe/SSLauncher/releases/latest)

![SSLauncher Home Screen](docs/screenshots/landscape.png)

## Features
- **Minimal Home Screen**: Clean app grid, 12-hour clock, connected Wi-Fi SSID, RAM & storage readout, custom Display Name (`✎ Name` or auto-detected from device/mDNS hostname), and quick Settings/Wi-Fi/Display/Sound controls.
- **Orientation-Aware Navigation Taskbar**: Floating collapsible bar with Start Menu, Back, Home, Volume `+` / `−`, and Settings — docks on the **left** in landscape and flips to the **bottom** in portrait.
- **Automatic Fullscreen App Hiding**: Automatically hides the taskbar (and clears `wm overscan`) whenever fullscreen kiosk apps (such as [PictureFrame](https://github.com/maxfridbe/PictureFrame) or [Vibe IRIX](https://github.com/maxfridbe/vibe_irix)) are in the foreground, and restores it for normal apps.
- **Auto-Launch on Boot**: Starts the taskbar overlay and optionally launches PictureFrame automatically on `BOOT_COMPLETED`.
- **Optional External Branding (`/sdcard/BootThemes/`)**:
  - `/sdcard/BootThemes/device_name.txt` — overrides the top-left title (defaults to `SSLauncher`).
  - `/sdcard/BootThemes/active_theme.txt` + `/sdcard/BootThemes/<theme>/wallpaper.png` (or `/sdcard/BootThemes/wallpaper.png`) — optional custom background image.
- **Tiny Footprint**: Pure Kotlin, zero bloat, targets Android 5.0+ (`minSdk 21`, ARMv7 / universal APK).

## Install & Auto-Update with Obtainium
Add `https://github.com/maxfridbe/SSLauncher` in [Obtainium](https://github.com/ImranR98/Obtainium) (APK filter: `armv7\.apk$`). Every commit to `main` automatically publishes a signed `SSLauncher-YY.MMDD.##-armv7.apk` release.

## Building Locally
```bash
gradle assembleRelease
```
