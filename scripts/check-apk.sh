#!/bin/sh
# Checks what README.md promises: the APK asks for the listed permissions only,
# above all not for internet access.
# Usage: scripts/check-apk.sh <apk>, with ANDROID_HOME set.
set -eu

apk=$1
aapt2=$(printf '%s\n' "$ANDROID_HOME"/build-tools/*/aapt2 | sort -V | tail -n 1)

expected="android.permission.BLUETOOTH_CONNECT
android.permission.BLUETOOTH_SCAN
android.permission.FOREGROUND_SERVICE
android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE
android.permission.POST_NOTIFICATIONS
android.permission.VIBRATE
android.permission.WAKE_LOCK
android.permission.health.WRITE_DISTANCE
android.permission.health.WRITE_EXERCISE
android.permission.health.WRITE_HEART_RATE
android.permission.health.WRITE_POWER
android.permission.health.WRITE_SPEED
android.permission.health.WRITE_TOTAL_CALORIES_BURNED"
# AndroidX adds a permission that only the app itself can hold.
actual=$("$aapt2" dump permissions "$apk" | sed -n "s/^uses-permission.*name='\([^']*\)'.*/\1/p" |
    grep -v 'DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION$' | LC_ALL=C sort)
if [ "$actual" != "$expected" ]; then
    printf 'Unexpected permissions in %s:\n%s\n' "$apk" "$actual" >&2
    exit 1
fi

echo "$apk: no internet access"
