#!/usr/bin/env bash
# Standalone Android build. No Gradle plugins, network fetches or old dex files.
set -euo pipefail
cd "$(dirname "$0")"
export LC_ALL=C.UTF-8
# The test app has its own Android identity and save directory. Keep the
# native JNI class names identical and leave legacy billing/network code disabled.
suffix=''
manifest_flags=()
if [[ $# == 1 && $1 == --playtest ]]; then
    suffix=-playtest
    manifest_flags=(--rename-manifest-package org.aurumblade.offline.playtest
                    --replace-version --version-code 10002 --version-name 1.0.0-arm64-duo)
elif [[ $# != 0 ]]; then
    echo "Usage: $0 [--playtest]" >&2
    exit 2
fi
apk="AurumBlade-Android14-arm64$suffix.apk"
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Set ANDROID_HOME to the Android SDK}}
BT="$SDK/build-tools/${BUILD_TOOLS_VERSION:-34.0.0}"
API="$SDK/platforms/android-34/android.jar"
if [[ -n ${JAVA_HOME:-} ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
if [[ -z ${ANDROID_CC:-} ]]; then
    NDK=${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:?Set ANDROID_NDK_HOME to the Android NDK}}
    ANDROID_CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang"
fi
for exe in "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner" "$ANDROID_CC"; do
    [[ -x $exe ]] || { echo "Missing Android tool: $exe" >&2; exit 1; }
done
[[ -f $API ]] || { echo "Missing $API" >&2; exit 1; }

# Use a clean staging area so a stale file cannot be picked up by aapt/d8.
work="build/android$suffix"
rm -rf "$work"
mkdir -p "$work"/{java,dex,lib/arm64-v8a}
python3 tools/prepare.py "$work/gen" "$@"
defined=()
if [[ $# == 1 ]]; then defined=(-DPLAYTEST); fi
flags=(-std=c11 -O2 -DNDEBUG -fPIC -fvisibility=hidden -ffixed-x18 -fstack-protector-strong
       -Inative -I"$work/gen")
"$ANDROID_CC" "${flags[@]}" "${defined[@]}" -c "$work/gen/game.c" -o "$work/game.o"
if [[ $# == 1 ]]; then parts=(runtime bridge custom); else parts=(runtime bridge); fi
for part in "${parts[@]}"; do
    "$ANDROID_CC" "${flags[@]}" "${defined[@]}" -Wall -Wextra -Werror -c "native/$part.c" -o "$work/$part.o"
done
"$ANDROID_CC" -shared -Wl,-soname,libaurum.so -Wl,--no-undefined -Wl,-z,max-page-size=16384 \
    -Wl,-z,relro,-z,now,-z,noexecstack -Wl,-s $(for part in game "${parts[@]}"; do echo "$work/$part.o"; done) \
    -lGLESv1_CM -lm -o "$work/lib/arm64-v8a/libaurum.so"

javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$BT/core-lambda-stubs.jar:$API" \
    -d "$work/java" app/java/org/aurumblade/offline/*.java
"$BT/d8" --release --min-api 26 --lib "$API" --output "$work/dex" \
    "$work"/java/org/aurumblade/offline/*.class
"$BT/aapt2" compile --dir "$work/gen/res" -o "$work/res.zip"
# SoundPool/MediaPlayer open the original MP3s by file descriptor (stored, not deflated).
"$BT/aapt2" link -I "$API" --manifest "$work/gen/AndroidManifest.xml" -A "$work/gen/assets" \
    "${manifest_flags[@]}" -0 mp3 -0 arsc -o "$work/unsigned.apk" "$work/res.zip"
python3 - "$work" <<'PY'
import sys
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
root = Path(sys.argv[1])
with ZipFile(root / 'unsigned.apk', 'a', compression=ZIP_DEFLATED) as apk:
    apk.write(root / 'dex/classes.dex', 'classes.dex')
    so = 'lib/arm64-v8a/libaurum.so'
    apk.write(root / so, so)
PY
"$BT/zipalign" -f 4 "$work/unsigned.apk" "$work/aligned.apk"

# A personal test key lives outside the repository. Supply your own keystore
# and password via the environment when building updates for other users.
if [[ -z ${SIGNING_KEYSTORE:-} ]]; then
    SIGNING_KEYSTORE="$HOME/.android/aurum-local.p12"
    export SIGNING_PASSWORD=android
    if [[ ! -f $SIGNING_KEYSTORE ]]; then
        mkdir -p "$HOME/.android"
        (umask 077; keytool -genkeypair -keystore "$SIGNING_KEYSTORE" -storetype PKCS12 \
             -storepass:env SIGNING_PASSWORD -alias aurum -keyalg RSA -keysize 3072 \
             -validity 10000 -dname 'CN=Aurum Offline Local Build')
    fi
fi
"$BT/apksigner" sign --ks "$SIGNING_KEYSTORE" --ks-pass env:SIGNING_PASSWORD \
    --ks-key-alias "${SIGNING_ALIAS:-aurum}" --v1-signing-enabled false \
    --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false \
    --out "$work/signed.apk" "$work/aligned.apk"
"$BT/apksigner" verify --verbose --print-certs "$work/signed.apk"
"$BT/zipalign" -c 4 "$work/signed.apk"
python3 tests/verify.py "$work/signed.apk" "$BT/aapt2" "$@"
cp "$work/signed.apk" "$apk"
sha256sum "$apk"
