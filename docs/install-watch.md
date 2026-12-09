# Install GlucoWatch on a Wear OS watch

The watch app and face require **Wear OS 4 or later (API 33)**. They are two separate
packages. The watch can fetch directly without GlucoPhone; a phone relay is optional.
For the Android phone app, use [phone installation](install-phone.md).

[Files](#choose-the-watch-files) · [From a phone](#install-a-release-from-your-phone) ·
[From a computer](#install-a-release-from-a-computer) · [Face and tiles](#add-the-face-and-tiles) ·
[Local debug build](#install-your-local-debug-build) · [Updates](#update-the-watch-packages)

## Choose the watch files

Open the [latest GitHub release](https://github.com/GlucoseDAO/glucowatch/releases/latest)
and expand **Assets**:

| File | Install on | Purpose |
|---|---|---|
| `glucowatch-<version>.apk` | Watch | GlucoWatch app, readings, complications and tiles |
| `glucowatch-watchface-<version>.apk` | Same watch | Optional GlucoWatch face; needs the watch app for its glucose providers |
| `glucowatch-phone-<version>.apk` | Android phone | GlucoPhone; never install this APK on the watch |

Use the same release for the watch app and face, and for GlucoPhone if used. You may use
GlucoWatch's tiles or complications with another face without installing our face package.
Choose **one** installation route below: a phone with Wear Installer 2, or a computer with adb.

## Prepare wireless debugging

For either route, connect the watch and the installing phone/computer to the same Wi-Fi network.

1. Enable **Developer options** on the watch. On a Galaxy Watch, open **Settings → About watch →
   Software information** and tap **Software version** repeatedly. Other watches usually expose
   **Build number** under **Settings → System → About → Versions**.
2. In **Developer options**, enable **ADB debugging** (if present) and **Wireless debugging**.
3. Open **Wireless debugging → Pair new device**. This shows a six-digit pairing code and
   an IP address with a **pairing port**.
4. After pairing, return to the main **Wireless debugging** screen for its IP address and
   **connection port**. This is a different port and may change after a restart.

Wireless/adb pairing authorizes the installer. It is separate from the watch's normal phone
setup and from [GlucoPhone's Bluetooth pairing](usage.md#connect-your-phone-and-watch).

## Install a release from your phone

1. Download the two watch APKs to the phone's **Downloads** folder.
2. Install [Wear Installer 2](https://play.google.com/store/apps/details?id=org.freepoc.wearinstaller2)
   on the phone. Follow its [Wear OS 4+ instructions](https://freepoc.org/wear-installer-2-help-page/)
   if the screens differ from the following steps.
3. Complete [wireless debugging setup](#prepare-wireless-debugging). In Wear Installer 2,
   enter the watch IP → **Done** → menu → **Pair with watch** → **Enable**.
   While **Pair new device** is open on the watch, enter its six-digit code, a space,
   then the pairing port in Wear Installer 2 and tap **Done**.
4. Return to the watch's main Wireless debugging screen. Enter its **connection port**
   in Wear Installer 2's port field.
5. Choose **Custom APK**, select `glucowatch-<version>.apk` and install. Repeat for
   `glucowatch-watchface-<version>.apk`.
6. Open **GlucoWatch** on the watch. Turn off **Wireless debugging** and **ADB debugging**
   when installation is finished; normal fetching and Bluetooth relay do not need them.
7. Continue with [face and tile setup](#add-the-face-and-tiles).

Obtainium can manage the phone app's updates, but does not send these packages to the watch.
Wear Installer 2 only needs to be installed on the phone.

## Install a release from a computer

You need [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools)
for `adb`; you do not need a JDK or Android Studio to install released APKs.
Put `platform-tools` on `PATH`, or use the full adb executable path. On Windows PowerShell,
invoke a quoted executable path with `&`, for example `& "C:/Android/platform-tools/adb.exe" devices`.
The [development setup](development.md#3-configure-the-android-sdk) already configures this.

1. Download both watch APKs to your computer and open a terminal in their directory.
2. Complete [wireless debugging setup](#prepare-wireless-debugging).
3. Substitute the actual addresses and file names below. Pair while the watch shows the
   pairing-code screen; connect using the port on the main Wireless debugging screen.
   These are placeholders, not literal shell arguments:

   ```text
   adb pair WATCH_IP:PAIRING_PORT
   adb connect WATCH_IP:CONNECTION_PORT
   adb devices -l
   adb -s WATCH_IP:CONNECTION_PORT install -r glucowatch-<version>.apk
   adb -s WATCH_IP:CONNECTION_PORT install -r glucowatch-watchface-<version>.apk
   ```

4. Enter the six-digit code when `adb pair` asks. Each `install` should print **Success**.
   Always pass `-s` with the watch address so another connected device is not targeted.
5. Open **GlucoWatch** once, then turn off Wireless debugging and ADB debugging.

See Android's [adb wireless connection guide](https://developer.android.com/tools/adb#connect-to-a-device-over-wi-fi)
for connection troubleshooting. A pairing port is never the target of an `install` command.

## Add the face and tiles

1. Long-press the current watch face → **Add watch face** → **GlucoWatch face**.
2. If a slot is empty, customize the face, tap the slot and choose a GlucoWatch provider
   such as **Glucose** or **Glucose chart**. Open GlucoWatch once to populate it.
3. Swipe through tiles → **Add tiles**, and choose **Glucose**, **Glucose, time and heart**,
   or **Glucose (light)**. For heart rate, grant the face's permission when asked and
   tap **Allow heart rate** in GlucoWatch → Settings for tiles.
4. A fresh release uses **Demo data**. Check a reading and chart before using
   [your own source](usage.md#connect-your-data) or [the phone relay](usage.md#connect-your-phone-and-watch).

## Install your local debug build

Complete [development setup](development.md), then build from the repository root:

Windows PowerShell:

```powershell
.\gradlew.bat --console=plain --max-workers=2 :app:assembleDebug :watchface:assembleDebug
```

macOS/Linux:

```bash
./gradlew --console=plain --max-workers=2 :app:assembleDebug :watchface:assembleDebug
```

Use the computer route's wireless setup and `adb pair`/`adb connect` commands. From the
repository root, install the local files, substituting the watch's actual connection address:

```text
adb -s WATCH_IP:CONNECTION_PORT install -r app/build/outputs/apk/debug/app-debug.apk
adb -s WATCH_IP:CONNECTION_PORT install -r watchface/build/outputs/apk/debug/watchface-debug.apk
adb -s WATCH_IP:CONNECTION_PORT shell am start -n io.github.antonkulaga.glucowatch/.ui.MainActivity
```

Select **Demo data** in Settings if build-time or saved settings selected another source.
Then add the face/tiles as above and disable debugging. Rebuild and reinstall after editing.
For an emulator, use the [simulator launcher](development.md#5-build-and-open-the-app) instead.

### Switching between debug and release

Debug and release use the same IDs (`io.github.antonkulaga.glucowatch` and
`io.github.antonkulaga.glucowatch.watchface`), with different signing keys for a typical
local debug build. Android will not update one with the other. The transport does not
matter: a signed release installed from a computer is still a release.

`INSTALL_FAILED_UPDATE_INCOMPATIBLE` indicates a signing conflict;
`INSTALL_FAILED_VERSION_DOWNGRADE` indicates a lower version code. Prefer a newer build
signed with the existing key. `-r` cannot override those requirements.

If you choose to switch signing keys, uninstall the affected package through watch
**Settings → Apps** and install the desired build. When switching both app and face,
each needs its own uninstall/reinstall. A conflict in one package does not block the
other package's installation. **Removing the watch app clears its credentials, cache,
settings and phone pairing.** Removing the face requires setting it up again.
Reconfigure the source and pair the apps again after reinstalling the watch app.
Keep a working GlucoPhone install; a watch-only debug test does not require wiping the phone.

## Update the watch packages

Download the new watch app and face from the same release. Enable wireless debugging,
reconnect with the current **connection port**, and repeat either installation route.
Pair the installer again only if needed. Install both over the existing matching releases;
**do not uninstall during a routine update**. Open GlucoWatch once, then disable debugging.
If you use GlucoPhone too, update it from the same release and check relay sync.
