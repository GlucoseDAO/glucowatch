# Install GlucoPhone on an Android phone

GlucoPhone requires **Android 10 or later (API 29)**. You can use it without a watch.
This guide covers a released APK and, separately, installing your own debug build.
For the watch packages, follow [watch installation](install-watch.md).

## Install a release

**With the computer you use for the watch (recommended).** Google is adding checks and waiting
times for apps installed on a phone from outside the Play Store; it has said installs from a
computer stay exempt.

1. Download `glucowatch-phone-<version>.apk` from the
   [latest release](https://github.com/GlucoseDAO/glucowatch/releases/latest) (under **Assets**)
   into the `platform-tools` folder, and open a terminal there. Steps 1 to 4 of the
   [watch guide](install-watch.md) show how.
2. On the phone, unlock **Developer options**: on most phones **Settings → About phone**, then tap
   **Build number** seven times.
3. In **Developer options**, turn on **USB debugging**.
4. Connect the phone to the computer with a USB cable and tap **Allow** on the phone.
5. On the computer, with your version number:

   ```bash
   ./adb -d install -r glucowatch-phone-0.1.20.04.apk
   ```

   It prints `Success`. `-d` means the phone on the cable.
6. Turn **USB debugging** off and unplug the phone.
7. Open **GlucoPhone**. It starts with **Demo data**, so you see a reading and a chart right away.
8. For your own data, open the **Connect** tab and follow [source setup](usage.md#connect-your-data).

**Without a computer.**

1. On the phone, open the [latest release](https://github.com/GlucoseDAO/glucowatch/releases/latest)
   and tap `glucowatch-phone-<version>.apk` under **Assets**. The other two files belong on a watch.
2. Tap the downloaded file. If Android asks, allow your browser to **Install unknown apps**, go back
   and tap **Install**. Newer Android versions may refuse or delay this for apps not registered
   with Google; the computer install is not affected.
3. Continue with steps 7 and 8 above.

[Obtainium](https://obtainium.imranr.dev/) can also install GlucoPhone and check for updates. Its
developers have said it will stop working on phones with Google's developer verification, so do
not depend on it. If you use it: **Add App** → `https://github.com/GlucoseDAO/glucowatch`, and set
**Filter APKs by Regular Expression** to `^glucowatch-phone-.*\.apk$`.

## Update a release

Install the newer phone APK the same way you installed the first one. Your settings and history
stay. **Do not uninstall first.** Update the watch from the same release:
[watch guide, Updating](install-watch.md#update-the-watch-packages). If Android refuses, read
[switching builds](#switching-between-debug-and-release).

## Install your local debug build

Complete [development setup](development.md) first. This path is for testing your source
changes on a physical Android phone; the simulator launcher targets emulators.

1. Enable the phone's Developer options (usually tap **Build number** seven times in
   **Settings → About phone → Software information**), then enable **USB debugging**.
2. Connect a data-capable USB cable to the computer and accept the phone's debugging prompt.
   If it does not appear on Windows, check the phone manufacturer's USB driver.
3. In the repository root, build the debug APK:

   Windows PowerShell:

   ```powershell
   .\gradlew.bat --console=plain --max-workers=2 :phone:assembleDebug
   ```

   macOS/Linux:

   ```bash
   ./gradlew --console=plain --max-workers=2 :phone:assembleDebug
   ```

4. Run `adb devices -l`. Find the physical phone's serial with status **device**, not
   `unauthorized` or `offline`. Use that serial even if an emulator is also connected.
5. Replace `PHONE_SERIAL` below with the actual serial, then run:

   ```text
   adb -s PHONE_SERIAL install -r phone/build/outputs/apk/debug/phone-debug.apk
   adb -s PHONE_SERIAL shell am start -n io.github.antonkulaga.glucowatch.phone/.MainActivity
   ```

6. Select **Demo data** in **Connect** for a test without credentials. Disable USB debugging
   and disconnect the cable when finished. The app remains installed.

Every `install` should print **Success**. If `adb` is missing, use the SDK `platform-tools`
path from [development setup](development.md#3-configure-the-android-sdk).
Android's [hardware-device guide](https://developer.android.com/studio/run/device)
has USB authorization and driver troubleshooting.

## Switching between debug and release

The phone app uses the **same package ID** for debug and release:
`io.github.antonkulaga.glucowatch.phone`. They cannot coexist. The signing certificate,
not whether the APK came from a computer, determines whether one can update the other.
A GitHub release installed with adb is still a release.

- **`INSTALL_FAILED_UPDATE_INCOMPATIBLE` / incompatible signature:** a local debug key
  differs from the release key (or another developer's debug key). Install a build signed
  with the existing key, or remove that package before changing keys.
- **`INSTALL_FAILED_VERSION_DOWNGRADE`:** the installed `versionCode` is higher. Prefer
  building/installing a newer compatible version. `-r` does not bypass signing or version checks.
- **App not installed:** check the package, Android version, certificate and version code;
  the generic message alone does not establish a signing conflict.

**Uninstalling deletes the phone app's private data**, including credentials, pairing,
local history and logs, photos and imported model files. Export anything you need first.
Files already exported to shared Downloads are separate; keep a copy of important exports.
If you choose to switch keys, uninstall **GlucoPhone** through **Settings → Apps**, install
the desired APK and configure it again. Pair with the watch again after reinstalling.
The watch app and face are separate packages and do not need removal for a phone-only change.
