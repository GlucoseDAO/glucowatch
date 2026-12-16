# Install GlucoWatch on a Wear OS watch

The watch app and face require **Wear OS 4 or later**. Download the files from the
[latest release](https://github.com/GlucoseDAO/glucowatch/releases/latest), under **Assets**:

| File | Install on | Purpose |
|---|---|---|
| `glucowatch-<version>.apk` | Watch | App, glucose readings, complications and tiles |
| `glucowatch-watchface-<version>.apk` | Watch | Optional GlucoWatch face, used with the watch app |
| `glucowatch-phone-<version>.apk` | Android phone | GlucoPhone; follow [phone installation](install-phone.md) |

Use the same release for your installed packages. You can use another face with GlucoWatch's
complications without installing our face.

## Choose an installation route

| Route | What you need | Instructions |
|---|---|---|
| **Computer with adb** — the main walkthrough | Windows, Mac or Linux and the watch on the same Wi-Fi | [Install from a computer](#install-a-release-from-a-computer) |
| **GlucoPhone, full build** (from 0.1.31) | The phone and watch on the same Wi-Fi; the full phone app | [Install from GlucoPhone](#install-from-glucophone-full-build) |
| **Android phone with Wear Installer 2** — optional | The phone and watch on the same Wi-Fi; a third-party installer on the phone | [Optional phone route](#install-a-release-from-your-phone-optional) |

> **Warning: Wear Installer 2 works on some phone and watch combinations and fails on others.**
> One tester installed with it at once; another spent an hour on it with no result. If it has not
> connected within ten minutes, stop and use the computer route, which works the same everywhere.

Wear Installer 2 is an option, not the default. Both routes install the same release APKs. Obtainium on a phone updates phone apps;
it does not transfer the watch APKs. GlucoPhone's Bluetooth pairing does not install apps either.
Each release carries several APKs, so Obtainium needs a filter per app (**Filter APKs by Regular Expression**): the
phone app `^glucowatch-phone-full-.*\.apk$` (full build) or `^glucowatch-phone-[0-9].*\.apk$` (free build), the watch
app `^glucowatch-full-.*\.apk$` (full build, from 0.1.29) or `^glucowatch-[0-9].*\.apk$` (free build), the watch face
`^glucowatch-watchface-.*\.apk$`. The last two apply only to an Obtainium installed on the watch itself.

Both routes need the watch setup below. A computer is needed only for the computer route;
GlucoWatch runs without it afterward.

## Enable Developer options and wireless debugging

Do these steps **on the watch**, including when you install from a phone:

1. Join the same Wi-Fi as the installing phone or computer. On a Galaxy Watch, open
   **Settings → Connections → Wi-Fi** and check that it says **Connected**.
2. Unlock Developer options. On a Galaxy Watch, open **Settings → About watch → Software
   information** and tap **Software version** repeatedly until developer mode is enabled.
   On other watches, look under **Settings → System → About → Versions** and tap **Build number**.
3. Go back to the main **Settings** screen, scroll to the bottom, and open **Developer options**.
   Turn on **ADB debugging**, if shown, accept its prompt, and enable **Wireless debugging**.
   Allow the Wi-Fi network when asked.
4. Open **Wireless debugging → Pair new device** when your installer is ready. Keep that screen
   open while pairing: it shows a six-digit code and an address with a **pairing port**.
5. After pairing, go back to the main **Wireless debugging** screen. Its address has a separate
   **connection port**. Use that port to connect and install, not the pairing port.

For example, `192.168.1.23:37123` might be the pairing address and
`192.168.1.23:41234` the connection address. Use the actual values on your watch; the ports can
change when debugging restarts. This developer connection is separate from the watch's normal
phone setup and from GlucoPhone's six-digit Bluetooth pairing.

Enabling debugging here lets an installer reach the watch. You are still installing the signed
release, and do not need to build a debug APK. See Android's
[Wear OS wireless debugging guide](https://developer.android.com/training/wearables/get-started/debugging).

## Install a release from a computer

You need only Android's platform-tools, not Android Studio or a JDK, to install release APKs.

1. On the computer, download the watch app and optional face from **Assets** in the
   [latest release](https://github.com/GlucoseDAO/glucowatch/releases/latest).
2. Download **SDK Platform-Tools** for your system from
   [Android's platform-tools page](https://developer.android.com/tools/releases/platform-tools)
   and unzip it. You get a folder named `platform-tools`.
3. Move the downloaded APKs into that folder.
4. Open a terminal there. On Windows, open the folder in File Explorer, type `powershell` in
   its address bar and press Enter. On Mac or Linux, open Terminal and change to that folder.
5. Complete [watch debugging setup](#enable-developer-options-and-wireless-debugging).
6. With **Pair new device** still open on the watch, pair using its address and enter the
   six-digit code when asked:

   ```text
   ./adb pair 192.168.1.23:37123
   ```

   On Windows PowerShell, use `.\adb.exe` instead of `./adb` throughout these commands.
   Pairing succeeds when it prints `Successfully paired`.
7. Go back to the watch's main **Wireless debugging** screen. Connect with its **connection
   address**, which has a different port:

   ```text
   ./adb connect 192.168.1.23:41234
   ./adb devices -l
   ```

   Look for `connected to` and a device with status `device`. Accept any authorization prompt.
8. Install with that connection address and your downloaded file names. These examples use
   `0.1.26`; replace the address and version with yours:

   ```text
   ./adb -s 192.168.1.23:41234 install -r glucowatch-0.1.26.apk
   ./adb -s 192.168.1.23:41234 install -r glucowatch-watchface-0.1.26.apk
   ```

   Install the face only if you use it. Each installation should print `Success`. `-s` selects
   the watch even when a phone is also connected. `-r` keeps the installed app's data during an update.
9. Continue with [After installation](#after-installation), then turn debugging off.

## Install from GlucoPhone (full build)

From 0.1.31 the full phone app (`glucowatch-phone-full-<version>.apk`) installs the watch app and the face itself. It
works on a watch with no GlucoWatch, replaces the free watch app (your data on the watch stays) and updates an older
full one. It installs the full watch app and the face of the phone's own version, downloaded from GitHub and checked
before they are sent.

1. Put the phone and the watch on the same Wi-Fi.
2. On the watch, turn on Developer options, ADB debugging and Wireless debugging, as in
   [Enable Developer options and wireless debugging](#enable-developer-options-and-wireless-debugging).
3. On the watch, open **Wireless debugging → Pair new device**. It shows a six-digit code and an address with a port.
4. In GlucoPhone, open **About → Install on watch**. Type the code and the address with its port, then tap
   **Pair and install**.
5. If the phone says it could not find the watch's debugging port, type the port shown on the watch under
   **Wireless debugging → IP address & port** into the third field and tap again. That port differs from the pairing one.
6. When the phone shows that both are on the watch, open GlucoWatch on the watch and pair it with the phone
   ([After installation](#after-installation)). Then turn Wireless debugging off on the watch.

Later updates need no debugging: the phone sends them over the paired link and the watch asks once to install.

Checked on two emulators on 2026-12-12 (pairing with the code, connecting, both packages installed); not yet on a
real watch.

## Install a release from your phone (optional)

[Wear Installer 2](https://play.google.com/store/apps/details?id=org.freepoc.wearinstaller2) is a
third-party option for an **Android phone**. Its [developer's instructions](https://freepoc.org/wear-installer-2-help-page/)
cover device differences. It is not needed on the watch.

> **It works on some phones and watches and not on others** (see the warning [above](#choose-an-installation-route)).
> Give it ten minutes at most, then use the [computer route](#install-a-release-from-a-computer).

1. Download `glucowatch-<version>.apk` and the optional `glucowatch-watchface-<version>.apk`
   into the phone's **Downloads** folder. The `-phone-` APK belongs on the phone.
2. Install Wear Installer 2 on the phone. Complete the [watch debugging setup](#enable-developer-options-and-wireless-debugging)
   with both devices on the same Wi-Fi.
3. In Wear Installer 2, enter the watch's IP address and tap **Done**. Open its menu →
   **Pair with watch → Enable**.
4. On the watch, tap **Pair new device**. In the phone's pairing dialog, enter the six-digit
   code, a space, then the **pairing port**. Tap **Done** and wait for pairing success.
5. Return to the watch's main Wireless debugging screen. Enter its **connection port** in
   Wear Installer 2's port field. It differs from the pairing port.
6. Choose **Custom APK**, select the downloaded watch-app APK and tap **Install**. Repeat
   for the face if used. Choose the files in Downloads rather than extracting the phone app.
7. Follow [After installation](#after-installation) and turn debugging off. For later updates,
   reconnect using the current connection port; pair again only if needed.

If pairing or installation fails, see [troubleshooting](#if-something-goes-wrong) or use the
[computer route](#install-a-release-from-a-computer). An installer cannot bypass Android's
signing-key or version checks.

## After installation

1. Open **GlucoWatch** on the watch once. A fresh install starts with demo data; an update
   keeps your existing source and settings.
2. For our face, long-press the current watch face → **Add watch face → GlucoWatch face**.
   If a slot is empty, customize it and select a GlucoWatch **Glucose** or **Glucose chart** provider.
   The face has nine clocks. Long-press the face, tap the pencil and turn the crown (or swipe) on the **Clock**
   page: **Classic** (the default, hour over minutes in the middle), **Gluco Arc** (large digits behind the chart,
   reading in the middle), **Gluco Arc Side** (large digits on the right), **Gluco Arc Lite** (thin digits on the
   right), **Classic Side** (thin upright digits on the right) **Gluco Arc Lite Curved** (thin digits bent along
   the rim), **Iris** (the last two hours and the forecast as spikes around the rim, one every five minutes, with
   the reading and a small clock inside), **Technical** (hour and minutes on one line at the top) and **Technical Side Chubby** (a tall
   hour over minutes on the right, behind a thin split). The reading, its change and its age stay on
   the left on all but Iris, outlined in black; only the line crosses the face. The forecast ("85 in 30 min") is in the
   bottom middle on Classic and on the left on the others. Update both the watch app and the face to get this
   layout: with the new app and an older face the forecast words can be missing. In the dimmed always-on state the
   large digits of Gluco Arc are faint under the reading.
3. To add tiles, swipe to the end of the tiles → **Add tiles**, then choose **Glucose**,
   **Glucose, time and heart** or **Glucose (light)**. Grant heart-rate access if you use it.
4. Turn off **Wireless debugging** and **ADB debugging** in the watch's Developer options.
   Normal fetching and Bluetooth relay do not need them.
5. To use GlucoPhone, follow [phone installation](install-phone.md), then
   [pair the apps and choose your data source](usage.md#connect-your-phone-and-watch).

<a id="update-the-watch-packages"></a>

## Updating

**Which build is on the watch:** GlucoWatch → **Settings → Watch info** shows the build and its version, for
example *Full · 0.1.34* or *F-Droid · 0.1.34*.

**The full build updates itself.** On the same screen, tap **Check for updates**. The watch asks
[GitHub Releases](https://github.com/GlucoseDAO/glucowatch/releases) for the latest release, with no phone and
no account, and nothing about you or the watch is sent. If there is a newer one, **Download** fetches the watch
app, and the face too when a GlucoWatch face is installed (about 3 MB), and **Install update** hands them to
Android, which asks you to confirm each. The first time, Android also asks you to allow GlucoWatch to install
apps. Wireless debugging is not needed for this. A full watch paired with the full GlucoPhone can still get its
update from the phone, as before. The F-Droid build has no updater of its own: update it through F-Droid, or by
hand as below. This self-update arrives with the first release after 0.1.33; a 0.1.33 watch is updated once more
by hand or from the phone.

**By hand:**

Download the new release's watch APKs and repeat the installation route you chose. With Wear
Installer 2, use **Custom APK** again; with a computer, use `adb install -r` again. Read the current
connection port from the watch and reconnect. Pair again only if the existing pairing no longer works.

**Do not uninstall during a routine update.** A release signed with the same key and a higher
version code updates in place, keeping settings, history and app pairing. Update GlucoPhone from
the same release if used. Open GlucoWatch once afterward and turn debugging off.

## If something goes wrong

| What you see | What to check |
|---|---|
| No Developer options | Tap the watch's **Software version** or **Build number** until the confirmation appears, then return to the main Settings screen and scroll down. |
| `adb` is not recognized or found | Open the terminal in `platform-tools`. Use `.\adb.exe` on Windows or `./adb` on Mac/Linux. |
| Pairing fails | Keep **Pair new device** open; use its current code and pairing port. Check Wi-Fi connectivity. |
| Connection refused or timed out | Use the current connection port from the main Wireless debugging screen. Check both devices are on the same network; guest networks may isolate devices. |
| Wear Installer 2 cannot connect | Recheck IP and both ports. A VPN or network isolation can interfere. Try a trusted shared network, or use the computer route. |
| Wear Installer 2 says Watch APK not found | Choose **Custom APK** and the downloaded watch APK. GlucoPhone does not contain an embedded watch installer. |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | The installed package has a different signing key, often from a debug build. Use an update signed with that key, or read [switching builds](#switching-between-debug-and-release) before removing anything. |
| `INSTALL_FAILED_VERSION_DOWNGRADE` | The installed version code is higher. Use a newer compatible release; changing installer will not bypass it. |
| Empty face slots | Open GlucoWatch once, then choose its complication providers in the face customization screen. |
| No heart rate | Grant the face's heart-rate permission and tap **Allow heart rate** in GlucoWatch Settings for tiles. |

Android's [wireless adb guide](https://developer.android.com/tools/adb#connect-to-a-device-over-wi-fi)
has more on connection problems. Report the exact error, watch model, Wear OS version and APK file name;
a generic installation failure does not establish a signing conflict.

## For developers

### Install your local debug build

Complete [development setup](development.md), then build from the repository root:

Windows PowerShell:

```powershell
.\gradlew.bat --console=plain --max-workers=2 :app:assembleDebug :watchface:assembleDebug
```

macOS/Linux:

```bash
./gradlew --console=plain --max-workers=2 :app:assembleDebug :watchface:assembleDebug
```

Enable [wireless debugging](#enable-developer-options-and-wireless-debugging), then pair and connect as in the [computer route](#install-a-release-from-a-computer). From the repository root, install the local files
with the watch's connection address:

```text
adb -s WATCH_IP:CONNECTION_PORT install -r app/build/outputs/apk/debug/app-debug.apk
adb -s WATCH_IP:CONNECTION_PORT install -r watchface/build/outputs/apk/debug/watchface-debug.apk
adb -s WATCH_IP:CONNECTION_PORT shell am start -n io.github.antonkulaga.glucowatch/.ui.MainActivity
```

Select **Demo data** in Settings if build-time or saved settings selected another source.
Then [add the face and tiles](#after-installation) and turn debugging off. Rebuild and reinstall after editing.
For an emulator, use the [simulator launcher](development.md#5-build-and-open-the-app) instead.

### Switching between debug and release

Debug and release use the same IDs (`io.github.antonkulaga.glucowatch` and
`io.github.antonkulaga.glucowatch.watchface`), with different signing keys for a typical
local debug build. Android will not update one with the other. The transport does not
matter: a signed release installed from a computer is still a release.

`INSTALL_FAILED_UPDATE_INCOMPATIBLE` indicates a signing conflict;
`INSTALL_FAILED_VERSION_DOWNGRADE` indicates a lower version code. Prefer a newer build
signed with the existing key. `-r` cannot override those requirements.

If you choose to switch signing keys, uninstall the affected package and install the desired build:
the app through watch **Settings → Apps**, the face with
`adb -s WATCH_IP:CONNECTION_PORT uninstall io.github.antonkulaga.glucowatch.watchface`. When switching both app and face,
each needs its own uninstall/reinstall. A conflict in one package does not block the
other package's installation. **Removing the watch app clears its credentials, cache,
settings and phone pairing.** Removing the face requires setting it up again.
Reconfigure the source and pair the apps again after reinstalling the watch app.
Keep a working GlucoPhone install; a watch-only debug test does not require wiping the phone.
