# Island

A static black pill around the front camera. Kotlin, one module, no dependencies, no internet permission.

## Build on Windows

1. Install the current [Android Studio](https://developer.android.com/studio).
2. **File → Open** and pick this `island` folder (not the repository root). Let it sync, and accept the prompt to install Android SDK 37 if it appears.
3. Signing key. Use one key forever: Android refuses an update signed with a different one.
   - If you already have `island.jks` and `keystore.properties`, copy both into this folder.
   - Otherwise open the **Terminal** tab in Android Studio and run:
     ```
     & "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe" -genkeypair -keystore island.jks -alias island -keyalg RSA -keysize 3072 -validity 20000 -dname CN=Island
     ```
     Then create `keystore.properties` next to it:
     ```
     storeFile=island.jks
     storePassword=YOUR_PASSWORD
     keyAlias=island
     keyPassword=YOUR_PASSWORD
     ```
   Both files are git-ignored. Back them up.
4. In the same terminal:
   ```
   $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
   .\gradlew.bat assembleFullRelease
   ```
   The result is `app\build\outputs\apk\full\release\app-full-release.apk`.

`assembleLiteRelease` builds a version without notification access. It cannot hide for live activities, but Play Protect is less likely to block it. Both versions install over each other.

## Install

Over USB, with USB debugging on:

```
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\full\release\app-full-release.apk
```

Copying the APK to the phone and tapping it usually gets the full version blocked by Play Protect (because of notification access); the lite version is meant for that. Android may then grey out the permissions below as "restricted settings". To unlock them: long-press the app icon → **App info** → **⋮** → **Allow restricted settings**.

Turn USB debugging off again afterwards; some banking apps complain about it.

## Permissions

Open Island and use the **Setup** rows (they disappear once all three are done):

1. **Display over other apps** – allow. Draws the pill.
2. **Notification access** – allow. Detects live activities. Skip it if you turn off "For live activities".
3. **Unrestricted battery** – opens App info, see the next section.

Then turn on **Show pill**. To add the tile: pull down Quick Settings → edit → drag **Island** in.

No other permission is needed. Island does not ask for the notification permission, which keeps its own service notification hidden.

## ColorOS settings

Names vary a little between versions.

- App info → **Battery usage** → turn on **Allow background activity** and **Allow auto launch** (and **Allow foreground activity**, if listed).
- Settings → Battery → (More settings) → **Optimize battery use** → Island → **Don't optimize**.
- App info → turn off **Pause app activity if unused**.
- Recents → **⋮** on the Island card → **Lock**.

## Touches

Android 12+ discards a tap that passes through another app's overlay if the overlay is more than 80% opaque. It also caps `FLAG_NOT_TOUCHABLE` overlays at 80%, which makes black look grey on a light screen.

- **Under the status bar** (normal use): the bar's own window sits above the pill and takes every touch, so nothing passes through the pill. It is drawn 100% black, without that flag and with an empty touch region. The pill is kept inside the status bar's height for this reason.
- **Anywhere else** (landscape or fullscreen with auto-hide turned off): `FLAG_NOT_TOUCHABLE` is on and the pill is 80% opaque, so taps go through.
- **Hidden**: fully transparent, which the rule ignores.

## Making room in the status bar

An app cannot move or shrink another app's status bar icons. The default pill width is therefore sized to fit between them. For an iPhone-sized pill (about 126 × 37 dp) free up space first:

- Settings → Notifications & quick settings → **Status bar**: hide the alarm icon, network speed and battery percentage, if offered.
- Turn off SIM slots you don't use; each one shows a signal icon.
- If the alarm icon has no switch, try this over USB. It is a standard Android setting, but ColorOS may ignore it:
  ```
  adb shell settings get secure icon_blacklist
  adb shell settings put secure icon_blacklist alarm_clock
  ```
  The second command replaces the list printed by the first. Undo: `adb shell settings delete secure icon_blacklist`.

## Known limitations

- **Live Alerts are guessed, not read.** Android has no API for the ColorOS capsule. Island looks for playing media, and for ongoing call, navigation, stopwatch, workout, chronometer, clock, recorder and Android "Live Update" notifications. System capsules without a notification (charging, for example) and apps using only Oppo's own API are missed. Some notifications may hide the pill without a capsule appearing.
- **The hand-off is timed.** The pill stays black for "Stay black before fading", then fades. It cannot follow the capsule's real animation. If the capsule is always wider than the pill, try turning off "For live activities": the capsule should then simply cover the pill.
- **Not on the lock screen or always-on display.** Android hides app overlays there.
- **Some apps hide or dislike overlays.** Banking apps, permission dialogs and some Settings pages can make the pill vanish while open. A few may warn about an app drawing on top or ignore taps; use the tile to turn the pill off. Root and bootloader state are untouched, so Play Integrity should not change, but each bank makes its own checks.
- **Android may show its own notice** that Island is displaying over other apps. Long-press it to turn it off.
- **Screenshots and screen recordings** include the pill.
- **Force stop** keeps Island off until you open it again.
