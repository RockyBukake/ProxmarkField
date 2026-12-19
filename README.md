# Proxmark Field

A native **Android-only** mobile field workbench for **Proxmark3 / Proxmark5** hardware, written in **Kotlin + Jetpack Compose (Material 3 / Material You)** and backed by a direct **JNI bridge (`libpm3jni.so`)** to the embedded Proxmark3 RRG/Iceman client.

## Architecture

- **UI:** 100% native Jetpack Compose with Material 3 + Android 12+ **Material You** (`dynamicDarkColorScheme` / `dynamicLightColorScheme`), themed adaptive monochrome icon (`Android 13+`), high-contrast outdoor `Daylight` mode, and adaptive dark/light edge-to-edge system bars.
- **Native Engine:** `app/src/main/cpp/pm3_jni.c` links directly against `libpm3bridge.a` + `libpm3rrg_rdv4_static.a` (from [`xianglin1998/tauri-plugin-proxmark3`](https://github.com/xianglin1998/tauri-plugin-proxmark3)) for process-serialized synchronous and streaming command execution (`hw`, `hf`, `lf`, `pm5`, `trace`, Lua, dictionaries) with interrupt support (`nativeSendInput`).
- **Transports:** Native Android BLE GATT (`PXMK5` BWM & Nordic UART), USB CDC-ACM serial, Classic Bluetooth SPP (filtering out BLE-only devices via `DEVICE_TYPE_LE`), and direct Wi-Fi / TCP (`Proxmark5.local:18888`).
- **Foreground RF Service:** `RfSessionService` keeps long Emulate / Sniff / MFKey32 / Autopwn sessions alive with an ongoing notification and 1-tap Stop action.

## Screens

- **Scan:** Segmented `Auto | HF 13.56 | LF 125k` selector, hero Scan card, 2-up `Check blank` & `Quick tune`, Recent Cards, **Card Result Sheet** (MIFARE Classic PRNG strength, Calypso, Autopwn, Dump Inspector, Emulate, Clone Wizard).
- **Cards:** Saved tag & dump library (`.pm3-cards.json` + automatic `.json` dump discovery), search & band/engagement filters, SAF import, workspace ZIP export/share.
- **Tools:** Zero-scroll 2-column Material 3 tool hub (**RF Sniff**, **MFKey32**, **Antenna Tune**, **Blank & Magic**, **T5577 Tools**, **NDEF Reader**, **Calypso**, **PM5 Wireless**), each opening a focused bottom sheet.
- **Device:** Live session & battery HUD, hardware/firmware telemetry, client resource downloader, Material You & theme controls, transport & BLE UUID preferences.
- **Terminal & Files:** Interactive monospace PM3 terminal with streaming output, command history & Stop control, plus `.proxmark3` workspace file browser.

## Building

```bash
# 1. Build arm64-v8a JNI shared library (uses prebuilt libpm3 archives or builds via CMake + NDK)
./scripts/build-pm3-native.sh

# 2. Run JVM unit tests & build Debug APK
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

## License

GPL-3.0-or-later (see [LICENSE](LICENSE)). Based on Proxmark3 RRG/Iceman and concepts from `RfidResearchGroup/ProxmarkStudio` (legacy Tauri/Vue snapshot preserved on branch `archive/tauri-vue`).
