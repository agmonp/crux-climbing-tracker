#!/bin/bash
# Runs the on-device tests: run_tests.sh <adb port> <serial> [method,method]
A="$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe -P $1 -s $2"
for apk in debug/app-debug androidTest/debug/app-debug-androidTest; do $A install -r -t app/build/outputs/apk/$apk.apk | tail -1; done
$A logcat -c
C=com.agmonp.crux.OnDeviceTest
$A shell am instrument -w -e class "$C$([ -n "$3" ] && echo "#${3//,/,$C#}")" com.agmonp.crux.test/androidx.test.runner.AndroidJUnitRunner | grep -vE '^\s+at (android|java|org.junit|androidx)' | cut -c1-260 | sed '/^$/d' | head -30
$A logcat -d -s CruxBench | cut -c1-420 | grep -v "^-----" | sed 's/^.*CruxBench: //'
