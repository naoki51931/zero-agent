#!/usr/bin/env bash
# Instrument only a temporary copy of the old implementation at three I/O boundaries.
set -eu
dir=$(mktemp -d)
m=app/src/main/java/com/zeroagent/app
git archive 76b8817033c79dc69067833be31823aa84ed4f4e "$m" | tar -xC "$dir"
sed -i '
s/JSONArray(file.readText())/JSONArray(if (Fault.mode == "read") throw java.io.IOException() else file.readText())/
s/if (!temp.renameTo(file)) {/if (Fault.mode == "race") Fault.ready.await(5, java.util.concurrent.TimeUnit.SECONDS)\n        if (Fault.mode == "rename" || !temp.renameTo(file).also { if (it) Fault.moves.incrementAndGet() }) {\n            Fault.direct++/
' "$dir/$m/PopularPostMemory.kt"
cp scripts/x07/legacy/Fault.kt "$dir/Fault.kt"
echo 'fun main() = Fault.run()' >> "$dir/Fault.kt"
java -cp "$CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$CP" -d "$dir/test.jar" \
 "$dir/$m"/{XPostRecordEvidence,PopularPostMemory}.kt scripts/x07/{Context,Uri}.kt "$dir/Fault.kt"
java -cp "$CP:$dir/test.jar" com.zeroagent.app.FaultKt
