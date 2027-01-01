set -x
mkdir -p resultats
I="system-images;android-35;google_apis;x86_64"
T=$ANDROID_HOME/cmdline-tools/latest/bin
yes | $T/sdkmanager "$I" emulator platform-tools >/dev/null
export PATH=$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH
echo no | $T/avdmanager create avd -n e -k "$I" -d pixel_6 --force
emulator -avd e -no-window -no-snapshot -gpu swiftshader_indirect -no-boot-anim -memory 3072 >resultats/emu.txt 2>&1 &
adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 3; done
sleep 15; adb root; sleep 4; adb wait-for-device
adb install -g essai.apk
adb shell input keyevent 82
adb shell am start -W -n essai.page/.Prepare; sleep 12
adb logcat -d | grep ESSAI | tee resultats/prepare.txt
adb shell 'echo "chrome --disable-fre --no-default-browser-check --no-first-run" > /data/local/tmp/chrome-command-line'
adb shell am set-debug-app --persistent com.android.chrome
adb shell cmd package query-activities -a android.intent.action.VIEW -t text/html -d content://essai.page/a.html --brief > resultats/qui.txt
python3 essai.py
