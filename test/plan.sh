#!/bin/bash
# The real Termux app with Ubuntu and the real Claude Code, set up with the line the app gives. Only Claude's server is a stand-in.
cd "$(dirname "$0")/.."; O=$PWD/out; mkdir -p $O; . test/fn.sh
python3 test/claude.py $O/requests-termux.jsonl > $O/claude2.txt 2>&1 & S=$!; follow; trap "kill $S $LC" EXIT
for f in msg bank; do adb install -r fake/build/outputs/apk/$f/debug/fake-$f-debug.apk; done; adb shell pm grant test.msg android.permission.RECORD_AUDIO; adb shell appops set test.msg RECORD_AUDIO allow; adb shell settings put secure voice_recognition_service test.msg/test.fake.Ears
T=com.termux; H=/data/data/$T/files
tx() { cat > /tmp/tx.sh; adb push /tmp/tx.sh /data/local/tmp/tx.sh >/dev/null; adb shell "cat /data/local/tmp/tx.sh | run-as $T sh -c 'cat > files/home/tx.sh; rm -f files/home/done files/home/out'"
  for try in 1 2 3 4 5 6; do adb shell am start -W -n $T/.app.TermuxActivity >/dev/null; sleep 5; adb shell input tap 540 600; sleep 1; adb shell input keyevent 66; adb shell input text 'bash%stx.sh%s\&\>out\;touch%sdone'; adb shell input keyevent 66
    sleep 6; adb shell "run-as $T ls files/home/out" 2>/dev/null | grep -q out && break; echo "Termux did not hear it, again" >&2; adb exec-out screencap -p > $O/40-termux-$try.png; done
  for i in $(seq ${1:-200}); do adb shell "run-as $T ls files/home/done" 2>/dev/null | grep -q done && break; sleep 3; done; adb exec-out run-as $T cat files/home/out; }
curl -sSfL --retry 3 --max-time 180 -o /tmp/termux.apk https://github.com/termux/termux-app/releases/download/v0.118.3/termux-app_v0.118.3+github-debug_x86_64.apk
adb install -r /tmp/termux.apk; adb shell pm grant $T android.permission.POST_NOTIFICATIONS; adb shell am start -W -n $T/.app.TermuxActivity >/dev/null
for i in $(seq 40); do adb shell "run-as $T ls files/usr/bin/apt" 2>/dev/null | grep -q apt && break; sleep 3; done; sleep 3
tx 300 <<'X' > $O/termux-1.txt
export DEBIAN_FRONTEND=noninteractive; A="-y -o Dpkg::Options::=--force-confnew"
echo "deb https://packages.termux.dev/apt/termux-main stable main" > $PREFIX/etc/apt/sources.list
apt-get update; apt-get $A dist-upgrade; apt-get update; apt-get $A install proot-distro; proot-distro install ubuntu
X
tail -3 $O/termux-1.txt
tx 200 <<'X' > $O/termux-2.txt
proot-distro login ubuntu -- bash -c 'apt-get update -qq; apt-get install -qq -y curl >/dev/null; curl -fsSL https://claude.ai/install.sh | bash -s 2.1.346
cd ~/.local/bin; echo "{\"hasCompletedOnboarding\":true,\"customApiKeyResponses\":{\"approved\":[\"test\"]}}" > ~/.claude.json
printf "#!/bin/bash\nexport ANTHROPIC_BASE_URL=http://10.0.2.2:8080 ANTHROPIC_API_KEY=test\nexec $(readlink -f claude) \"\$@\"\n" > c; rm claude; mv c claude; chmod +x claude; ./claude --version'
X
tail -3 $O/termux-2.txt
# As new, installed after Termux so that Android knows Termux's permission.
adb uninstall $P >/dev/null; adb install -r app/build/outputs/apk/pilot/debug/app-pilot-debug.apk >/dev/null; adb shell pm grant $P android.permission.RECORD_AUDIO
adb shell pm grant $P $T.permission.RUN_COMMAND; ok $? "Termux knows the permission"
clear; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 4; shot 30-connect; press "Copy and open Termux"; sleep 4; shot 31-termux
adb exec-out run-as $P cat files/setup.txt > /tmp/setup.sh; [ -s /tmp/setup.sh ]; ok $? "the button gives a setup line"
tx 40 < /tmp/setup.sh | tee $O/setup.txt; grep -q "^READY" $O/setup.txt; ok $? "the setup line works in the real Termux"
adb shell settings put secure enabled_accessibility_services $P/$P.PilotService; adb shell settings put secure accessibility_enabled 1; sleep 3
clear; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 6; shot 32-connected; RING=$(where "Start talking"); [ -n "$RING" ]; ok $? "the app sees that Claude is connected"
task "text Sam from Termux"; heard "asks: Send this to Sam" "a whole task runs through Termux" 120; press Send; heard "SENT to Sam" "and sends"; heard "done: Sent" "and is done"; logs | grep "step" | cut -c1-160
adb shell am force-stop $T; sleep 3; task "text Sam from sleep"; heard "asks: Send this to Sam" "a task wakes Termux by itself" 150; press Send; heard "done: Sent to Sam" "and finishes"; shot 33-woken
logs | grep "step" | cut -c1-160; logs > $O/log-termux.txt
echo "--- a job in the real Ubuntu, with its tools fetched for the first time"
tx 420 <<'X' | tee $O/job.txt
cat > job.py <<'Y'
import json, os, time, urllib.request
h = os.path.expanduser("~/.halopilot/"); k = open(h + "token").read().strip()
def call(p, b, **x): return urllib.request.urlopen(urllib.request.Request("http://127.0.0.1:8378" + p, b, {"x-halo": k, **x}), timeout=90).read()
call("/give", b"This is a long resume with many words", **{"x-project": "Real%20job", "x-name": "resume.txt"})
call("/work", json.dumps({"project": "Real job", "text": "JOB shorter", "model": "claude-sonnet-5-6"}).encode()); last = ""
while True:
    s = json.loads(call("/working", b"{}"))
    if s["line"] != last: last = s["line"]; print(s["seconds"], last)
    if s["end"]: break
    time.sleep(2)
print("JOB", s["end"], s["files"], s["say"]); print(call("/take", json.dumps({"project": "Real job", "name": "resume short.txt"}).encode()))
Y
python ~/.halopilot/helper.py; python job.py
proot-distro login ubuntu -- bash -c 'ls ~/.halopilot; java -version 2>&1 | head -1; sqlite3 --version; python3 -c "import fitz, docx, openpyxl, pypdf, reportlab; print(\"documents ok\")"'
X
grep -q "JOB done \['resume short.txt'\]" $O/job.txt; ok $? "a job runs in the real Ubuntu and gives its file back"
grep -q "documents ok" $O/job.txt; ok $? "the document tools are there"; grep -q "openjdk version" $O/job.txt; ok $? "Java is there"
