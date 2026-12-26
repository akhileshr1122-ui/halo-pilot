#!/bin/bash
# Hands-free on an emulator: recordings go into the ear in place of the microphone; the speech model is the real one.
cd "$(dirname "$0")/.."; O=$PWD/out; mkdir -p $O; . test/fn.sh
. test/start.sh
speak() { echo "speak $1"; adb push test/voice/$1.pcm /data/local/tmp/say.pcm >/dev/null; adb shell "cat /data/local/tmp/say.pcm | run-as $P sh -c 'cat > files/say.tmp && mv files/say.tmp files/say.pcm'"; }
fresh() { adb shell am force-stop test.bank; adb shell am start -W -n test.msg/test.fake.Main >/dev/null; sleep 1; adb shell input keyevent HOME; sleep 10; clear; }
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
clear; press "Listen for “Halo”"; heard "ear: ready" "the ear starts" 60; sleep 2; shot 50-on; sleep 8; adb shell input keyevent HOME; sleep 2
echo "--- not for Halo"
clear; speak hello; sleep 9; never "task:|quick:" "ordinary talk starts nothing"
echo "--- quick things, without Claude"
fresh; N=$(wc -l < $O/requests.jsonl); speak open; heard "quick: open messages test: Opened" "opens an app by voice"; sleep 1; shot 51-opened
speak down; heard "quick: down .*Scrolled" "goes on without the name"; heard "scrolled [1-9]" "and it scrolls"; sleep 2; shot 52-more; speak home; heard "quick: home" "goes home"
[ "$(wc -l < $O/requests.jsonl)" = $N ]; ok $? "none of that asked Claude"
echo "--- a whole task by voice, with a plan"
fresh; speak note; sleep 2; shot 53-hears; heard "task: quick note to Sam" "hears the task in one breath"; heard "asks: Send this to Sam" "asks before sending" 60; heard "ear: waits for an answer" "waits for a spoken answer"; shot 54-ask; never "SENT" "nothing is sent before the yes"
speak yes; heard "yes by voice" "takes yes by voice"; heard "SENT to Sam: hi Sam" "sends"; heard "done: Sent to Sam" "is done"; sleep 1; shot 55-done
logs | grep -c "step [0-9]* after" | { read n; echo "Claude was asked $n times"; [ "$n" -le 2 ]; }; ok $? "one plan did it"
echo "--- no by voice"
fresh; speak textsam; heard "asks: Send this to Sam" "asks" 60; heard "waits for an answer" "waits"; speak no; heard "no by voice" "takes no by voice"; heard "ended: Okay" "and stops"; never "SENT" "nothing was sent"
echo "--- stop by voice"
fresh; speak slow; heard "task: be slow" "a slow task starts"; sleep 4; speak stop; heard "halo.*: stopped" "Halo stop ends it" 12; sleep 1
echo "--- a bank by voice"
fresh; speak bank; heard "test bank: My Test Bank is off limits" "will not open a bank"; sleep 1; shot 56-bank; press Close
echo "--- just the name"
fresh; speak halo; heard "ear: Halo, ..$" "hears its name"; sleep 1; shot 57-listening; speak open; heard "quick: open" "then the command"
echo "--- the screen goes dark"
sleep 10; clear; adb shell input keyevent 223; sleep 2; speak open; sleep 6; never "quick:" "rests while the screen is off"; adb shell input keyevent 224; sleep 1; adb shell wm dismiss-keyguard; heard "quick: open" "and hears again after" 20
echo "--- the ring still works, with Android's own speech recognition"
fresh; task "text Sam from the ring"; heard "asks: Send this to Sam" "a task from the ring" 60; press "Don't send"; heard "ended: Okay" "ends"; press Close
echo "--- settings, then off"
clear; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 3; press "Safety and settings"; sleep 2; shot 58-settings; adb shell input keyevent BACK
fresh; speak off; heard "hands-free off" "turns off by voice"; heard "ear: off" "and lets go of the microphone"; clear; speak open; sleep 6; never "quick:" "off is off"
logs > $O/log.txt; adb logcat -d -s AndroidRuntime DEBUG > $O/crash.txt; ! grep -q "$P" $O/crash.txt; ok $? "no crash"
grep -oE "quick: .*ms|step [0-9]+ after [0-9]+ ms" $L
kill $S; pkill -f /tmp/host/helper.py; adb reverse --remove-all
