#!/bin/bash
# Halo's own browser, downloads that repair themselves, films from Halo TV's service, and second tries.
cd "$(dirname "$0")/.."; O=$PWD/out; mkdir -p $O; . test/fn.sh
. test/start.sh
which ffmpeg >/dev/null || sudo apt-get install -y -qq ffmpeg >/dev/null 2>&1; ffmpeg -loglevel error -y -f lavfi -i testsrc=size=640x360:rate=25 -f lavfi -i sine=440 -t 60 -c:v libx264 -preset ultrafast -pix_fmt yuv420p -c:a aac -movflags +faststart /tmp/film.mp4; ls -la /tmp/film.mp4
python3 test/web.py > $O/web-server.txt 2>&1 & W=$!; python3 test/xtream.py > $O/xtream.txt 2>&1 & X=$!; trap "kill $S $LC $W $X; pkill -f /tmp/host/helper.py" EXIT
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
echo "--- downloads that repair themselves"
task "get the test files"; heard "web open: Done. <page>" "opens its own browser and reads the page" 60; heard "web files: Done. Files on this page" "finds the files" 40; heard "fetch: refused .403.: asking again as a computer" "looks for a way past a refusal" 90; sleep 1; shot 90-downloads; heard "fetch: the link was out of date: the page has a new one" "finds the new link" 90
heard "fetch: a web page came instead of the file: going on with music.mp3" "goes on from a page to the file" 60; heard "fetch: the connection broke off: going on from|unexpected end of stream: going on from" "goes on where it broke off" 60; heard "done: All there" "all five are there" 60; sleep 1; shot 91-done
adb shell "find /sdcard/Download/Downloader -type f" | tee $O/got.txt; [ "$(wc -l < $O/got.txt)" = 5 ]; ok $? "five files are in Downloads"; F=$(grep big $O/got.txt | tr -d '\r'); adb pull "$F" /tmp/big >/dev/null; python3 -c "assert open('/tmp/big','rb').read()==bytes(i*7%251 for i in range(3_000_000))"; ok $? "the broken one is whole again"; press Close
echo "--- a search that is turned away"
task "search the web for rain"; heard "web: turned away, tries duckduckgo.com" "one search engine says no, so it asks another" 60; heard "done: Searched" "and goes on" 90; press Close
echo "--- a form on the web"
task "fill in the web form"; heard "web type: Not done. Passwords, codes" "leaves the password box alone" 60; heard "asks: Send this" "asks before it sends a form" 60; sleep 1; shot 92-webform; ! grep -q POST $O/web-server.txt; ok $? "nothing is sent before the yes"; press Send; heard "done: The web form is sent" "sends it" 40; grep -q "POST {'name': \['Asha'\]" $O/web-server.txt; ok $? "with what was filled in"; press Close
echo "--- does not give up at once"
task "do the hopeless thing"; heard "wants to give up" "thinks again before it gives up" 40; heard "done: Found another way" "and finds a way" 30; press Close
task "this comes right the second time"; heard "looks into it: I got stuck" "looks into why it got stuck" 60; heard "done: The second try worked" "and the second try works" 60; press Close
task "something impossible"; heard "ended: I got stuck" "ends when the second try fails too" 90; press Close
echo "--- the page with problems, and Halo TV"
clear; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 3; press "Safety and settings"; sleep 1; adb shell input swipe 540 1900 540 700 300; sleep 2; shot 93-settings; press "Problems"; sleep 2; shot 94-problems; adb shell input keyevent BACK; sleep 1; adb shell input swipe 540 1700 540 1000 1200; sleep 2; press "Halo TV"; sleep 2; shot 95-signin
press "Server address"; adb shell input text "http://10.0.2.2:8099"; press "Username"; adb shell input text demo; press "Password"; adb shell input text secret; sleep 1; adb shell input keyevent 111; sleep 2; press "Sign in"; heard "films: signed in: true" "signs in to the TV service" 20; sleep 1; shot 96-signedin
! adb shell run-as $P cat shared_prefs/films.xml | grep -q secret; ok $? "the password is not readable in the app's files"; adb shell input keyevent BACK; sleep 1; adb shell input keyevent BACK; sleep 1
task "show me halo heist"; heard "films: .Halo Heist. -> Halo Heist" "finds the film" 40; heard "film: plays Halo Heist" "it plays on the phone" 40; sleep 20; shot 97-film; heard "done: It plays" "and is done" 20; adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null; sleep 2
adb shell run-as $P cat shared_prefs/films.xml | grep -q 'name="at:movie:5001"'; ok $? "remembers where it stopped" 
logs > $O/log.txt; ! grep -qP "secret(?! box)" $O/requests.jsonl; ok $? "the sign-in never went to Claude"; adb logcat -d -s AndroidRuntime > $O/crash.txt; ! grep -q "$P" $O/crash.txt; ok $? "no crash"
