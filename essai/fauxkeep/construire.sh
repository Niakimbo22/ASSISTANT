#!/bin/bash
# Le faux Keep, sans Gradle : ./construire.sh sortie.apk
set -e
ici=$(cd "$(dirname "$0")" && pwd); sortie=$(realpath -m "$1"); t=$(mktemp -d)
outils=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1); jar=$(ls "$ANDROID_HOME"/platforms/android-3[56]/android.jar | head -1)
mkdir "$t/c"
javac -nowarn -source 11 -target 11 -classpath "$jar" -d "$t/c" "$ici"/src/com/google/android/keep/*.java 2>/dev/null
"$outils/d8" --lib "$jar" --min-api 28 --output "$t" "$t"/c/com/google/android/keep/*.class
"$outils/aapt2" link --manifest "$ici/AndroidManifest.xml" -I "$jar" -o "$t/a.apk"
(cd "$t" && zip -q a.apk classes.dex)
"$outils/zipalign" -f 4 "$t/a.apk" "$t/b.apk"
"$outils/apksigner" sign --ks "$ici/../../debug.keystore" --ks-pass pass:android --out "$sortie" "$t/b.apk"
rm -rf "$t"
