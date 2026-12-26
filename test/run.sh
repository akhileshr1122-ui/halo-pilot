#!/bin/bash
# Runs the app on an emulator: a pretend chat app and bank, the real helper with the real Claude Code, and a stand-in for Claude's server.
cd "$(dirname "$0")/.."; O=$PWD/out; mkdir -p $O; . test/fn.sh
. test/start.sh
echo "--- text Sam, yes"
task "text Sam I will be there by 7" 04-listening; sleep 1; shot 05-thinking
heard "asks: Send this to Sam. \| In Messages Test, by pressing .Send. \| I.ll be there by 7" "asks before sending, with the real text" 60 || { shot 05-stuck; adb logcat -d | tail -400 > $O/stuck.txt; exit 1; }; never "SENT" "nothing is sent before the yes"; sleep 1; shot 06-ask
press Send; heard "SENT to Sam: I.ll be there by 7" "sends after the yes"; heard "done: Sent to Sam" "says it is done"; sleep 1; shot 07-done
sleep 6; shot 08-gone
echo "--- text Sam, no"
task "text Sam but no"; heard "asks: Send this" "asks again for a new task" 60; press "Don't send"; heard "ended: Okay" "takes no for an answer"; never "SENT" "no means nothing is sent"; sleep 1; shot 09-refused; press Close
echo "--- text Sam, change it"
task "text Sam then change"; heard "asks: Send this" "asks" 60; press "Change it"; sleep 2; adb shell input text "8%sinstead"; sleep 1; shot 10-change; press OK
heard "asks: .*I.ll be there by 8" "changes the text and asks again" 60; press Send; heard "SENT to Sam: I.ll be there by 8" "sends the changed text"; heard "done: Sent to Sam" "and finishes"; sleep 1
echo "--- bank"
task "open my bank"; heard "ended: My Test Bank is off limits" "will not open a bank" 40; sleep 1; shot 11-bank; press Close
echo "--- password"
task "sign in for me"; heard "ended: This needs your password" "leaves passwords to the user" 60; never "PASSWORD TOUCHED" "the password box is untouched"; sleep 1; press Close
echo "--- picture"
task "draw a dot"; heard "asks: Tap here" "asks where nothing says what is there" 60; heard "ring stays at" "shows the place it asks about"; sleep 1; shot 12-point; press Yes; heard "DRAWN at" "taps the right place"; heard "done: Drawn" "picture task is done"
echo "--- scroll and a long answer"
task "look at my old chats"; heard "scrolled [1-9]" "scrolls" 60; heard "done: You have thirty" "answers in words"; sleep 1; shot 13-answer; press Close
echo "--- question"
task "ask me which one"; heard "asks: Which Sam" "asks a question" 40; sleep 2; adb shell input text "Sam%sSmith"; sleep 1; shot 14-question; press Answer; heard "done: You said Sam Smith" "uses the answer"; sleep 1
echo "--- nonsense from Claude"
task "talk nonsense"; heard "ended: Claude's answers could not" "stops when answers make no sense" 60; press Close
echo "--- stuck"
task "something impossible"; heard "ended: I got stuck" "gives up when nothing works" 40; press Close
echo "--- the user takes over, then goes on, then stops"
task "be slow"; sleep 3; adb shell input tap 540 900; heard "paused: You have control" "a touch hands control back" 5; sleep 1; shot 15-paused
sleep 8; never "Opened" "nothing happens while paused"
set -- $(where Stop); adb shell input tap 420 $2; heard "RESULT: Waited" "goes on after a tap" 40; sleep 1; shot 16-working
press Stop; heard "halo.*: stopped" "Stop stops" 5; sleep 1; N=$(wc -l < $O/requests.jsonl); sleep 8; [ "$(wc -l < $O/requests.jsonl)" = $N ]; ok $? "nothing runs after Stop"; shot 17-stopped
echo "--- a bank opens in the middle of a task"
task "be slow again"; sleep 3; adb shell am start -n test.bank/test.fake.Main >/dev/null; heard "ended: My Test Bank is off limits" "stops when a bank comes to the front" 40; press Close
echo "--- the phone locks"
task "be slow once more"; sleep 3; adb shell input keyevent 223; heard "halo.*: stopped" "stops when the screen goes dark" 8; adb shell input keyevent 224; sleep 1; adb shell wm dismiss-keyguard; sleep 1
echo "--- typed task and the other screens"
clear; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 3; press "Safety and settings"; sleep 2; shot 18-safety; press "Choose blocked apps"; sleep 3; shot 19-apps; adb shell input keyevent BACK; adb shell input keyevent BACK; sleep 2
set -- $(where "Send task"); adb shell input tap 400 $2; sleep 2; adb shell input text "open%smy%sbank"; sleep 1; shot 20-typed; press "Send task"; heard "task: open my bank" "a typed task starts"; heard "ended: My Test" "and runs" 40; press Close
python3 - $O/requests.jsonl <<'X'
import json, sys
all_ = open(sys.argv[1]).read(); rows = [json.loads(l) for l in all_.splitlines()]
def ok(what, good): print("PASS" if good else "FAIL", what); open(sys.argv[1].replace("requests.jsonl", "result.txt"), "a").write(("PASS " if good else "FAIL ") + what + "\n")
ok("nothing from the bank reached Claude", "1234" not in all_ and "balance" not in all_)
ok("the password never reached Claude", "hunter2" not in all_)
ok("a picture was sent only when asked for", sum(r["picture"] for r in rows) == 1)
print(next(r["last"] for r in rows if "Sam" in r["last"].split("<screen>")[-1]))
X
logs > $O/log.txt; adb logcat -d -s AndroidRuntime > $O/crash.txt; ! grep -q "$P" $O/crash.txt; ok $? "no crash"
grep "step" $L | grep -oE "after [0-9]+ ms" | sort | uniq -c | sort -rn | head -3
kill $S; pkill -f /tmp/host/helper.py; adb reverse --remove-all
