"""Only in a disposable CI checkout. Keep normal builds and source untouched."""
from pathlib import Path
import shutil
import os

assert os.environ.get("GITHUB_ACTIONS") == "true"
app = Path("app")
src = app / "src/main"
activity = src / "java/com/zeroagent/app/MainActivity.kt"
code = activity.read_text()
startup = "LaunchedEffect(Unit) { loadModels() }"
assert code.count(startup) == 1
activity.write_text(code.replace(startup, "// Offline instrumentation"))
manifest = app / "src/debug/AndroidManifest.xml"
manifest.parent.mkdir(exist_ok=True)
with manifest.open('x') as out:
    out.write('''<manifest xmlns:android="http://schemas.android.com/apk/res/android"
        xmlns:tools="http://schemas.android.com/tools">
        <uses-permission android:name="android.permission.INTERNET" tools:node="remove"/>
        <application>
            <service android:name=".ChromeAssistService" tools:node="remove"/>
        </application>
    </manifest>''')
with (app / 'build.gradle.kts').open('a') as out:
    out.write('''
android.defaultConfig.applicationId = "com.zeroagent.app.hometest"
dependencies {
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.02.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:core:1.6.1")
}
''')
target = app / 'src/androidTest/java/HomeModeTest.kt'
target.parent.mkdir(parents=True, exist_ok=True)
shutil.copyfile(Path(__file__).with_name(target.name), target)
