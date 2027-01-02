#!/bin/bash
# Lance un téléphone simulé et y essaie une partie de Talos : commandes, verrou, ecrans, ecrire, keep, snap, recents, lieux, voix, oreille, maj, film ou cle.
# Le micro simulé n'est pas fiable, et la dictée française n'y est pas installée : les phrases sont données par écrit.
PARTIE=$1; R=$PWD/resultats; mkdir -p "$R"
SDK=$ANDROID_HOME; IMG="system-images;android-${API:-35};google_apis;x86_64"
P=com.nico.talos
export PATH=$SDK/platform-tools:$SDK/emulator:$SDK/cmdline-tools/latest/bin:$PATH
yes | sdkmanager --licenses >/dev/null 2>&1
sdkmanager --install emulator platform-tools "$IMG" > /tmp/sdk.log 2>&1 || tail -20 /tmp/sdk.log
export ANDROID_AVD_HOME=$HOME/avd ANDROID_USER_HOME=$HOME/.android; mkdir -p "$ANDROID_AVD_HOME" "$ANDROID_USER_HOME"
echo no | avdmanager create avd -n tel -k "$IMG" -d pixel_7 --force
printf 'hw.keyboard=yes\nhw.audioInput=yes\nhw.audioOutput=yes\nhw.camera.back=virtualscene\ndisk.dataPartition.size=8G\n' >> "$ANDROID_AVD_HOME/tel.avd"/config.ini
emulator -avd tel -no-window -gpu swiftshader_indirect -no-snapshot -no-boot-anim -no-audio -memory 4096 -cores 4 -change-locale fr-FR > "$R/emulateur.log" 2>&1 &
timeout 400 adb wait-for-device shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done' || { tail -30 "$R/emulateur.log"; exit 1; }
sleep 20
adb shell 'getprop ro.product.cpu.abilist; getprop persist.sys.locale; getprop ro.build.version.release'
adb root; sleep 3; adb wait-for-device
adb logcat -G 16M
adb shell svc power stayon true; adb shell input keyevent 82; adb shell wm dismiss-keyguard
adb shell settings put global window_animation_scale 0.5
# Le lanceur du téléphone simulé cale parfois au démarrage : sa fenêtre « ne répond pas » cacherait tout.
adb shell settings put global hide_error_dialogs 1

photo() { adb exec-out screencap -p > "$R/$1.png"; }
installer() {
  adb install -g "apk/$1"
  adb shell appops set $P WRITE_SETTINGS allow
  adb shell appops set $P SYSTEM_ALERT_WINDOW allow
  adb shell appops set $P REQUEST_INSTALL_PACKAGES allow
  adb shell cmd notification allow_dnd $P
  adb shell dumpsys deviceidle whitelist +$P
}
contact() {
  adb shell "content insert --uri content://com.android.contacts/raw_contacts --bind account_type:n: --bind account_name:n:" 
  N=$((N+1))
  adb shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$N --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:'$1'"
  adb shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$N --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:$2 --bind data2:i:2"
}
essai() { adb shell am instrument -w -e class com.nico.assistant.essai.$1 $P.test/androidx.test.runner.AndroidJUnitRunner | tee "$R/$1.txt"; }
fin() {
  adb pull /sdcard/Pictures "$R/photos" >/dev/null 2>&1
  adb logcat -d -b crash > "$R/plantages.txt"
  adb logcat -d -v time > "$R/journal.txt"
  adb logcat -d -v raw -s ESSAI > "$R/essai.txt"
  adb shell dumpsys meminfo $P > "$R/memoire.txt"
  adb shell ls -la /data/anr > "$R/anr.txt" 2>&1; adb shell 'cat /data/anr/* 2>/dev/null | head -400' >> "$R/anr.txt"
  adb shell dumpsys activity exit-info $P > "$R/arrets.txt"
  grep -A3 "FATAL" "$R/plantages.txt" | head -60
  grep -h -A4 "RATÉ" "$R/essai.txt"; grep -h BILAN "$R/essai.txt"
}

case $PARTIE in
cle) . essai/cle.sh ;;
ecrire)
  installer vrai.apk
  python3 essai/ecrire.py "$R" | tee "$R/ecrire.txt"
  grep -q "BILAN 0" "$R/ecrire.txt" || ko=1 ;;
