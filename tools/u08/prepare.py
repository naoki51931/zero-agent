"""Only in a disposable CI checkout. Keep normal builds and source untouched."""
from pathlib import Path
import shutil
import os

assert os.environ.get("GITHUB_ACTIONS") == "true"
app = Path("app")
src = app / "src/main"
activity = src / "java/com/zeroagent/app/MainActivity.kt"
code = activity.read_text()
for old, new in [
    ('LaunchedEffect(Unit) { loadModels() }', '// U08 offline startup'),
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
import re
code = re.sub(r'LaunchedEffect\(\w+\) \{ settings.put.*', '', code)
code = re.sub(r'settings.get\("\w+", ("[^"]*")\)', r'\1', code)
assert 'LaunchedEffect(mode)' not in code
code = code.replace('var backupPassword by remember { mutableStateOf("") }',
                    'var backupPassword by remember { mutableStateOf("Synthetic-U08") }')
activity.write_text(code)
gradle = app / 'build.gradle.kts'
build = gradle.read_text()
gradle.write_text(build[:build.index('    signingConfigs {')] + build[build.index('    compileOptions {'):])
manifest = app / 'src/debug/AndroidManifest.xml'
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
android.defaultConfig.applicationId = "com.zeroagent.app.u08"
dependencies {
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.02.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:core:1.6.1")
}
''')
target = app / 'src/androidTest/java/U08Test.kt'
target.parent.mkdir(parents=True, exist_ok=True)
shutil.copyfile(Path(__file__).with_name(target.name), target)
