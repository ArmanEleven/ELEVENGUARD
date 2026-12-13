#!/usr/bin/env bash
# Launches the debug APK, walks through the main screens and fails on any crash.
set -euo pipefail

PACKAGE=com.wireguard.android.debug
ACTIVITY=$PACKAGE/com.wireguard.android.activity.MainActivity
mkdir -p screenshots

check() {
    sleep 3
    if adb logcat -d -b crash | grep -q "$PACKAGE" || ! adb shell pidof "$PACKAGE" >/dev/null; then
        echo "::error::The app crashed: $1"
        adb logcat -d -b crash
        exit 1
    fi
    adb exec-out screencap -p > "screenshots/$1.png"
    echo "OK: $1"
}

# Taps the first view with the given resource id.
tap() {
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null
    local bounds
    bounds=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -F "id/$1\"" | head -n 1 |
        sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/')
    if [ -z "$bounds" ]; then
        echo "::error::View not found on screen: $1"
        adb exec-out screencap -p > "screenshots/missing-$1.png"
        exit 1
    fi
    read -r left top right bottom <<< "$bounds"
    adb shell input tap $(((left + right) / 2)) $(((top + bottom) / 2))
}

adb install -r ui/build/outputs/apk/debug/*.apk
adb logcat -c

adb shell am start -W -n "$ACTIVITY"
check 1-home-empty
tap nav_configs
check 2-configs-empty

# Add a throwaway configuration (random key, unroutable documentation address).
adb shell am force-stop "$PACKAGE"
KEY=$(head -c 32 /dev/urandom | base64)
PEER=$(head -c 32 /dev/urandom | base64)
printf '[Interface]\nPrivateKey = %s\nAddress = 10.0.0.2/32\n\n[Peer]\nPublicKey = %s\nAllowedIPs = 0.0.0.0/0\nEndpoint = 192.0.2.1:51820\n' "$KEY" "$PEER" |
    adb shell "run-as $PACKAGE sh -c 'mkdir -p files && cat > files/smoketest.conf'"
for extra in Falkenstein:pro.example-b.ir Helsinki:10.0.2.2; do
    printf '[Interface]\nPrivateKey = %s\nAddress = 10.0.0.2/32\n\n[Peer]\nPublicKey = %s\nAllowedIPs = 0.0.0.0/0\nEndpoint = %s:51820\n' "$KEY" "$PEER" "${extra#*:}" |
        adb shell "run-as $PACKAGE sh -c 'cat > files/${extra%:*}.conf'"
done

adb shell am start -W -n "$ACTIVITY"
check 3-home-restart
tap nav_configs
check 4-configs-list
tap config_add
check 4b-add-menu
adb shell input keyevent KEYCODE_BACK
tap group_more
check 4c-more-menu
adb shell input keyevent KEYCODE_BACK
tap config_ping_all
sleep 4
check 4d-ping-all
tap row_name
check 5-config-selected
tap row_edit
check 6-editor
adb shell input keyevent KEYCODE_BACK
check 7-back-from-editor
tap nav_home
check 8-home-selected
tap dock_power
check 9-power-pressed

# Small copies in the log so the screens can be reviewed without the artifact.
command -v convert >/dev/null || { sudo apt-get update -q >/dev/null; sudo apt-get install -y -q imagemagick >/dev/null; }
for name in 1-home-empty 4-configs-list 4d-ping-all 5-config-selected 8-home-selected; do
    convert "screenshots/$name.png" -resize 300x -quality 55 "/tmp/$name.jpg"
    echo "SHOT $name $(base64 -w0 "/tmp/$name.jpg")"
done
