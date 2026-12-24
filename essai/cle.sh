# Changement de clé, avec une clé d'essai jetable. Lancé par essai.sh.
O=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1); D=debug.keystore; ko=0
dire() { echo "$1" | tee -a "$R/essai.txt.cle"; case "$1" in RATÉ*) ko=1;; esac; }
faire_cle() {
  keytool -genkeypair -storetype PKCS12 -keystore "$1.p12" -storepass essai123 -alias k -keyalg EC -groupname secp256r1 -sigalg SHA256withECDSA -validity 900 -dname "CN=$1"
  "$O/apksigner" rotate --out "$1.lignee" --old-signer --ks $D --ks-pass pass:android --set-installed-data true --set-shared-uid false --set-permission true --set-rollback false --set-auth false --new-signer --ks "$1.p12" --ks-pass pass:essai123
}
signer() { ANDROID_HOME=$SDK TALOS_CLE="essai123:$(base64 -w0 "$1.p12")" bash outils/cle/signer.sh "$2" "$3" "$PWD/$1.lignee"; }
faire_cle vraie; faire_cle pirate
signer vraie apk/vrai.apk nouveau.apk; signer vraie apk/essai.apk essai-nouveau.apk; signer pirate apk/vrai.apk pirate.apk
keytool -genkeypair -storetype PKCS12 -keystore x.p12 -storepass essai123 -alias k -keyalg RSA -validity 900 -dname CN=x
"$O/apksigner" sign --ks x.p12 --ks-pass pass:essai123 --out faux.apk apk/vrai.apk

adb install -g apk/vrai.apk; adb install apk/essai.apk
adb shell am start -W -n $P/com.nico.assistant.MainActivity; sleep 6; adb shell am force-stop $P
adb shell "echo souvenir > /data/data/$P/files/temoin"
adb push nouveau.apk /data/local/tmp/; adb push faux.apk /data/local/tmp/; adb shell chmod 644 /data/local/tmp/*.apk
adb shell setenforce 0
adb shell am instrument -w -e class com.nico.assistant.essai.CleTest#avant $P.test/androidx.test.runner.AndroidJUnitRunner | tee "$R/CleAvantTest.txt"
grep -q "OK (1 test)" "$R/CleAvantTest.txt" && dire "OK la mise à jour intégrée accepte la nouvelle clé, refuse une inconnue" || dire "RATÉ mise à jour intégrée"
# `pm`, pas `adb install` : refusé, celui-ci peut désinstaller puis réinstaller en douce.
poser() { adb push "$1" /data/local/tmp/essai.apk >/dev/null; adb shell pm install -r -d /data/local/tmp/essai.apk 2>&1; }
poser nouveau.apk | tee "$R/i1.txt"; grep -q Success "$R/i1.txt" && dire "OK l'ancienne clé passe à la nouvelle" || dire "RATÉ passage à la nouvelle clé"
[ "$(adb shell cat /data/data/$P/files/temoin | tr -d '\r')" = souvenir ] && dire "OK données gardées" || dire "RATÉ données perdues"
for f in apk/vrai.apk pirate.apk faux.apk; do poser $f > "$R/i2.txt"; cat "$R/i2.txt"; grep -q Success "$R/i2.txt" && dire "RATÉ $f accepté par-dessus" || dire "OK $f refusé"; done
poser nouveau.apk | grep -q Success && dire "OK nouvelle clé sur nouvelle clé" || dire "RATÉ mise à jour suivante"
adb uninstall $P.test; adb install essai-nouveau.apk
adb shell am instrument -w -e class com.nico.assistant.essai.CleTest#apres $P.test/androidx.test.runner.AndroidJUnitRunner | tee "$R/CleApresTest.txt"
grep -q "OK (1 test)" "$R/CleApresTest.txt" && dire "OK NC.OS reconnaît encore Talos" || dire "RATÉ NC.OS ne reconnaît plus Talos"
adb shell am start -W -n $P/com.nico.assistant.MainActivity; sleep 5; photo apres-cle
