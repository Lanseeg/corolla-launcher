TO DOWNLOAD DIRECTLY THE APK FILE, go to RELEASE section. Download on an USB key and plug it to your Android autoradio. Using the files manager, open and install the app. 
Toyota logo had to be removed to avoid any copyright infringement. 

# Corolla Launcher 0.8.0

Android launcher for the Ainavi V5. The wide dashboard is in English and follows the original Corolla sketch. The dashboard renders locally and works offline. This independent project is unaffiliated with Toyota, Ainavi or Google.

## At a glance

"Since I was not happy with the Ainavi user interface, I vibe-coded a launcher app that will replace the current one.".

- Read-only CAN-derived telemetry through the Ainavi vehicle-data service on compatible firmware.
- Optional Bluetooth OBD-II and GPS speed fallback.
- Hybrid energy-flow diagram, live gauges, widgets and animated scenes.
- Optional movable **Home dot**, which returns to Corolla Launcher from apps such as ZLINK / Android Auto when the head unit allows overlays. Enable it from **Launcher** after granting the Android overlay permission.

To preview the interface on a computer, open `app/src/main/assets/dashboard.html` in a browser and use its **Preview** controls. Measurements in the browser are simulated. See [Build](#build) to compile an Android APK.

The public-source edition uses a text wordmark in place of the Toyota emblem and omits the Nyan Cat scene. The native telemetry and overlay code is included. The MIT license covers the project code. Third-party names identify compatible products and are not licensed by this project.

## Update and test on the head unit

1. Open your built APK from a USB drive using the Ainavi file manager. If a copy of Corolla Launcher is already installed, Android accepts an in-place update only when its signing certificate matches.
2. Open **Corolla Launcher** from the apps list. Try the phone icon (**Bluetooth phone**), the gear (**System Settings**), the **Android Auto** mark (**ZLINK5**) and the radio icon. **Apps** opens five editable favorite slots and **+ All apps** opens the full app grid. Tap an empty slot to assign an app, or hold a favorite to replace or remove it. In the complete grid, tap to open and hold to pin.
3. **Launcher**, at the bottom of the right-hand panel, opens Corolla Launcher’s own options. It contains shortcut assignments, the Home dot, Android Home selection, vehicle diagnostics and OBD/GPS settings.
4. Test the optional Home dot and reverse camera while stopped before setting Corolla Launcher as the default Android home. The app does not open or record the reverse camera.

## Identify the Ainavi vehicle-data interface

Tap **Export diagnostics ZIP** on the main screen. If asked, select **Car settings** in the app grid and, on Android 8 or 9, allow storage access. Find the ZIP in **Internal storage → Downloads** and copy it to a USB drive if needed. Send the resulting ZIP to the developer for inspection. It includes a list of the Car settings package components and permissions and, if Android permits reading it, a copy of the Car settings APK and readable APK splits. It does not collect Android logs, contacts, vehicle readings, app data or personal location. It is not a firmware update file.

Check **Car settings → Engine speed** with the engine running if you want to confirm that the Ainavi receives RPM. The engine-speed tab alone does not establish that the firmware supplies a measured RPM value. The hybrid view shows that the vendor app has vehicle-specific information. Its source may be a vendor service, provider or broadcast. Inspecting the actual app package is needed to identify the interface and determine whether a regular Android app may access it.

## Vehicle readings in this build

The Android dashboard shows blanks whenever a measurement is unavailable. The HTML demo is explicitly labelled as demo data and lets you switch the schematic between charging, electric drive and regeneration. The production dashboard only animates arrows when its data source provides an explicit hybrid flow state. RPM, speed and fuel consumption alone do not identify that state.

The app can read supported standard mode 01 OBD PIDs from a previously paired classic Bluetooth ELM327 adapter with RFCOMM/SPP. Speed (0D), RPM (0C), ambient air temperature (46) and fuel rate (5E) depend on the ECU. The session average integrates distance and fuel during fresh, simultaneous measurements. Select the adapter under **Launcher**. GPS speed is an optional fallback.

## Built-in Ainavi vehicle data

This build discovers the `com.spd.carinfo` bound service used by Car settings in firmware 4836. It verifies that the Android component is exported and accessible, checks the Binder descriptor, and reads only the known instrument, outside-temperature and hybrid values while the launcher is open. It does not send vehicle commands or enter an AV source. The UI can use RPM, vehicle speed, fuel rate in the reported display units, remaining range, hybrid flow directions and Toyota battery bars when supplied. The launcher reads the four tyre pressures when the Toyota profile supplies them. The OEM TPMS warning is vehicle-wide. Use **Launcher → Tyre pressure alert thresholds** to set optional front and rear thresholds in bar for the individual red gauges. Battery charge power is not included. The displayed average still comes from the OBD session meter. If CAN speed is missing, **Launcher → Enable GPS speed fallback** can provide speed independently. Fresh GPS speed also drives the wheel animation when available. The source of a scalar is considered unconfirmed until a nonzero sample is observed so that an empty channel reporting zero does not mask a fallback. An inaccessible or unavailable service is visible under **Launcher → Ainavi live connection**. That dialog can export the service's manifest metadata and APK, subject to normal Android access.

## Dashboard visuals

Tap the middle visual or select a small icon to cycle through Brittany, mountains, sea and nature. The gear opens **Widget settings** to manage built-in widgets, import PNGs or toggle them individually, and select 15, 30, 60, 90 or 120 seconds between widgets. If the head unit has no file picker on Android 8 or 9, copy each PNG into **Internal storage → Downloads** first. The draggable native Home dot is configured under **Launcher**. The browser preview uses a simulated dot and simulated vehicle readings. The right-hand panel enters from the right. The project wordmark displays for 90 seconds, followed by Corolla for 20 seconds. Tapping the logo displays the design credit for 5 seconds, then Corolla for 20 seconds before the cycle restarts.

## Dashboard controls

Tap temperature to switch °C/°F and tap speed to switch km/h/mph. Tap the car or its Corolla wordmark to change the dial scene. Below zero Celsius, the initial theme is snow unless another cold-weather theme was saved. Galaxy motion and wheel spokes use fresh GPS speed when available, with limited animation speed. The animation scene and temperature unit are saved.

The middle widget starts with the time and date. Tap once to start cycling every 30 seconds, tap again to stop, or choose a widget directly with its icon. The selected widget, rotation mode and interval are saved. The vehicle gauges widget uses 6,000 RPM, 750 km estimated full range, and 8 battery bars as its scales. The fuel widget takes priority after three distinct low range readings below 51 km over roughly two seconds. An unknown or initial zero reading is ignored. Tap the fuel widget to dismiss. It can rearm after confirmed range readings at or above 60 km. The widget shows estimated remaining range warnings independently from any separate Toyota low-fuel lamp.

The Home dot that was enabled in Launcher options attempts to restore after Android startup, app update, or service restart. It relies on Android boot/service dispatch and the Ainavi firmware's overlay handling. The dot does not open the launcher on startup.

## Build

Open the project in Android Studio with JDK 17, Android SDK 35, Gradle 8.9 and Android Gradle Plugin 8.7.3. Use **Build APK(s)** or run `gradle :app:assembleDebug` with that Gradle version. Minimum Android API 26. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk` and uses your local debug signing key.

## License

[MIT](LICENSE).
