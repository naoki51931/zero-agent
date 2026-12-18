#!/usr/bin/env bash
# Offline JVM probe. Set JSON_JAR to org.json:json:20240303 and use Kotlin 2.0.21.
set -euo pipefail
cd "$(dirname "$0")/.."
src=app/src/main/java/com/zeroagent/app
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cp="$tmp/classes:${JSON_JAR:?Set JSON_JAR to the local json jar}"
cat > "$tmp/Context.kt" <<'KT'
package android.content
import android.net.Uri
import java.io.OutputStream

class Context(val contentResolver: Resolver)
class Resolver(val output: OutputStream) {
    var opens = 0
    fun openOutputStream(uri: Uri, mode: String): OutputStream? {
        check(++opens == 1 && mode == "wt")
        return output
    }
    fun openInputStream(uri: Uri): java.io.InputStream? = error("Unexpected read")
}
KT
echo 'package android.net; class Uri' > "$tmp/Uri.kt"
cat > "$tmp/Base64.kt" <<'KT'
package android.util
object Base64 {
    const val NO_WRAP = 2
    const val DEFAULT = 0
    fun encodeToString(bytes: ByteArray, flags: Int) = java.util.Base64.getEncoder().encodeToString(bytes)
    fun decode(value: String, flags: Int) = java.util.Base64.getDecoder().decode(value)
}
KT
cat > "$tmp/Probe.kt" <<'KT'
package com.zeroagent.app

import android.content.Context
import android.content.Resolver
import android.net.Uri
import java.io.IOException
import java.io.OutputStream
import org.json.JSONObject

class LocalSettings {
    fun get(name: String) = "fixture"
    fun put(name: String, value: String): Unit = error("Unexpected mutation")
}

enum class Scenario { SUCCESS, PARTIAL, CLOSE }

class Destination(val scenario: Scenario) : OutputStream() {
    var expected = 0
    var accepted = 0
    var closes = 0
    override fun write(bytes: ByteArray) {
        check(expected == 0 && closes == 0)
        val envelope = JSONObject(String(bytes, Charsets.UTF_8))
        check(envelope.getString("format") == "zero-agent-settings-v1")
        check(envelope.getString("data").isNotEmpty())
        expected = bytes.size
        super.write(bytes)
    }
    override fun write(b: Int) {
        if (scenario == Scenario.PARTIAL && accepted == 16) throw IOException("fixture")
        accepted++
    }
    override fun close() {
        check(++closes == 1)
        if (scenario == Scenario.CLOSE) throw IOException("fixture")
    }
}

fun main() {
    val success = "暗号化バックアップを保存しました"
    for (scenario in Scenario.entries) {
        val destination = Destination(scenario)
        val context = Context(Resolver(destination))
        val settings = LocalSettings()
        val backupPassword = "fixture-only-password"
        val uri: Uri? = Uri()
        val messages = mutableListOf<String>()
        var backupMessage by kotlin.properties.Delegates.observable(success) { _, _, value ->
            check(destination.closes == 1)
            messages.add(value)
        }
KT
# Compile the actual picker result body. Fail if the callback boundaries change.
sed -n '/^    val exportBackup = .*{ uri ->$/,/^    }$/p' "$src/MainActivity.kt" |
    sed '1d;$d' > "$tmp/body"
test "$(grep -c 'SettingsBackup.export(' "$tmp/body")" = 1
cat "$tmp/body" >> "$tmp/Probe.kt"
cat >> "$tmp/Probe.kt" <<'KT'
        check(context.contentResolver.opens == 1 && destination.closes == 1)
        check(destination.expected > 16)
        when (scenario) {
            Scenario.PARTIAL -> check(destination.accepted == 16)
            else -> check(destination.accepted == destination.expected)
        }
        check(messages.single() == backupMessage)
        if (scenario == Scenario.SUCCESS) check(backupMessage == success)
        else check(backupMessage.startsWith("保存失敗") && "保存しました" !in backupMessage)
        println("$scenario OK")
    }
}
KT
kotlinc -jvm-target 17 -classpath "$JSON_JAR" "$src/SettingsBackup.kt" "$src/SettingsEnvelopeWriter.kt" "$tmp"/*.kt -d "$tmp/classes"
kotlin -classpath "$cp" com.zeroagent.app.ProbeKt
