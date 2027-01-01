set -x
mkdir -p resultats
I="system-images;android-35;google_apis;x86_64"
T=$ANDROID_HOME/cmdline-tools/latest/bin
yes | $T/sdkmanager "$I" emulator platform-tools >/dev/null
export PATH=$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH
export ANDROID_AVD_HOME=$HOME/avd ANDROID_USER_HOME=$HOME/.android; mkdir -p "$ANDROID_AVD_HOME" "$ANDROID_USER_HOME"
echo no | $T/avdmanager create avd -n e -k "$I" -d pixel_7 --force
printf 'hw.keyboard=yes\nhw.audioInput=yes\nhw.audioOutput=yes\n' >> "$ANDROID_AVD_HOME/e.avd/config.ini"
emulator -avd e -no-window -gpu swiftshader_indirect -no-snapshot -no-boot-anim -no-audio -memory 4096 -cores 4 -change-locale fr-FR >resultats/emu.txt 2>&1 &
timeout 300 adb wait-for-device shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done' || { tail -30 resultats/emu.txt; exit 1; }
sleep 15; adb root; sleep 4; adb wait-for-device
adb install -g essai.apk
adb shell input keyevent 82
adb shell am start -W -n essai.page/.Prepare; sleep 12
adb logcat -d | grep ESSAI | tee resultats/prepare.txt
adb shell 'echo "chrome --disable-fre --no-default-browser-check --no-first-run" > /data/local/tmp/chrome-command-line'
adb shell am set-debug-app --persistent com.android.chrome
adb shell cmd package query-activities -a android.intent.action.VIEW -t text/html -d content://essai.page/a.html --brief > resultats/qui.txt
timeout 420 python3 essai.py
