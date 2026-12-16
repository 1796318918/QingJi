#!/bin/sh
# Verify the final APK (after R8). The legacy app-proprietary paths must stay absent.
set -eu
apk=${1:-app/build/outputs/apk/perf/app-perf.apk}
tools="${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/36.0.0"
out=$(mktemp -d)
trap 'rm -f "$out/tree" "$out/dex" "$out/info"; rmdir "$out"' EXIT
"$tools/apksigner" verify "$apk"
"$tools/zipalign" -c -P 16 4 "$apk"
"$tools/aapt2" dump badging "$apk" >"$out/info"
"$tools/aapt2" dump xmltree --file AndroidManifest.xml "$apk" >"$out/tree"
for permission in INTERNET POST_NOTIFICATIONS POST_PROMOTED_NOTIFICATIONS SCHEDULE_EXACT_ALARM RECEIVE_BOOT_COMPLETED; do
    grep -q "^uses-permission: name='android.permission.$permission'" "$out/info"
done
if grep '^uses-permission.*android\.permission\.' "$out/info" | grep -vE "android.permission.(INTERNET|POST_NOTIFICATIONS|POST_PROMOTED_NOTIFICATIONS|SCHEDULE_EXACT_ALARM|RECEIVE_BOOT_COMPLETED)'" ||
   grep -E 'miui.statusbar|ReminderReceiver|ReminderMaintenance|BIND_ACCESSIBILITY_SERVICE' "$out/tree"; then
    echo 'Unexpected platform permission or legacy component' >&2
    exit 1
fi
grep -q 'TaskAlertReceiver' "$out/tree"
"$tools/dexdump" -d "$apk" >"$out/dex"
grep -q 'Landroid/app/NotificationManager;\.notify:' "$out/dex"
grep -q 'Landroid/app/AlarmManager;\.setExact:' "$out/dex"
grep -q 'Landroid/app/AlarmManager;\.setExactAndAllowWhileIdle:' "$out/dex"
grep -q 'canPostPromotedNotifications' "$out/dex"
grep -q 'hasPromotableCharacteristics' "$out/dex"
if grep -E 'Landroid/app/Activity;\.(setTurnScreenOn|setShowWhenLocked)|Landroid/app/KeyguardManager;\.requestDismissKeyguard|miui\.focus|notification_focus_protocol|canShowFocus|Landroid/app/AlarmManager;\.(setAndAllowWhileIdle|setAlarmClock)|Landroid/app/job/JobScheduler;\.schedule|Landroid/app/admin/DevicePolicyManager;\.lockNow|Landroid/app/WallpaperManager;\.set' "$out/dex"; then
    echo 'Unexpected OEM, display, wallpaper or lock API' >&2
    exit 1
fi
echo 'Native alert APK checks passed.'
