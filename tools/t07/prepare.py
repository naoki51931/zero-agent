"""Only in a disposable source copy. Keep normal builds and source untouched."""
from pathlib import Path
import shutil
import os
import sys

if not __debug__ or os.environ.get("T07_DISPOSABLE") != "yes":
    raise SystemExit("Use a disposable source copy")
smoke = sys.argv[1:] == ["--smoke"]
if sys.argv[1:] and not smoke:
    raise SystemExit("Unexpected arguments")
app = Path("app")
src = app / "src/main"
activity = src / "java/com/zeroagent/app/MainActivity.kt"
code = activity.read_text()
for old, new in [
    ('LaunchedEffect(Unit) { loadModels() }', '// T07 offline startup'),
    ('settings.get("apiKey", "")', '""'),
    ('settings.put("apiKey", apiKey)', 'Unit'),
    ('settings.get("apiKey")', '""'),
    ('wallet.getReceiveAddress() ?: "未作成"', '"未作成"'),
    ('mutableLongStateOf(wallet.getBalanceSats())', 'mutableLongStateOf(0L)'),
    ('if (!wallet.hasWallet())', 'if (false)'),
]:
    assert old in code
    code = code.replace(old, new)
assert 'settings.get("apiKey"' not in code
activity.write_text(code)
manifest = app / 'src/debug/AndroidManifest.xml'
manifest.parent.mkdir(exist_ok=True)
with manifest.open('x') as out:
    service = '' if smoke else '<service android:name=".ChromeAssistService" tools:node="remove"/>'
    out.write(f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android"
        xmlns:tools="http://schemas.android.com/tools">
        <uses-permission android:name="android.permission.INTERNET" tools:node="remove"/>
        <application>
            {service}
        </application>
    </manifest>''')
if smoke:
    # Preserve the ordinary UI and service connection checks, without startup I/O.
    raise SystemExit(0)
with (app / 'build.gradle.kts').open('a') as out:
    out.write('''
android.defaultConfig.applicationId = "com.zeroagent.app.t07"
dependencies {
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.02.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:core:1.6.1")
}
''')
target = app / 'src/androidTest/java/T07Test.kt'
target.parent.mkdir(parents=True, exist_ok=True)
shutil.copyfile(Path(__file__).with_name(target.name), target)
