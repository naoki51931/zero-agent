set -eu
cd "$SAF_BUILD"
adb -e install app/build/outputs/apk/debug/app-debug.apk
adb -e install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -e shell am instrument -w com.zeroagent.offlinesaf.test/androidx.test.runner.AndroidJUnitRunner | tee result.txt
grep -F 'OK (1 test)' result.txt
