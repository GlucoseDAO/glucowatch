# Install GlucoPhone on an Android phone

GlucoPhone requires **Android 10 or later (API 29)**. You can use it without a watch.
This guide covers a released APK and, separately, installing your own debug build.
For the watch packages, follow [watch installation](install-watch.md).

[Release install](#install-a-release) · [Updates](#update-a-release) ·
[Local debug build](#install-your-local-debug-build) · [Signing conflicts](#switching-between-debug-and-release)

## Install a release

1. On the phone, open the [latest GitHub release](https://github.com/GlucoseDAO/glucowatch/releases/latest)
   and expand **Assets**.
2. Download **`glucowatch-phone-<version>.apk`**. The other two APKs belong on a watch.
3. Open the downloaded APK. If Android asks, allow that browser/file manager to
   **Install unknown apps**, then finish installation. You can revoke that permission afterward.
4. Open **GlucoPhone**. A fresh release starts with **Demo data**. Check that the dashboard
   shows a reading and chart before connecting an account.
5. For your data, open **Connect** and follow [source setup](usage.md#connect-your-data).
   For a watch, install the [watch app and optional face](install-watch.md), then [pair the apps](usage.md#connect-your-phone-and-watch).

You do not need Android Studio, a JDK, uv or a computer to install the release on your phone.
If Android refuses to replace an existing install, read [switching builds](#switching-between-debug-and-release).

### Optional: manage phone updates with Obtainium

[Obtainium](https://obtainium.imranr.dev/) can install GlucoPhone and check its GitHub releases.
It installs on the **phone running Obtainium**; it does not transfer the watch packages.

1. Install Obtainium from its [official releases](https://github.com/ImranR98/Obtainium/releases/latest).
   Choose an APK compatible with your phone; use the universal APK if unsure.
2. In Obtainium → **Add App**, enter `https://github.com/GlucoseDAO/glucowatch`.
3. Set **Filter APKs by Regular Expression** to:

   ```text
   ^glucowatch-phone-.*\.apk$
   ```

4. Add the app and tap **Install**. Allow Obtainium to **Install unknown apps** if Android asks.
   If an APK chooser appears, choose `glucowatch-phone-<version>.apk`.

The filter selects the phone APK from a release containing all three packages. See
[Obtainium's source options](https://wiki.obtainium.imranr.dev/sources/).

## Update a release

Download the newer phone APK and open it, or install the update from Obtainium.
An update with the same signing certificate and an equal or higher `versionCode` preserves
app storage. **Do not uninstall as part of a routine update.** Update any watch packages
from the same release using the [watch guide](install-watch.md#update-the-watch-packages).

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
