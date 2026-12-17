#!/bin/sh
# Compare the complete workflow as data. Never execute workflow commands.
# Review any change to triggers, permissions, jobs or steps before updating this fixture.
set -eu
cd "$(dirname "$0")/.."
diff -u - .github/workflows/android.yml <<'EXPECTED_CI'
name: Android Build

on:
  push:
    branches: [ main ]
  pull_request:
    branches: [ main ]
  workflow_dispatch:

permissions:
  contents: write

concurrency:
  group: zero-agent-android-${{ github.ref }}
  cancel-in-progress: true

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - uses: gradle/actions/setup-gradle@v4
      - name: Run offline JVM tests
        run: gradle :app:testDebugUnitTest
      - name: Build debug APK (CI validation)
        run: gradle :app:assembleDebug
      - name: Upload debug APK
        uses: actions/upload-artifact@v4
        with:
          name: zero-agent-debug
          path: app/build/outputs/apk/debug/app-debug.apk
EXPECTED_CI