keep)
  # Notes de Keep dans Trace, avec un faux Keep. Trace : la version publique, la seule que Talos reconnaît.
  installer vrai.apk
  bash essai/fauxkeep/construire.sh apk/keep.apk && adb install apk/keep.apk
  curl -fsSL -o apk/trace.apk https://github.com/Niakimbo22/Trace/releases/download/latest-debug/trace-debug.apk && adb install -g apk/trace.apk
  python3 essai/keep.py "$R" | tee "$R/keep.txt"
  grep -q "BILAN 0" "$R/keep.txt" || ko=1 ;;
snap)
  # « Appelle les Avengers », avec un faux Snapchat.
  installer talos.apk; adb install -g apk/essai.apk
  bash essai/fauxsnap/construire.sh apk/snap.apk && adb install apk/snap.apk
  essai SnapTest; photo fin ;;
recents)
  # Les applis récentes du téléphone s'ouvrent-elles encore après chaque chose que fait Talos ?
  installer talos.apk; adb install -g apk/essai.apk
  essai RecentsTest; photo fin ;;
film)
  adb install apk/vrai.apk
  python3 essai/film.py "$R" | tee "$R/film.txt"; adb pull /sdcard/film.mp4 "$R/film.mp4"
  adb shell dumpsys gfxinfo $P | head -40 > "$R/fluidite.txt"
  grep -q RATÉ "$R/film.txt" && ko=1 ;;
commandes)
  installer talos.apk; adb install -g apk/essai.apk
  N=0; contact Papa 0611111111; contact Maman 0622222222; contact 'Luca Martin' 0633333333; contact 'Luca Bernard' 0644444444; contact 'Declan Morel' 0655555555; contact 'Angelina ❤️' 0666666666
  adb shell content query --uri content://com.android.contacts/data --projection display_name:data1 | head -20
  essai CommandesTest; photo fin ;;
verrou)
  installer talos.apk; adb install -g apk/essai.apk
  N=0; contact Papa 0611111111
  essai VerrouTest; photo fin ;;
ecrans)
  installer vrai.apk
  adb shell am start -W -n $P/com.nico.assistant.MainActivity; sleep 6; photo demarrage
  python3 essai/explorer.py "$R" 1500
  adb logcat -d -b crash > "$R/plantages-exploration.txt"
  adb shell am force-stop $P
  for mode in "settings put system font_scale 1.5" "cmd uimode night no" ; do adb shell $mode; adb shell am start -W -n $P/com.nico.assistant.MainActivity; sleep 4; photo "mode-$(echo $mode | tr -c 'a-z0-9\n' '-')"; done
  adb shell settings put system font_scale 1.0
  adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 3; photo paysage; adb shell settings put system user_rotation 0
  adb shell monkey -p $P --throttle 60 --pct-syskeys 0 --pct-anyevent 0 -s 42 -v 6000 > "$R/singe.txt" 2>&1; tail -5 "$R/singe.txt"; photo apres-singe ;;
lieux)
  # Ce qu'il y a autour de la Part-Dieu, à Lyon, avec la vraie carte d'OpenStreetMap et la vraie question d'Android.
  installer talos.apk; adb install -g apk/essai.apk
  adb shell pm revoke $P android.permission.ACCESS_FINE_LOCATION; adb shell pm revoke $P android.permission.ACCESS_COARSE_LOCATION
  adb shell cmd location set-location-enabled true
  ( while true; do adb emu geo fix 4.8570 45.7600 >/dev/null 2>&1; sleep 2; done ) & GEO=$!
  essai LieuxTest; kill $GEO; photo fin ;;
voix)
  installer talos.apk; adb install -g apk/essai.apk
  essai VoixTest
  adb pull /sdcard/Android/data/$P/files/essai "$R/sons" ;;
oreille)
  # Le modèle d'écoute du téléphone, téléchargé pour de vrai (660 Mo).
  installer talos.apk; adb install -g apk/essai.apk
  essai OreilleTest ;;
maj)
  installer talos.apk
  adb shell dumpsys package $P | grep -m2 -E "versionCode|primaryCpuAbi"
  python3 essai/miseajour.py "$R"
  adb shell dumpsys package $P | grep -m2 -E "versionCode|primaryCpuAbi" | tee "$R/version-finale.txt" ;;
esac
fin
# Un raté ou un plantage de Talos fait échouer l'essai.
[ "${ko:-0}" = 0 ] && ! grep -q "RATÉ" "$R/essai.txt" && ! grep -q "Process: $P" "$R/plantages.txt" && ! grep -q "FAILURES!!!" "$R"/*Test.txt 2>/dev/null
