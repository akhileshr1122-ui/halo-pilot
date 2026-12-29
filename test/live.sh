#!/bin/bash
# The live view: what Halo sees while the user talks, what it leaves out, what it watches for; and talk that is not for it.
cd "$(dirname "$0")/.."; O=$PWD/out; mkdir -p $O; . test/fn.sh; pip install -q pillow >/dev/null 2>&1
. test/start.sh
speak() { echo "speak $1"; adb push test/voice/$1.pcm /data/local/tmp/say.pcm >/dev/null; adb shell "cat /data/local/tmp/say.pcm | run-as $P sh -c 'cat > files/say.tmp && mv files/say.tmp files/say.pcm'"; }
page() { adb shell am start -W -n test.msg/test.fake.Main --es page "$1" >/dev/null; }
for p in POST_NOTIFICATIONS CALL_PHONE READ_CONTACTS SEND_SMS READ_CALENDAR WRITE_CALENDAR CAMERA; do adb shell pm grant $P android.permission.$p; done; adb shell dumpsys deviceidle whitelist +$P >/dev/null
count() { wc -l < $O/requests.jsonl; }
clear; press "Listen for “Halo”"; heard "ear: ready" "the ear starts" 60; sleep 4
echo "--- learns the voice"
press "Safety and settings"; sleep 2; press "Teach Halo your voice"; heard "lesson: starts" "the voice lesson starts"; sleep 2; for i in 1 2 3 4 5 6; do speak l$i; sleep 7; done; heard "lesson: done" "learns the voice"; adb shell input keyevent BACK; sleep 1; adb shell input keyevent BACK; sleep 1; adb shell input keyevent HOME; sleep 2
cost() { adb shell top -b -n 1 -d 6 -H -p $(adb shell pidof $P | tr -d "\r") | sed 1,4d | head -7; }
echo "--- videos and music keep their volume"
music() { adb shell am broadcast -n test.msg/test.fake.Say -a test.SAY --ez music $1 >/dev/null; }
vol() { adb shell cmd media_session volume --stream 3 --get | grep -oE "volume is [0-9]+" | grep -oE "[0-9]+"; }
paused() { logs | grep -cE "music paused|music from"; }
adb shell cmd media_session volume --stream 3 --set 12 >/dev/null; V=$(vol); clear; music true; sleep 12; never "call mode on" "stays out of call mode while something plays"; speak other; sleep 7; speak otherdown; sleep 7; speak otherdown; sleep 7; [ "$(vol)" = "$V" ] && [ $(paused) = 0 ]; ok $? "voices in a video change nothing ($(vol) of $V, $(paused) pauses)"; adb shell dumpsys audio | grep -iE "mode owner|Audio mode" | head -2; music false; sleep 6
adb shell run-as $P touch files/callhelps; clear; music true; heard "ear: call mode on" "with the call filter chosen: on" 15; heard "ear: call mode takes" "it helps" 25; clear; speak otherdown; sleep 6; [ "$(vol)" = "$V" ]; ok $? "someone else still changes nothing"; heard "a voice, not yours" "and it knows why" 3; clear; speak open; heard "ear: a voice, music from|music paused" "your own voice does"; heard "quick: open" "and the command is heard"; sleep 9; [ "$(vol)" = "$V" ]; ok $? "then it is as loud as before ($(vol))"; music false; heard "ear: call mode off" "leaves call mode" 20; adb shell run-as $P rm files/callhelps; sleep 3
echo "--- side talk, without the live view"
sleep 10; clear; N=$(count); speak open; heard "quick: open messages test: Opened" "opens an app"; sleep 4; clear; speak side1; heard "-> Not for me" "hears that a question is for someone else"; sleep 3; speak side2; sleep 7; [ "$(logs | grep -c -- "-> Not for me")" = 2 ]; ok $? "and a story too"; never "task:|quick:|device:" "side talk starts nothing"; sleep 1; shot 110-side; [ $(count) = $N ]; ok $? "and asks Claude nothing"
speak down; heard "quick: down .*Scrolled" "a command right after it still works"
adb shell input keyevent HOME; sleep 14; adb shell input tap 540 1000; sleep 1; clear; speak amid; heard "quick: open messages test: Opened" "takes the command out of the middle of a story"; sleep 3; clear; speak trail; heard "quick: down .*Scrolled" "drops what is said after the command"; never "task:" "and does not make a task of it"
echo "--- live view on, by voice"
sleep 3; page sam; sleep 2; clear; speak golive; heard "live: on" "goes on by voice"; heard "live: sees test.msg, [0-9]+ by [0-9]+" "sees the app in front"; sleep 5; shot 111-live
clear; N=$(count); speak mean; heard "task: [Ww]hat does this mean" "asks without the name"; heard "done: Sam asks when you come" "Claude sees the screen" 40; sleep 1; shot 112-answer; [ $(count) = $((N+1)) ]; ok $? "one question, one answer, no extra look"
sleep 6; clear; adb shell input tap 540 1000; sleep 2; never "needs the name again|live: off" "a touch does not end it"; shot 113-stays
echo "--- something that was only there for a moment"
page flash; heard "FLASH OVER" "it comes and goes" 15; sleep 2; clear; speak whatwas; heard "done: Something red came and went" "Claude sees what is gone already" 40
python3 - $O/requests.jsonl <<'X'
import json, sys
r = [json.loads(l) for l in open(sys.argv[1])]; t = [x for x in r if "was that" in x["last"].lower()]
def ok(what, good): print("PASS" if good else "FAIL", what); open(sys.argv[1].replace("requests.jsonl", "result.txt"), "a").write(("PASS " if good else "FAIL ") + what + "\n")
ok("the live view is one conversation", bool(t) and t[-1]["n"] > 1); print(t and (t[-1]["n"], t[-1]["pictures"], t[-1]["model"], t[-1]["last"][:600]))
X
echo "--- shows where"
sleep 6; page sam; sleep 3; clear; speak where; heard "shows [0-9]+ [0-9]+" "puts a ring around it" 40; sleep 1; shot 114-shows; heard "done: Press the arrow" "and says it"
echo "--- side talk, with the live view"
sleep 8; clear; N=$(count); speak side1; heard "-> Not for me" "still knows side talk"; sleep 4; speak side2; sleep 6; never "task:" "and does nothing"; [ $(count) = $N ]; ok $? "and sends nothing"
echo "--- watches for something"
page load; sleep 2; clear; speak watchit; heard "live: watches for Download" "watches" 40; heard "live: look [0-9]+ .*not yet" "looks by itself" 30; shot 115-watches; heard "LOADED" "the download ends" 60; heard "live: look [0-9]+ .*seen: The download is done" "sees it" 25; heard "SAYS The download is done" "and says so by itself"; sleep 2; shot 116-seen; logs | grep "live: look"
sleep 8; N=$(count); sleep 12; [ $(count) = $N ]; ok $? "then it asks nothing more"
echo "--- a correction while it works"
adb shell input keyevent HOME; sleep 2; clear; speak slow; heard "task: be slow" "a slow task"; sleep 3; speak notthat; heard "steer: " "hears the correction" 12; heard "done: You said" "and follows it" 30; never "halo.*: stopped" "without starting anew"
echo "--- what it never sees"
sleep 6; page sign; sleep 3; clear; speak mean; heard "task: [Ww]hat does this mean" "a question beside a password"; heard "done: I see no picture" "no picture goes out" 40; ! tail -1 $O/requests.jsonl | grep -q '"picture": true'; ok $? "none at all"
sleep 5; adb shell am start -W -n test.bank/test.fake.Main >/dev/null; sleep 5; clear; N=$(count); speak mean; heard "off limits" "a bank is off limits here too" 40; [ $(count) = $N ]; ok $? "nothing of the bank goes to Claude"; adb shell am force-stop test.bank
echo "--- what it costs the phone"
page sam; sleep 6; sleep 6; echo with the live view; cost; adb shell dumpsys meminfo $P | grep -E "TOTAL PSS"
echo "--- off by voice"
clear; speak nolive; heard "live: off, by voice" "ends by voice"; sleep 9; echo without; cost; shot 117-off; clear; speak mean; sleep 7; never "task:" "then the name is needed again"
echo "--- the switch in the app, and the lock"
adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 3; shot 118-home; clear; press "Live view"; heard "live: on" "goes on by the switch"; sleep 3; shot 119-home-on; adb shell input keyevent HOME; sleep 4; A=$(cat $L | grep -oE "orb @ [0-9]+ [0-9]+" | tail -1 | cut -c7-); echo "halo at $A"; set -- $A; clear; adb shell input swipe $1 $2 300 700 600; heard "orb put at" "the small halo can be moved"; sleep 1; shot 121-moved; adb shell input tap 300 700; sleep 2; shot 120-card; never "live: off" "a tap only shows the card"
adb shell input keyevent 223; heard "live: off, the screen went dark" "ends when the screen goes dark"; adb shell input keyevent 224; sleep 1; adb shell wm dismiss-keyguard
python3 - $O/requests.jsonl <<'X'
import sys
a = open(sys.argv[1]).read()
def ok(what, good): print("PASS" if good else "FAIL", what); open(sys.argv[1].replace("requests.jsonl", "result.txt"), "a").write(("PASS " if good else "FAIL ") + what + "\n")
ok("nothing from the bank reached Claude", "1234.56" not in a and "balance" not in a); ok("the password never reached Claude", "hunter2" not in a)
X
logs > $O/log.txt; adb logcat -d -s AndroidRuntime DEBUG > $O/crash.txt; ! grep -q "$P" $O/crash.txt; ok $? "no crash"
kill $S; pkill -f /tmp/host/helper.py; adb reverse --remove-all
