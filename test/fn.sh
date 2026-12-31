P=${P:-com.haloapps.pilot}; fails=0
ok() { if [ "$1" = 0 ]; then echo "PASS $2"; else echo "FAIL $2"; fails=$((fails+1)); fi | tee -a $O/result.txt; [ "$1" = 0 ]; }
# Everything the two apps say goes to one file; clear() only moves the starting point.
L=$O/all-$(basename $0 .sh).txt; : > $L; MARK=0
follow() { adb logcat -c; adb logcat -v time -s halo:V fake:V >> $L & LC=$!; }
logs() { tail -n +$((MARK+1)) $L; }
heard() { for i in $(seq ${3:-25}); do logs | grep -qE -- "$1" && { ok 0 "$2"; return 0; }; sleep 1; done; ok 1 "$2"; logs | tail -15 | cut -c1-300; return 1; }
never() { ! logs | grep -qE -- "$1"; ok $? "$2"; }
shot() { adb exec-out screencap -p > $O/$1.png; }
# Buttons tell where they are in the log of the test build.
where() { cat $L | grep -F "at $1 @" | tail -1 | sed 's/.*@ //'; }
press() { local at; for i in $(seq 15); do at=$(where "$1"); [ -n "$at" ] && break; sleep 1; done; sleep 1; echo "press $1 at $at"; adb shell input tap $at; }
# Scrolls slowly, with no flick at the end, until a button really is on the screen, and then presses it.
reach() { local y; for i in $(seq 9); do y=$(where "$1" | cut -d' ' -f2); [ -n "$y" ] && [ "$y" -gt 350 ] && [ "$y" -lt 2050 ] && break; if [ -n "$y" ] && [ "$y" -le 350 ]; then adb shell input swipe 1040 900 1040 1500 1200; else adb shell input swipe 1040 1700 1040 1000 1200; fi; sleep 2; done; press "$1"; }
clear() { sleep .3; MARK=$(wc -l < $L); }
# Says a task: opens the app, taps the ring, "speaks", taps Do it.
task() { adb shell am broadcast -n test.msg/test.fake.Say -a test.SAY --es say "'$1'" >/dev/null; adb shell am force-stop test.bank; adb shell am start -W -n test.msg/test.fake.Main >/dev/null; sleep 1; adb shell input keyevent HOME; sleep 1
  clear; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 3; adb shell input tap $RING; heard "heard: $1" "hears: $1" 30; [ -n "$2" ] && shot $2; press "Do it"; }
