#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-2.1-or-later
# SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
set -euo pipefail
adb install -t plugin/pinyin-lm/build/outputs/apk/debug/*.apk
adb install -t app/build/outputs/apk/fx/debug/*.apk
adb install -t app/build/outputs/apk/androidTest/fx/debug/*.apk

# Exercise preview interruption with Android property animations enabled.
adb shell settings put global animator_duration_scale 1
# Keep only aggregate counters emitted by the synthetic fixture.
output=$(mktemp)
adb shell am instrument -w -r -e class org.fcitx.fcitx5.android.InputReplayTest \
    org.fcitx.fcitx5.android.fx.debug.test/androidx.test.runner.AndroidJUnitRunner | tee "$output"
adb logcat -d -s InputReplay:I '*:S'
grep -Eq '^OK \([1-9][0-9]* tests?\)' "$output"
