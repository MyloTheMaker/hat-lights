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
javac -source 11 -target 11 -XDstringConcat=inline -nowarn -classpath "$jar" -d out/classes $(find src out/gen -name '*.java')
"$tools/d8" --release --lib "$jar" --min-api 26 --output out/dex $(find out/classes -name '*.class')
(cd out/dex && zip -q ../base.apk classes.dex)
"$tools/zipalign" -f 4 out/base.apk out/aligned.apk
"$tools/apksigner" sign --ks "$keystore" --ks-pass pass:android --ks-key-alias hat --out out/hat-lights.apk out/aligned.apk
"$tools/apksigner" verify --print-certs out/hat-lights.apk
"$tools/aapt2" dump badging out/hat-lights.apk | head -4
