#!/usr/bin/env bash
# From repository root. Kotlin 2.0.21 distribution, local org.json jar.
set -eu
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
cp="${JSON_JAR:?}:$(dirname "$(realpath "$(command -v kotlinc)")")/../lib/kotlinx-coroutines-core-jvm.jar"
src=app/src/main/java/com/zeroagent/app
sed '/^object CharacterDraftPlanner/,$d; /^import okhttp3/d' "$src/CharacterDraftStore.kt" > "$out/Store.kt"
for target in main draft; do
  for file in SeaArt{AndroidFlow,AuthGate,GenerationEvidence,IrreversibleStep,DownloadImporter}.kt; do
    if [[ $target == main ]]; then
      git show "e7eb819b572b4f5e1f90a8a352cd909d0e6c0e1c:$src/$file" > "$out/$file"
    else
      cp "$src/$file" "$out/"
    fi
  done
  kotlinc -nowarn -jvm-target 17 -cp "$cp" scripts/s06/{Bundle,Graphics,Node,Service,Settings}.kt \
    scripts/g5/*.kt "$out"/*.kt -d "$out/$target.jar"
  kotlin -cp "$cp:$out/$target.jar" com.zeroagent.app.ProbeKt "$out/$target" "$target"
done
