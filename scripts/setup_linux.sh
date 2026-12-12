#!/usr/bin/env bash
# Command-line setup for docs/development.md on Debian, Ubuntu or Linux Mint (x86_64).
# Installs JDK 21, the Android SDK without Android Studio, the two AVDs the launchers expect
# (glucowatch_phone, Wear_OS_Large_Round) and uv, then builds the debug APKs.
#
#   bash scripts/setup_linux.sh                 # from the repository root
#   bash scripts/setup_linux.sh --with-studio   # also install Android Studio (Flatpak)
#
# Safe to rerun: finished steps are skipped and an interrupted SDK download starts again.
# An existing SDK, cmdline-tools folder and local.properties are kept; nothing is deleted.
# Environment: ANDROID_HOME (default ~/Android/Sdk). Needs sudo for apt.
set -euo pipefail

# Pinned downloads, each checked against its SHA-256 before use. To update, take the new
# file name from https://developer.android.com/studio#command-line-tools-only and the uv
# release from https://github.com/astral-sh/uv/releases, with the SHA-256 each page lists.
CLT_ZIP="commandlinetools-linux-17093898_latest.zip"
CLT_SHA256="c71a5ad028f8cd0ed744b0876beb0007f93d082a7ba3e215685bb2b6420da9d3"
UV_VERSION="0.13.15"
UV_SHA256="0bfe1e1319fcf977189b2cae1e39de6525f9412714a580b5c6d209d03e7dceab"

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
WITH_STUDIO=0
[[ "${1:-}" == "--with-studio" ]] && WITH_STUDIO=1
# sdkmanager can stall without an error on networks with broken IPv6.
export SDKMANAGER_OPTS="${SDKMANAGER_OPTS:--Djava.net.preferIPv4Stack=true}"

step() { printf '\n\033[1;36m==> %s\033[0m\n' "$*"; }
warn() { printf '\033[1;33m!! %s\033[0m\n' "$*"; }

# check_sha256 FILE SHA256: stop the script if the download is not the pinned file.
check_sha256() {
  echo "$2  $1" | sha256sum -c --quiet - ||
    { warn "Checksum mismatch for $(basename "$1"): the download is damaged or not the pinned file."; exit 1; }
}

# accept_licenses: answer yes to every licence; on a failure show sdkmanager's output and stop.
# (pipefail is off inside so that `yes` ending on SIGPIPE is not mistaken for a failure.)
accept_licenses() {
  local log; log="$(mktemp)"
  if ! (set +o pipefail; yes | sdkmanager --licenses >"$log" 2>&1); then
    tail -n 20 "$log"
    warn "sdkmanager --licenses failed (output above)."
    rm -f "$log"
    exit 1
  fi
  rm -f "$log"
}

[[ "$(uname -m)" == "x86_64" ]] || { warn "This script uses x86_64 system images; on ARM follow docs/development.md."; exit 1; }
command -v apt-get >/dev/null || { warn "apt-get not found; this script covers Debian, Ubuntu and Mint."; exit 1; }

step "1/8 System packages: JDK 21, git, unzip, curl, KVM (sudo)"
sudo apt-get update -qq
sudo apt-get install -y openjdk-21-jdk git unzip curl qemu-kvm cpu-checker
JAVAC="$(ls /usr/lib/jvm/java-21-openjdk-*/bin/javac | head -1)"
JDK21="$(dirname "$(dirname "$(readlink -f "$JAVAC")")")"
export JAVA_HOME="$JDK21" PATH="$JDK21/bin:$PATH"
java -version 2>&1 | head -1
javac -version

step "2/8 Emulator acceleration (KVM)"
if [[ -e /dev/kvm ]]; then
  if ! id -nG | grep -qw kvm; then
    sudo usermod -aG kvm "$USER"
    warn "Added $USER to the kvm group. Log out and in if the emulator reports a KVM permission error."
  fi
else
  warn "/dev/kvm is missing: enable Intel VT-x or AMD-V/SVM in firmware, or the emulator will not start."
fi

step "3/8 Android command-line tools in $SDK"
mkdir -p "$SDK/cmdline-tools"
if [[ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]]; then
  TMP="$(mktemp -d)"
  curl -fL --progress-bar -o "$TMP/clt.zip" "https://dl.google.com/android/repository/$CLT_ZIP"
  check_sha256 "$TMP/clt.zip" "$CLT_SHA256"
  unzip -q "$TMP/clt.zip" -d "$TMP"
  if [[ -e "$SDK/cmdline-tools/latest" ]]; then
    # An unusable folder (an interrupted run, a hand install) is moved aside, never deleted.
    OLD="$SDK/cmdline-tools/latest.old-$(date +%Y%m%d-%H%M%S)"
    mv "$SDK/cmdline-tools/latest" "$OLD"
    warn "$SDK/cmdline-tools/latest had no working sdkmanager; moved it to $OLD."
  fi
  mv "$TMP/cmdline-tools" "$SDK/cmdline-tools/latest"
  rm -rf "$TMP"
fi
export ANDROID_HOME="$SDK"
export PATH="$SDK/cmdline-tools/latest/bin:$SDK/platform-tools:$SDK/emulator:$PATH"

