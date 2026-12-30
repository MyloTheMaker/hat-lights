#!/usr/bin/env bash
# Builds hat-lights.apk with the plain Android tools. Needs ANDROID_HOME, Java 17+ and Python 3.
# Usage: android/build.sh <version number> <keystore file>
set -euo pipefail
cd "$(dirname "$0")"
version="$1"; keystore="$2"
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | grep -v rc | sort -V | tail -1)
jar="$ANDROID_HOME/platforms/android-34/android.jar"
rm -rf out && mkdir -p out/assets out/gen out/classes out/dex
python3 - <<'PY'
page = open('../index.html', encoding='utf-8').read()
bridge = open('native.js', encoding='utf-8').read()
assert page.count('<!--app-->') == 1
open('out/assets/index.html', 'w', encoding='utf-8').write(page.replace('<!--app-->', '<script>\n' + bridge + '</script>'))
PY
"$tools/aapt2" compile --dir res -o out/res.zip
"$tools/aapt2" link -I "$jar" --manifest AndroidManifest.xml --min-sdk-version 26 --target-sdk-version 34 \
  --version-code "$version" --version-name "1.$version" -A out/assets --java out/gen -o out/base.apk out/res.zip
# Shizuku's client library (MIT), built from source at a fixed version.
git init -q out/shizuku && git -C out/shizuku fetch -q --depth 1 https://github.com/RikkaApps/Shizuku-API 5ab1d6f844ca6d24fff691bdaa3bc44c308ce1ca && git -C out/shizuku checkout -q FETCH_HEAD
(cd out/shizuku/aidl/src/main/aidl && for f in moe/shizuku/server/*.aidl; do "$tools/aidl" -p"$ANDROID_HOME/platforms/android-34/framework.aidl" -I. -o../../../../../gen "$f"; done)
mkdir -p out/gen/androidx/annotation && for n in NonNull Nullable RestrictTo; do
  echo "package androidx.annotation; public @interface $n { enum Scope { LIBRARY, LIBRARY_GROUP, LIBRARY_GROUP_PREFIX } Scope[] value() default {}; }" > "out/gen/androidx/annotation/$n.java"; done
javac -source 11 -target 11 -XDstringConcat=inline -nowarn -classpath "$jar" -d out/classes $(find src out/gen out/shizuku/{api,provider,shared}/src/main/java -name '*.java')
"$tools/d8" --release --lib "$jar" --min-api 26 --output out/dex $(find out/classes -name '*.class')
(cd out/dex && zip -q ../base.apk classes.dex)
"$tools/zipalign" -f 4 out/base.apk out/aligned.apk
"$tools/apksigner" sign --ks "$keystore" --ks-pass pass:android --ks-key-alias hat --out out/hat-lights.apk out/aligned.apk
"$tools/apksigner" verify --print-certs out/hat-lights.apk
"$tools/aapt2" dump badging out/hat-lights.apk | head -4
