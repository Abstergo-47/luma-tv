#!/bin/bash
# Builds dist/luma-tv.apk with the Android SDK's own tools (aapt2, javac, d8, zipalign, apksigner); no Gradle.
#
# Finds the SDK in $ANDROID_SDK_ROOT, $ANDROID_HOME or the usual install folders, and the JDK (17 or newer) in $LUMA_JDK,
# $JAVA_HOME or on the PATH. Uses the newest build-tools and platform the SDK has.
#
# Signing: a local key in .signing/ is made on the first build. To sign with another key, for example a release key:
#   LUMA_KEYSTORE=path/to/key.jks LUMA_KEY_ALIAS=alias LUMA_KEY_PASS=password ./build.sh
set -euo pipefail
cd "$(dirname "$0")"

die() { echo "build: $*" >&2; exit 1; }

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [ -z "$SDK" ]; then
    for candidate in "$HOME/Android/Sdk" "$HOME/Library/Android/sdk" /opt/homebrew/share/android-commandlinetools /usr/lib/android-sdk; do
        [ -d "$candidate/build-tools" ] && { SDK="$candidate"; break; }
    done
fi
[ -n "$SDK" ] && [ -d "$SDK/build-tools" ] || die "Android SDK not found. Set ANDROID_SDK_ROOT to it."
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -n 1)"
PLATFORM="$(ls "$SDK/platforms" 2>/dev/null | grep '^android-[0-9]*$' | sort -V | tail -n 1)"
[ -n "$PLATFORM" ] || die "no platform in $SDK/platforms. Install one with: sdkmanager 'platforms;android-34'"
ANDROID_JAR="$SDK/platforms/$PLATFORM/android.jar"

JDK="${LUMA_JDK:-${JAVA_HOME:-}}"
if [ -z "$JDK" ] && command -v javac >/dev/null; then JDK="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"; fi
[ -z "$JDK" ] && [ -d /opt/homebrew/opt/openjdk@17 ] && JDK=/opt/homebrew/opt/openjdk@17
[ -n "$JDK" ] && [ -x "$JDK/bin/javac" ] || die "JDK not found. Set LUMA_JDK or JAVA_HOME to a JDK 17 or newer."
export JAVA_HOME="$JDK"
export PATH="$JDK/bin:$PATH"

# Always from clean: classes of deleted sources must not end up in the APK.
rm -rf build
mkdir -p build/classes build/dex dist

"$BT/aapt2" compile --dir res -o build/resources.zip
"$BT/aapt2" link -o build/resources.apk -I "$ANDROID_JAR" --manifest AndroidManifest.xml --java build/generated build/resources.zip
find src build/generated -name '*.java' > build/sources.txt
javac -encoding UTF-8 --release 8 -Xlint:-options -nowarn -classpath "$ANDROID_JAR" -d build/classes @build/sources.txt
find build/classes -name '*.class' > build/classes.txt
"$BT/d8" --release --lib "$ANDROID_JAR" --min-api 28 --output build/dex @build/classes.txt
cp build/resources.apk build/unsigned.apk
(cd build/dex && zip -q -u ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk

KEYSTORE="${LUMA_KEYSTORE:-.signing/local.keystore}"
ALIAS="${LUMA_KEY_ALIAS:-luma-local}"
PASS="${LUMA_KEY_PASS:-android}"
if [ "$KEYSTORE" = .signing/local.keystore ] && [ ! -f "$KEYSTORE" ]; then
    mkdir -p .signing
    keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android -alias luma-local -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Luma TV, O=Local build'
fi
[ -f "$KEYSTORE" ] || die "signing key $KEYSTORE not found."
LUMA_KEY_PASS="$PASS" "$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass env:LUMA_KEY_PASS --ks-key-alias "$ALIAS" --out dist/luma-tv.apk build/aligned.apk
"$BT/apksigner" verify dist/luma-tv.apk
ls -lh dist/luma-tv.apk
