# Home Command

**Home Command** is an Android tablet smart-home control dashboard written in **Kotlin** with **Jetpack Compose**. It was designed and built together with **Grok**, and runs as a landscape wall-panel / kiosk dashboard that talks to every device **directly over the home LAN**. There is no cloud backend and no account server; settings and keys stay on the tablet.

> This is a public showcase copy of the project. All device IP addresses, MAC addresses, keys, certificates and camera/room names have been replaced with placeholders or generic demo values. Your own values are configured locally through `local.properties` (or in the app's Settings screen) and are never committed.

## Features

- **UniFi Protect multi-camera live grid**: one large main camera plus a scrollable strip, fullscreen view with Prev / Next / Pin. Plays RTSP streams through LibVLC, falls back to snapshot polling, and reconnects on its own. Each tile has **audio with per-tile mute** (speaker icon), and tiles show LIVE / SNAPSHOT / DEMO badges.
- **Philips Hue local bridge control**: pair by pressing the bridge link button, room on/off and brightness, scenes (Movie Mode, All On, Night, All Off), plus a per-room control sheet with a color wheel, white-temperature and brightness sliders, saved bridge scenes, and effects (color loop, candle, fire).
- **Lutron Caséta LEAP (mutual TLS, port 8081)**: live switch/dimmer levels, sliders, and scenes, with status updates pushed when a wall switch is flipped.
- **LG webOS TV (SSAP)**: power on via Wake-on-LAN, power off over `ws://…:3000` using the paired client key, plus reachability status.
- **Denon AVR (Telnet, port 23)**: power, volume up/down and slider, mute, and configurable input buttons; status read over HTTP.
- **Logitech Harmony Hub (local WebSocket, port 8088)**: start activities and show the current one; activities can also wake or turn off the LG TV.
- **Switchable dark accent themes**: Ice Blue, Celtics Green, Doom Green, Iron Man Red and Thor Lightning, saved instantly.
- **Kiosk mode**: keep-screen-on and immersive fullscreen.
- **Home LAN health check**: TCP reachability test for every configured device.
- **Link tiles** for other apps or pages (thermostat, family calendar, washer, water heater).

## Architecture

| File | Responsibility |
| --- | --- |
| `MainActivity.kt` | Compose entry point, screen-on and immersive handling |
| `Dashboard.kt` | Landscape layout: header (clock, weather, themes), camera panel, entertainment, lighting, home status |
| `Cameras.kt` | Camera tiles, LibVLC RTSP playback, audio / per-tile mute, snapshots, fullscreen view |
| `HueSheet.kt` | Hue room/light control sheet (color wheel, temperature, brightness, scenes, effects) |
| `Settings.kt` | Setup & settings dialog |
| `Components.kt`, `Theme.kt` | Shared UI components and the five dark accent themes |
| `HomeViewModel.kt` | State, polling loops, and command dispatch |
| `Config.kt` | Local configuration model persisted in SharedPreferences |
| `Net.kt` | HTTP/WebSocket clients for UniFi Protect, Hue, Denon and Harmony, plus Open-Meteo weather |
| `LutronLeapClient.kt` | Lutron Caséta LEAP mutual-TLS client |
| `LgWebOsClient.kt` | LG webOS SSAP client and Wake-on-LAN |

Package: `com.homecommand.dashboard`. minSdk 29, targetSdk 35, arm64-v8a.

## Setup

Requirements: JDK 17, Android SDK 35.

1. Copy the example config and edit it for your network:

   ```bash
   cp local.properties.example local.properties
   ```

2. In `local.properties`, set `sdk.dir`, your device IP addresses, and optionally your API keys. **All device IPs and keys are configured locally via `local.properties`**; the defaults in the repository are placeholders such as `192.168.1.10`.

3. Build and install:

   ```bash
   ./gradlew assembleDebug
   adb install app/build/outputs/apk/debug/app-debug.apk
   ```

4. Open the app on the tablet (same Wi-Fi as your devices), tap **Settings**, and adjust addresses, the Protect key, camera order, Harmony activities and Denon inputs. Keys can also be entered there instead of at build time.

### Lutron Caséta certificates

The LEAP client certificate (`app/src/main/res/raw/lutron_client.p12`) and bridge CA (`app/src/main/res/raw/lutron_ca.crt`) are device-specific credentials and are **not included**. Without them the Lutron card reports "LEAP certificates not installed" and the rest of the dashboard works normally. To enable Lutron, pair your own LEAP client certificate with your hub, place both files in `app/src/main/res/raw/` (gitignored), and set `LUTRON_P12_PASSWORD` in `local.properties`.

## Privacy

- No analytics, no cloud relay.
- `local.properties`, key files, certificates and keystores are gitignored.
- Demo camera names (Front Door, Driveway, Backyard, Nursery, …) are placeholders shown until Protect is connected.

## License

[MIT](LICENSE) © 2026 ultron-nostrings
