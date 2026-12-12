# Clone, build and run on a simulator

This guide takes a fresh clone to a running **GlucoPhone** or **GlucoWatch** in the
Android Emulator. No account, sensor or physical device is needed. Use **Demo data** first.
For installation on devices, use the separate [phone](install-phone.md) and
[watch](install-watch.md) guides. For a pull request, continue to [CONTRIBUTING.md](../CONTRIBUTING.md).

[1. Tools](#1-install-the-tools) · [2. Clone](#2-clone-the-repository) ·
[3. SDK](#3-configure-the-android-sdk) · [4. Virtual devices](#4-create-the-virtual-devices) ·
[5. First run](#5-build-and-open-the-app) · [6. Checks](#6-check-your-change)

## 1. Install the tools

| Tool | Purpose | Required version or packages |
|---|---|---|
| [Git](https://git-scm.com/downloads) | Clone and contribute | A current Git installation |
| [JDK 21](https://adoptium.net/temurin/releases/?version=21) | Compile Kotlin/Java | A full JDK, including `javac`, version 21 |
| [Android Studio](https://developer.android.com/studio) | Install the SDK and create virtual devices | Complete its first-run SDK setup |
| [uv](https://docs.astral.sh/uv/getting-started/installation/) | Run the repository's Python tools | Uses Python 3.11+ and installs the script dependencies |

You can edit in any editor. Android Studio provides the SDK and Device Manager.
Use the committed Gradle wrapper; do not install Gradle separately. The repo pins
Gradle 9.1.0, Android Gradle Plugin 9.0.1 and Kotlin 2.2.21. Gradle can run on Java
17–25, but compilation requires an installed JDK 21. Using JDK 21 for both is simplest.

Windows installers for Java and uv, in PowerShell:

```powershell
winget install --id EclipseAdoptium.Temurin.21.JDK -e
winget install --id astral-sh.uv -e
```

On Debian, Ubuntu or Linux Mint (x86_64), `scripts/setup_linux.sh` does sections 1, 3 and 4
from the command line, without Android Studio: it installs JDK 21, the SDK packages below and
both AVDs, then builds the debug APKs. Run `bash scripts/setup_linux.sh` from the repository root
after [cloning](#2-clone-the-repository), then continue at [5. First run](#5-build-and-open-the-app).
It needs sudo and several GB of downloads, and it is safe to rerun after an interruption.
The JDK alone is `sudo apt install openjdk-21-jdk`.

Open a new terminal, then check `git --version`, `java -version`, `javac -version` and
`uv --version`. Both Java commands should report 21. If another Java wins, set `JAVA_HOME`
to the JDK 21 installation folder and put its `bin` first on `PATH`. In Android Studio,
select that JDK under **Settings → Build, Execution, Deployment → Build Tools → Gradle** too.
`uv run` can provision a compatible Python if none is installed.

## 2. Clone the repository

In PowerShell, Bash or zsh:

```text
git clone https://github.com/GlucoseDAO/glucowatch.git
cd glucowatch
```

Keep this terminal in the repository root for the following commands. If you already
intend to contribute, you can [fork first](../CONTRIBUTING.md#1-fork-and-create-a-branch)
and clone your fork instead. No `.env` file is needed for demo data.

The first setup needs internet to download SDK packages, Gradle and dependencies.
After installation, **Demo data** itself needs no network or credentials.

## 3. Configure the Android SDK

In Android Studio, open **SDK Manager** from **More Actions** on the welcome screen or
**Tools → SDK Manager** in an open project. Note its **Android SDK Location**.
Install and accept the licenses for:

- **SDK Platforms:** Android SDK Platform **36** (`compileSdk = 36` in all three apps).
- **SDK Tools:** Android SDK Build-Tools **36.0.0**, Android SDK Platform-Tools,
  Android Emulator, and Android SDK Command-line Tools (latest).
- The phone/Wear OS system images chosen in step 4. A system image is separate from the
  compile SDK: a newer emulator image does not replace SDK Platform 36.

Set `ANDROID_HOME` to that location and add the tools to this terminal's `PATH`.
Use your actual SDK location if different.

Windows PowerShell:

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA/Android/Sdk"
$env:Path = "$env:ANDROID_HOME/platform-tools;$env:ANDROID_HOME/emulator;$env:Path"
```

macOS, Bash/zsh:

```bash
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
```

Linux, Bash:

```bash
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
```

These changes apply to the current terminal. Persist them in your shell/user environment
if desired. Alternatively, Gradle and the launchers read a gitignored `local.properties`
in the repository root with `sdk.dir=/absolute/path/to/Android/sdk`. On Windows use forward
slashes, for example `sdk.dir=C:/Users/you/AppData/Local/Android/Sdk`. `ANDROID_HOME` takes
precedence for the launchers. Module-local release builds also need to find the SDK;
setting `ANDROID_HOME` covers those.

Check the setup:

```text
adb version
emulator -accel-check
```

CPU virtualization must be enabled. On Windows, enable **Windows Hypervisor Platform**
and virtualization in firmware if the acceleration check fails; a restart may be needed.
Linux uses KVM, macOS uses the platform hypervisor. Follow Android's
[VM acceleration instructions](https://developer.android.com/studio/run/emulator-acceleration#accel-vm).
Software **graphics** in our Windows launcher still needs working CPU virtualization.

## 4. Create the virtual devices

An **AVD (Android Virtual Device)** is the saved device configuration and its private storage.
The **Android Emulator** runs that AVD in a window. A phone AVD runs the phone APK;
a Wear OS AVD runs the watch APK and face. Create only the device you need first.

Open **More Actions → Virtual Device Manager** on the Studio welcome screen, or
**Tools → Device Manager**, then **Create Device**. Choose hardware, download a stable
system image, and set the AVD name on the final configuration screen:

| Target | Hardware profile | System image | AVD name for our launcher |
|---|---|---|---|
| Phone | A Pixel or similar phone | Android API 36 is a useful baseline; app minimum is API 29 | `glucowatch_phone` |
| Watch | Wear OS Large Round, or another round Wear OS profile | Wear OS 4/API 33 or later; choose an available stable Wear OS image | `Wear_OS_Large_Round` |

Choose `x86_64` images on Intel/AMD hosts; choose `arm64-v8a` on Apple Silicon.
Available images and profile labels depend on your SDK installation. You do not need a
particular Samsung firmware or a preview OS. An AVD simulates Android/Wear OS, not Samsung's
complete hardware or software. Android's [AVD guide](https://developer.android.com/studio/run/managing-avds)
explains the hardware and system-image choices.

The phone launcher also ensures **Google Chrome** is installed for browser flows. On an
x86_64 phone AVD without Chrome, its first run downloads an official Google API 36 image
(about **1.9 GB**), verifies its checksum and extracts the browser. The browser/cache stays
in gitignored `data/output/testing/browser/`, outside the apps' dependencies. Allow extra
disk space for the archive and extracted image. A phone image with Chrome already installed
avoids this download. The fallback browser APKs are **x86_64 only**: for an ARM phone AVD
without Chrome, use the [manual install](#manual-emulator-install) below for demo testing
and provide a compatible browser separately for portal tests.

Without Android Studio, install the images and create both AVDs with the SDK's
command-line tools (`cmdline-tools/latest/bin` on `PATH`). On Intel/AMD:

```text
sdkmanager "system-images;android-36;google_apis_playstore;x86_64" "system-images;android-36;android-wear-signed;x86_64"
avdmanager create avd -n glucowatch_phone -k "system-images;android-36;google_apis_playstore;x86_64" -d pixel_7
avdmanager create avd -n Wear_OS_Large_Round -k "system-images;android-36;android-wear-signed;x86_64" -d wearos_large_round
```

Answer `no` to the custom hardware profile question. The Play Store phone image includes
Chrome, so the phone launcher skips the 1.9 GB browser download described above.

Check the saved names:

```text
emulator -list-avds
```

The scripts **do not create AVDs**. If your device has another name, pass `--avd` followed
by the exact name from this list. The watch launcher tries `Wear_OS_Large_Round`, then
`glucowatch_gw6c`; the phone launcher expects `glucowatch_phone` unless overridden.

A stock round profile is enough for interactive testing. The screenshot tool creates
matched Galaxy watch sizes, including 432 × 432 px at density 340; see
[screenshots.md](screenshots.md) rather than changing your interactive AVD to capture store images.

## 5. Build and open the app

Run **one** of these from the repository root, in PowerShell, Bash or zsh:

```text
uv run scripts/run_emulator.py phone --demo
```

or, for the watch app **and** face:

```text
uv run scripts/run_emulator.py watch --demo
```

The launcher builds the debug APKs, starts or reuses the AVD, waits for boot, installs
the correct packages and opens the app. Expect the first dependency download/build and
first boot to take several minutes. Success ends with **App ready on emulator-5554**
(phone) or **App ready on emulator-5580** (watch). The app should show demo readings and a chart.
The watch launcher also selects the GlucoWatch face; open the app once if its complications
are empty. Add tiles through the watch's **Add tiles** screen.

On Windows the launcher uses **software graphics**, two virtual CPU cores, no snapshots,
and disables guest Vulkan and GuestAngle. Use it instead of the Studio play button on
machines affected by graphics freezes. Do not retry a failed software launch with
`-gpu auto` or `-gpu host`. Startup logs are in `data/output/emulator/` (gitignored).
macOS/Linux keep the emulator's default graphics selection. See Android's
[graphics guidance](https://developer.android.com/studio/run/emulator-acceleration#accel-graphics).

Leave the window open. After editing code, **rerun the same command** to rebuild,
reinstall and reopen. App data is preserved; `--demo` changes the selected source to demo.
Omit `--demo` when you want to keep a real source selected. Close the window to stop the
emulator, or use `adb -s emulator-5554 emu kill` (phone) / `adb -s emulator-5580 emu kill` (watch).

| Option | Effect |
|---|---|
| `--avd Your_AVD_Name` | Use an existing AVD with a different name |
| `--no-build` | Install existing debug APKs; code edits are not compiled |
| `--demo` | Select demo data without clearing app storage |
| `--dry-run` | Print the emulator command without building or booting |
| `--headless` | Run without a visible window, for diagnostics |

Close an existing headless emulator before requesting a window. The launchers reserve
`emulator-5554` for the phone and `emulator-5580` for the watch; close another AVD occupying
that port before switching. Start with one emulator on a resource-constrained machine.

### Test the phone–watch relay

First get each app running independently. With the default AVD names above:

```text
uv run scripts/run_paired.py --demo
```

This builds/opens both, bonds their virtual Bluetooth radios, compares and confirms the
apps' pairing codes, selects **Phone app** on the watch and checks a sync. It uses the
launchers' default AVD names and has no `--avd` option. Subsequent runs preserve the bond
and pairing. `--no-build` reuses APKs; `--repair` pairs the apps again. The automation matches
English UI labels; finish any first-boot setup and use English on both AVDs. If a different
system image presents other controls, bond the AVDs through their Bluetooth settings and
follow the [in-app pairing steps](usage.md#connect-your-phone-and-watch) manually.
The recorded paired emulator check used emulator 37.1 on Linux; results can differ with other images/SDKs.
The Windows API 36 phone/API 37 watch combination checked on 2026-12-10 launched both apps
but did not complete a Bluetooth bond; see [verification status](phone-link.md#what-is-verified).
Standalone testing does not need this optional pairing step. See also
[reset limits](phone-link.md#two-emulators); do not wipe AVD data for a routine pairing timeout.
A simulator result does not establish physical radio range or manufacturer background behavior.

## 6. Check your change

Windows PowerShell:

```powershell
.\gradlew.bat --console=plain --max-workers=2 :core:check
.\gradlew.bat --console=plain --max-workers=2 :app:assembleDebug :watchface:assembleDebug :phone:assembleDebug
```

macOS/Linux:

```bash
./gradlew --console=plain --max-workers=2 :core:check
./gradlew --console=plain --max-workers=2 :app:assembleDebug :watchface:assembleDebug :phone:assembleDebug
```

`:core:check` includes JVM tests and the Android API compatibility check (Animal Sniffer).
Building an APK does not launch it: rerun the simulator command and check the behavior you
changed with demo data. For script changes, run the relevant existing tests, for example
`uv run python -m unittest discover -s scripts -p test_emulator_tools.py`.
Then [commit, push your branch and open a PR](../CONTRIBUTING.md#3-commit-push-and-open-the-pull-request).

## Troubleshooting setup

| Symptom | Next step |
|---|---|
| Java 8/another Java selected, or no matching Java 21 toolchain | Set `JAVA_HOME`/`PATH` to JDK 21; check both `java` and `javac`; check Studio's Gradle JDK |
| SDK location not found | Set `ANDROID_HOME` in this terminal or root `local.properties` |
| Missing platform/build tools or license error | Install Platform 36 and Build-Tools 36.0.0 and accept licenses in SDK Manager |
| `sdkmanager` progress stops for minutes, or a download was cut off | Check whether `~/Android/Sdk` still grows (`du -sh`); if not, stop it and rerun with `SDKMANAGER_OPTS="-Djava.net.preferIPv4Stack=true"`. A rerun restarts the interrupted package |
| `Missing debug APK in …/apk/debug. Run again without --no-build.` | No APK was built yet, for example because an earlier Gradle run stopped at a failing test. Rerun the launcher without `--no-build`; it builds only `assembleDebug` |
| No default AVD found | Create it first; inspect `emulator -list-avds`; use `--avd` |
| Emulator is `offline` | Wait for boot; inspect startup logs; close a failed emulator before restarting |
| `more than one device/emulator` | Pass the exact target with `adb -s SERIAL`; inspect `adb devices -l` |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | Signing certificates differ; read the [switching-builds instructions](install-phone.md#switching-between-debug-and-release) before removing anything |
| `INSTALL_FAILED_VERSION_DOWNGRADE` | A higher version is installed; prefer a newer matching build; uninstalling clears local data |
| Host resolves a site, emulator says `ERR_NAME_NOT_RESOLVED` | Follow [emulator DNS diagnosis](emulator-dns.md); restart to apply an override, preserve AVD data |
| Emulator freezes or portal UI hangs | Keep software graphics; see [phone emulator diagnostics](phone-testing.md); do not wipe data as a routine fix |

### Manual emulator install

Use this if you already manage the emulator yourself or need to bypass x86_64 browser
provisioning. Build with the step 6 debug command, start the chosen AVD and wait until it
has booted. On Windows, configure **Software** graphics for that AVD before starting it.
Run `adb devices -l` and use the exact emulator serial. In the examples below replace
`emulator-5554` or `emulator-5580` if needed; paths with forward slashes work in both shells.

Phone:

```text
adb -s emulator-5554 install -r phone/build/outputs/apk/debug/phone-debug.apk
adb -s emulator-5554 shell am start -n io.github.antonkulaga.glucowatch.phone/.MainActivity
```

Watch:

```text
adb -s emulator-5580 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5580 install -r watchface/build/outputs/apk/debug/watchface-debug.apk
adb -s emulator-5580 shell am start -n io.github.antonkulaga.glucowatch/.ui.MainActivity
```

Select **Demo data** in the app. Long-press the watch's face → **Add watch face** →
**GlucoWatch face**; configure empty slots with GlucoWatch complication providers.

## Debug defaults in `.env`

This is optional. Prefer entering credentials in the app or using the phone's
[configuration import](configuration-import.md) when testing your own data.
To preload debug defaults, copy `.env.example` to `.env` (`Copy-Item .env.example .env`
in PowerShell; `cp .env.example .env` in Bash), then edit the copy privately.
Set `GLUCOWATCH_SOURCE` explicitly to `demo`, `share`, `nightscout` or `carelink` as needed.
The watch also accepts `phone`; use its pairing flow before selecting that source.
Do not rely on identical automatic source selection between phone, watch and desktop CLI.

Both Android debug builds embed the defaults they support, including **Dexcom, Nightscout,
CareLink username/password and phone Hugging Face token/model defaults**. They are extractable
from the APK: keep such APKs private. Release builds write empty developer defaults.
Environment variables override `.env`. Rebuild/reinstall after changing build-time defaults;
existing saved app settings may still take precedence. `--demo` selects demo at launch even
when account defaults exist. Never commit a filled `.env`, private configuration or tokens.

## Check a source from the desktop

These checks contact your selected source and need credentials. Put secrets in `.env`,
not command arguments. The CLI supports Share, Nightscout and CareLink, not demo.
From the repository root (replace `./gradlew` with `.\gradlew.bat` in PowerShell):

```bash
./gradlew -q --console=plain :core:run --args="--source share --hours 1 --predict"
./gradlew -q --console=plain :core:run --args="--source nightscout --hours 3 --predict"
```

Share needs sharing enabled and at least one follower. Nightscout needs `NIGHTSCOUT_URL`
and a read token for private sites. See [source setup](usage.md#connect-your-data) and
[CareLink](carelink.md) for its browser sign-in workflow.

## Add a forecast model in source

Implement `GlucosePredictor` in `core/` and register it in `Predictors.all`, both defined
in `core/src/main/kotlin/glucowatch/core/Prediction.kt`. `LinearTrendPredictor` is the
reference implementation. History is ordered oldest first and glucose is in mg/dL;
return `null` when there is insufficient usable data. Include meaningful core tests.
For user-imported ONNX models and runtime compatibility, see [prediction.md](prediction.md).
Do not commit model binaries. See [AGENTS.md](../AGENTS.md) for dependency constraints.

Release signing and module-local reproducible builds are maintainer work, separate from
the debug workflow above: [store publishing](store-publishing.md).
