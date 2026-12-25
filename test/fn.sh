P=com.haloapps.pilot; fails=0
ok() { if [ "$1" = 0 ]; then echo "PASS $2"; else echo "FAIL $2"; fails=$((fails+1)); fi | tee -a $O/result.txt; [ "$1" = 0 ]; }
logs() { adb logcat -d -s halo fake; }
heard() { for i in $(seq ${3:-25}); do logs | grep -qE "$1" && { ok 0 "$2"; return 0; }; sleep 1; done; ok 1 "$2"; logs | tail -15 | cut -c1-300; return 1; }
never() { ! logs | grep -qE "$1"; ok $? "$2"; }
shot() { adb exec-out screencap -p > $O/$1.png; }
# Buttons tell where they are in the log of the test build.
where() { adb logcat -d -s halo | grep -F "at $1 @" | tail -1 | sed 's/.*@ //'; }
press() { local at; for i in $(seq 15); do at=$(where "$1"); [ -n "$at" ] && break; sleep 1; done; echo "press $1 at $at"; adb shell input tap $at; }
clear() { adb logcat -c; }
# Says a task: opens the app, taps the ring, "speaks", taps Do it.
task() { adb shell am broadcast -n test.msg/test.fake.Say -a test.SAY --es say "'$1'" >/dev/null; adb shell am start -W -n test.msg/test.fake.Main >/dev/null; sleep 1; adb shell input keyevent BACK; sleep 1; adb shell am force-stop test.msg; adb shell am force-stop test.bank
  clear; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 3; adb shell input tap $RING; heard "heard: $1" "hears: $1" 15; [ -n "$2" ] && shot $2; press "Do it"; }
