set -eu
dir=$(mktemp -d "$RUNNER_TEMP/saf.XXXXXX")
echo "SAF_BUILD=$dir" >> "$GITHUB_ENV"
set -o pipefail
target=1a15f0914321c946d12e9b1fd3995e78f4deae76
test "$(git -C subject rev-parse HEAD)" = "$target"
git -C subject archive "$target" | tar -x -C "$dir"
cp -R offline "$dir/"
cd "$dir"
cp offline/GuardReplayTest.kt app/src/test/java/
mv app/src/androidTest original-tests
mkdir -p app/src/androidTest/java
cp offline/ImportTest.kt app/src/androidTest/java/
cp offline/TestDocuments.kt app/src/main/java/
sed -i '/applicationId = /s/com.zeroagent.app/com.zeroagent.offlinesaf/' app/build.gradle.kts
cat > app/src/main/AndroidManifest.xml <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" xmlns:tools="http://schemas.android.com/tools">
    <uses-permission android:name="android.permission.INTERNET" tools:node="remove"/>
    <application android:allowBackup="false">
        <provider android:name="com.zeroagent.app.TestDocuments"
            android:authorities="com.zeroagent.offlinesaf.docs"
            android:exported="true" android:grantUriPermissions="true"
            android:permission="android.permission.MANAGE_DOCUMENTS"/>
    </application>
</manifest>
XML
gradle :app:testDebugUnitTest --tests 'com.zeroagent.app.SeaArtImport*Test' --tests com.zeroagent.app.GuardReplayTest
gradle :app:assembleDebug :app:assembleDebugAndroidTest
for apk in app/build/outputs/apk/{debug/app-debug,androidTest/debug/app-debug-androidTest}.apk; do
  perms=$("$ANDROID_HOME/build-tools/35.0.0/aapt" dump permissions "$apk")
  echo "$perms"
  if grep -q android.permission.INTERNET <<< "$perms"; then exit 1; fi
done
