#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-2.1-or-later
# SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
set -euo pipefail
adb install -t app/build/outputs/apk/fx/debug/*.apk
adb install -t app/build/outputs/apk/androidTest/fx/debug/*.apk
editor=$(apkanalyzer manifest application-id lib/common/build/outputs/apk/androidTest/debug/*.apk)
adb install -t lib/common/build/outputs/apk/androidTest/debug/*.apk

failed=0
output=$(mktemp)
trap 'rm -f "$output"' EXIT
run_replay() {
    adb logcat -c
    adb shell am instrument -w -r -e isolatedIme true -e editorPackage "$editor" -e class "org.fcitx.fcitx5.android.$1" \
        org.fcitx.fcitx5.android.fx.debug.test/androidx.test.runner.AndroidJUnitRunner | tee "$output"
    adb logcat -d -s InputReplay:I AndroidRuntime:E FcitxScreenshotWatcher:W '*:S'
    if ! grep -Eq '^OK \([1-9][0-9]* tests?\)' "$output"; then
        failed=1
        adb shell settings get secure default_input_method
        adb shell dumpsys input_method | head -160 || true
    fi
}
if [[ ${1:-} == legacy ]]; then
    run_replay LegacyClipboardTest
    exit "$failed"
fi

# Exercise preview interruption with Android property animations enabled.
adb install -t plugin/pinyin-lm/build/outputs/apk/debug/*.apk
adb shell settings put global animator_duration_scale 1
adb shell cmd package query-activities --brief -a org.fcitx.fcitx5.android.fx.debug.plugin.MANIFEST
# No text selection or learned history before the quality measurement.
run_replay PinyinQualityTest
run_replay InputReplayTest
adb install -t plugin/rime/build/outputs/apk/debug/*.apk
run_replay RimeReplayTest

# Only on this disposable emulator, select our debug IME to exercise its actual service window.
component=org.fcitx.fcitx5.android.fx.debug/org.fcitx.fcitx5.android.input.FcitxInputMethodService
adb shell settings put secure show_ime_with_hard_keyboard 1
adb shell ime enable "$component"
adb shell ime set "$component"
# Starting am instrument again force-stops the process hosting the selected IME.
# Exercise the second UID while Android still has the service bound.
run_replay KeyboardFrameTest,org.fcitx.fcitx5.android.ClipboardWindowTest,org.fcitx.fcitx5.android.ScreenshotClipboardTest
exit "$failed"