step "4/8 SDK packages and system images (several GB)"
accept_licenses
AVAIL="$(sdkmanager --list 2>&1)" ||
  { tail -n 20 <<<"$AVAIL"; warn "sdkmanager --list failed (output above); check the network or a proxy."; exit 1; }
PHONE_IMG="system-images;android-36;google_apis_playstore;x86_64"   # includes Chrome
grep -qF "$PHONE_IMG" <<<"$AVAIL" || PHONE_IMG="system-images;android-36;google_apis;x86_64"
WATCH_IMG="system-images;android-36;android-wear-signed;x86_64"     # as in docs/screenshots.md
grep -qF "$WATCH_IMG" <<<"$AVAIL" || WATCH_IMG="system-images;android-34;android-wear;x86_64"
echo "Phone image: $PHONE_IMG"
echo "Watch image: $WATCH_IMG"
sdkmanager --install "platform-tools" "emulator" "platforms;android-36" "build-tools;36.0.0" \
  "$PHONE_IMG" "$WATCH_IMG"
accept_licenses

step "5/8 Virtual devices"
AVDS="$(emulator -list-avds 2>/dev/null || true)"
grep -qx glucowatch_phone <<<"$AVDS" ||
  echo no | avdmanager create avd -n glucowatch_phone -k "$PHONE_IMG" -d pixel_7
grep -qx Wear_OS_Large_Round <<<"$AVDS" ||
  echo no | avdmanager create avd -n Wear_OS_Large_Round -k "$WATCH_IMG" -d wearos_large_round
emulator -list-avds
emulator -accel-check || warn "Acceleration check failed; see step 2."

step "6/8 uv"
if ! command -v uv >/dev/null && [[ ! -x "$HOME/.local/bin/uv" ]]; then
  TMP="$(mktemp -d)"
  UV_TGZ="uv-x86_64-unknown-linux-gnu.tar.gz"
  curl -fL --progress-bar -o "$TMP/$UV_TGZ" \
    "https://github.com/astral-sh/uv/releases/download/$UV_VERSION/$UV_TGZ"
  check_sha256 "$TMP/$UV_TGZ" "$UV_SHA256"
  tar -xzf "$TMP/$UV_TGZ" -C "$TMP"
  mkdir -p "$HOME/.local/bin"
  install -m 755 "$TMP/uv-x86_64-unknown-linux-gnu/uv" "$TMP/uv-x86_64-unknown-linux-gnu/uvx" "$HOME/.local/bin/"
  rm -rf "$TMP"
fi
export PATH="$HOME/.local/bin:$PATH"
uv --version

step "7/8 JAVA_HOME and ANDROID_HOME in ~/.bashrc; sdk.dir in local.properties"
MARK="# >>> glucowatch >>>"
if ! grep -qF "$MARK" ~/.bashrc; then
  cat >> ~/.bashrc <<EOF

$MARK
export JAVA_HOME="$JDK21"
export ANDROID_HOME="$SDK"
export PATH="\$JAVA_HOME/bin:\$ANDROID_HOME/cmdline-tools/latest/bin:\$ANDROID_HOME/platform-tools:\$ANDROID_HOME/emulator:\$HOME/.local/bin:\$PATH"
# <<< glucowatch <<<
EOF
fi
# Set sdk.dir and keep every other line of an existing local.properties. The new file is
# written in full beside the old one, then moved over it with the old file's permissions;
# if the old file cannot be read, the script stops before writing anything.
PROPS="$REPO/local.properties"
PROPS_TMP="$(mktemp "$REPO/.local.properties.XXXXXX")"
if [[ -e "$PROPS" ]]; then
  rc=0
  grep -v '^[[:space:]]*sdk\.dir[[:space:]]*[=:]' "$PROPS" >"$PROPS_TMP" || rc=$?
  if (( rc > 1 )); then   # grep: 1 means no other lines, 2 a read error
    rm -f "$PROPS_TMP"
    warn "Could not read $PROPS; left it unchanged. Fix its permissions and rerun."
    exit 1
  fi
fi
echo "sdk.dir=$SDK" >>"$PROPS_TMP"
if [[ -e "$PROPS" ]]; then chmod --reference="$PROPS" "$PROPS_TMP"; else chmod 644 "$PROPS_TMP"; fi
mv -f "$PROPS_TMP" "$PROPS"

if [[ $WITH_STUDIO -eq 1 ]]; then
  step "Android Studio (Flatpak)"
  flatpak install -y flathub com.google.AndroidStudio ||
    warn "Flatpak install failed; Studio is optional for the command-line route."
fi

step "8/8 Build: the checks from docs/development.md section 6"
cd "$REPO"
./gradlew --console=plain --max-workers=2 :core:check
./gradlew --console=plain --max-workers=2 :app:assembleDebug :watchface:assembleDebug :phone:assembleDebug

step "Done. Open a new terminal (or: source ~/.bashrc), then run one emulator at a time:"
echo "  uv run scripts/run_emulator.py phone --demo"
echo "  uv run scripts/run_emulator.py watch --demo"
