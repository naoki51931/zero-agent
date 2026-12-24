#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
src=../../app/src/main/java/com/zeroagent/app
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
# Supply local jars only. Compile the store without the unrelated network planner.
for file in SeaArtAndroidFlow SeaArtDownloadImporter CharacterDraftStore; do
  sed -e '/^object CharacterDraftPlanner/,$d' -e '/^import okhttp3/d' \
      -e 's/System.currentTimeMillis()/Clock.now/g' "$src/$file.kt" > "$tmp/$file.kt"
done
cp="$T06_CP"
tests=../../app/src/test/java/com/zeroagent/app
kotlinc -jvm-target 17 -classpath "$cp" *.kt "$tmp"/*.kt \
  "$src"/SeaArt{GenerationEvidence,IrreversibleStep,AuthGate}.kt "$tests"/SeaArt*Test.kt -d "$tmp/classes"
kotlin -classpath "$tmp/classes:$cp" org.junit.runner.JUnitCore \
  com.zeroagent.app.SeaArt{AuthGate,GenerationEvidence,GenerationJourney}Test
kotlin -classpath "$tmp/classes:$cp" com.zeroagent.app.JourneyKt "$tmp/data"
