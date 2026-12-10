# Install GlucoWatch on a Wear OS watch

**You need:** a watch with Wear OS 4 or later, a computer (Windows, Mac or Linux), and a Wi-Fi
network that both can join. The phone app is optional; step 17 installs it from the same computer.
Plan on 15 minutes.

**Why a computer:** a Wear OS watch accepts apps from outside the Play Store only over a developer
connection called `adb`. The computer is needed only to install; the apps run without it.

1. **On the computer, download the apps.** Open the
   [latest release](https://github.com/GlucoseDAO/glucowatch/releases/latest), scroll down to
   **Assets** and download:
   - `glucowatch-<version>.apk`: the watch app
   - `glucowatch-watchface-<version>.apk`: the watch face
   - `glucowatch-phone-<version>.apk`: the phone app, if you want it
2. **On the computer, download adb.** On
   [Android's platform-tools page](https://developer.android.com/tools/releases/platform-tools),
   download **SDK Platform-Tools** for your system and unzip it. You get a folder named
   `platform-tools`.
3. **Move the APK files into the `platform-tools` folder.**
4. **Open a terminal in the `platform-tools` folder.**
   - Windows: open the folder in File Explorer, click the address bar, type `powershell` and press Enter.
   - Mac: open Terminal, type `cd ` (with a space), drag the folder into the window and press Enter.
   - Linux: right-click inside the folder and choose **Open in Terminal**.
5. **On the watch, join the same Wi-Fi as the computer.** On a Galaxy Watch:
   **Settings → Connections → Wi-Fi**. Check that it says *Connected*. If it stays idle, turn the
   watch's Bluetooth off until step 13.
6. **On the watch, unlock Developer options.** On a Galaxy Watch: **Settings → About watch →
   Software information**, then tap **Software version** five times, until the watch says developer
   mode is on. On other watches: **Settings → System → About → Versions**, then tap
   **Build number** the same way.
7. **On the watch, turn on debugging.** Open **Settings → Developer options** (at the bottom of
   Settings). Turn on **ADB debugging**, then **Wireless debugging**, and tap **Allow** for this network.
8. **On the watch, start pairing.** Tap **Wireless debugging → Pair new device**. The watch shows a
   six-digit code and an address such as `192.168.1.23:37123`. Keep this screen open.
9. **On the computer, pair.** Type this with the address your watch shows, press Enter, then type
   the six-digit code:

   ```bash
   ./adb pair 192.168.1.23:37123
   ```

   It worked when it prints `Successfully paired`.
10. **On the watch, go back one screen.** The main **Wireless debugging** screen shows the address
    again with a **different port**, such as `192.168.1.23:41234`. Use this one from now on.
11. **On the computer, connect** with that address:

    ```bash
    ./adb connect 192.168.1.23:41234
    ```

    It worked when it prints `connected to`. If the watch asks whether to allow debugging, tap **Allow**.
12. **On the computer, install both watch files.** Use your address and version number. Typing the
    start of a file name and pressing Tab completes it.

    ```bash
    ./adb -s 192.168.1.23:41234 install -r glucowatch-0.1.20.04.apk
    ./adb -s 192.168.1.23:41234 install -r glucowatch-watchface-0.1.20.04.apk
    ```

    Each one prints `Success`.
13. **On the watch, turn debugging off.** In **Developer options**, turn off **Wireless debugging**,
    then **ADB debugging**. Turn Bluetooth back on if you turned it off. The apps stay installed.
14. **On the watch, open GlucoWatch** once. It starts with demo data, so you see a chart right away.
15. **Add the watch face.** Long-press the current watch face, swipe to the end, tap
    **Add watch face** and choose **GlucoWatch face**.
16. **Add tiles (optional).** Swipe left from the face to the end of the tiles, tap **Add tiles**
    and choose **Glucose**, **Glucose, time and heart** or **Glucose (light)**.
17. **Install the phone app (optional).** On the phone, unlock **Developer options** (on most
    phones: **Settings → About phone**, tap **Build number** seven times) and turn on
    **USB debugging**. Connect the phone to the computer with a USB cable and tap **Allow** on the
    phone. Then, on the computer:

    ```bash
    ./adb -d install -r glucowatch-phone-0.1.20.04.apk
    ```

    `-d` sends it to the phone on the cable, not to the watch. It prints `Success`. Turn
    **USB debugging** off again. No computer? See [phone installation](install-phone.md).
18. **Pair the phone and the watch (optional).** On the phone: **Connect** tab → **Watch** →
    **Pair a watch**. On the watch: **GlucoWatch → Settings → Pair with phone**. Allow
    **Nearby devices** on both when asked. When both screens show the same six-digit code, tap
    **Codes match** on both.
19. **Connect your glucose data.** Follow [data sources and pairing](usage.md#connect-your-data).

<a id="update-the-watch-packages"></a>

## Updating

The watch app, the face and the phone app should always be the same version.

1. Do steps 1 and 3 with the new release's files.
2. On the watch, turn on **ADB debugging** and **Wireless debugging** (step 7).
3. Do steps 10 to 12. The port can change every time you turn debugging on, so read it again on the
   watch. If `adb connect` fails, pair again with steps 8 and 9.
4. Turn debugging off (step 13) and open GlucoWatch once so the face refreshes.
5. Install the new phone app the same way as in step 17. Your settings stay. Do not uninstall first.

## If something goes wrong

| What you see | What to do |
|---|---|
| `adb` is "not recognized" or "command not found" | The terminal is not in the `platform-tools` folder, or `./` is missing before `adb`. Redo step 4. |
| `adb pair` fails or waits forever | The code and port stop working when you leave **Pair new device**. Open it again (step 8) and use the new code and port. Check that the watch says *Connected* on Wi-Fi. Office, hotel, guest and campus networks (eduroam often does) block devices from reaching each other; connect both to a phone hotspot instead. |
| `adb connect` says `failed to connect` or `connection refused` | You typed the pairing port. Use the port from the main **Wireless debugging** screen (step 10). |
| `no devices/emulators found` with `-d` | The phone is not seen over the cable. Use a data cable, not a charge-only one, turn on **USB debugging** and tap **Allow** on the phone. |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | A test copy built on another computer is installed, and Android will not replace it. Uninstall **GlucoWatch** and **GlucoWatch face** in the watch's **Settings → Apps**, or **GlucoPhone** on the phone, then install again. This deletes that copy's login and phone–watch pairing; set them up again afterwards. |
| `INSTALL_FAILED_VERSION_DOWNGRADE` | The device already has a newer version than the file. Download the latest release. |
| The face has empty slots | Open GlucoWatch once. Then long-press the face → **Customize** → tap the slot → **Glucose** or **Glucose chart**. |
| No heart rate on the face or tiles | Allow heart rate when the face asks, and tap **Allow heart rate** in **GlucoWatch → Settings**. |

Android's [wireless adb guide](https://developer.android.com/tools/adb#connect-to-a-device-over-wi-fi)
has more on connection problems.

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

Pair and connect as in steps 5 to 11 above. From the repository root, install the local files
with the watch's connection address:

```text
adb -s WATCH_IP:CONNECTION_PORT install -r app/build/outputs/apk/debug/app-debug.apk
adb -s WATCH_IP:CONNECTION_PORT install -r watchface/build/outputs/apk/debug/watchface-debug.apk
adb -s WATCH_IP:CONNECTION_PORT shell am start -n io.github.antonkulaga.glucowatch/.ui.MainActivity
```

Select **Demo data** in Settings if build-time or saved settings selected another source.
Then add the face and tiles (steps 15 and 16) and turn debugging off. Rebuild and reinstall after editing.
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
