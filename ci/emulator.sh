set -e
gradle --no-daemon connectedDebugAndroidTest || { adb logcat -d | grep -E "TestRunner|position=|FATAL" | tail -80; exit 1; }
# Nadgradnja čez objavljeno različico ne sme sesuti aplikacije (sprememba baze).
gh release download v1.0.4 -p Avdioteka.apk -O old.apk
adb install old.apk
adb shell pm grant si.andy.avdioteka android.permission.POST_NOTIFICATIONS
adb shell am start -W -n si.andy.avdioteka/.MainActivity
sleep 45
adb shell am force-stop si.andy.avdioteka
gradle --no-daemon assembleDebug
adb logcat -c
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n si.andy.avdioteka/.MainActivity
sleep 90
adb exec-out screencap -p > screen.png
if adb logcat -d | grep -A25 "FATAL EXCEPTION"; then exit 1; fi
adb shell pidof si.andy.avdioteka
