#!/bin/bash
# The large speech model, loaded by the app itself, and film after film on the Fire TV. The emulator is its own Fire TV.
cd "$(dirname "$0")/.."; O=$PWD/out; mkdir -p $O; . test/fn.sh
. test/start.sh
speak() { echo "speak $1"; adb push test/voice/$1.pcm /data/local/tmp/say.pcm >/dev/null; adb shell "cat /data/local/tmp/say.pcm | run-as $P sh -c 'cat > files/say.tmp && mv files/say.tmp files/say.pcm'"; }
fresh() { adb shell am force-stop test.bank; adb shell am start -W -n test.msg/test.fake.Main >/dev/null; sleep 1; adb shell input keyevent HOME; sleep 10; clear; }
for p in POST_NOTIFICATIONS CALL_PHONE READ_CONTACTS SEND_SMS READ_CALENDAR WRITE_CALENDAR CAMERA; do adb shell pm grant $P android.permission.$p; done; adb shell dumpsys deviceidle whitelist +$P >/dev/null
echo "--- gets the large model, with hands-free off and the app closed"
settings() { adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 3; press "Safety and settings"; sleep 2; adb shell input swipe 540 1900 540 700 300; sleep 2; }
adb shell svc wifi disable; adb shell svc data disable; sleep 4; clear; settings; shot 99-offline; press "Better hearing"; heard "sharp row: There is no internet" "says that there is no internet" 10; adb shell svc wifi enable; adb shell svc data enable; sleep 12
clear; press "Better hearing"; heard "sharp row: Downloading" "the page shows the download moving" 20; shot 101-loading
adb shell input keyevent HOME; sleep 4; adb shell dumpsys notification --noredact | grep -q "Downloading, [0-9]* of 488 MB"; ok $? "a notification shows how far it is"; adb shell cmd statusbar expand-notifications; sleep 2; shot 101-notice; adb shell cmd statusbar collapse
heard "sharp: unpacks" "loads 480 MB with the app closed" 400; heard "sharp: loaded" "unpacks it and checks every file" 600
adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 3; shot 102-done; adb shell input keyevent BACK; sleep 2; press "Listen for “Halo”"; heard "ear: ready" "the ear starts" 60; heard "sharp: ready after" "and uses it" 90
adb shell input keyevent BACK; sleep 1; press "Safety and settings"; sleep 2; adb shell input swipe 540 1900 540 700 300; sleep 2; shot 102-on; adb shell input keyevent BACK; sleep 1
adb install -r fake/build/outputs/apk/duet/debug/fake-duet-debug.apk >/dev/null
echo "--- a film by its Indian name"
fresh; speak dhurandhar; heard "sharp: .*Dh?urandh?ar" "the large model hears Dhurandhar" 30; heard "title: .*sounds like Dhurandhar" "and the list knows the film"; heard "task: On the Fire TV: play .Dhurandhar" "opens Halo TV with it" 90; heard "DUET TYPED [Dd]hurandhar" "types it" 60; heard "DUET LOADS [Dd]hurandhar" "starts it" 60; heard "tv eyes: keys down ok .* playing" "sees that it really plays, also after a wait" 60; heard "done: Playing [Dd]hurandhar" "and says so" 40; shot 103-plays
echo "--- another one while that plays"
sleep 3; clear; speak dune; heard "title: .*sounds like Dune" "hears Dune" 40; heard "task: On the Fire TV: play .Dune" "reaches the TV a second time" 90; heard "DUET LOADS [Dd]une" "starts it" 90; heard "done: Playing [Dd]une" "and it plays" 60
[ $(grep -c "tv link: open" $L) = 1 ]; ok $? "all over one connection"
echo "--- the connection is cut"
adb root >/dev/null; sleep 5; adb wait-for-device; kill $LC 2>/dev/null; adb logcat -v time -T 1 -s halo:V fake:V >> $L & LC=$!; adb reverse tcp:8378 tcp:8378; sleep 3; clear; speak premalu; heard "title: .*sounds like Premalu" "hears Premalu" 40; heard "tv link: (was cut|open)" "connects again by itself" 60; heard "DUET LOADS [Pp]remalu" "starts it" 120; heard "done: Playing [Pp]remalu" "and it plays" 60
echo "--- short things stay quick"
adb shell am force-stop com.haloapps.duet; fresh; speak l3; heard "device: time: It's [0-9]" "tells the time"; never "sharp: .[A-Z]" "without the large model"; speak note; heard "sharp: .*note to Sam" "a task goes through it"; heard "asks: Send this to Sam" "and is done" 60; heard "waits for an answer" "waits for the answer"; speak yes; heard "SENT to Sam" "the yes is heard as before"
echo "--- a voice over the music, as in Duet"
music() { adb shell am broadcast -n test.msg/test.fake.Say -a test.SAY --ez music $1 >/dev/null; }
vol() { adb shell cmd media_session volume --stream 3 --get | grep -oE "volume is [0-9]+" | grep -oE "[0-9]+"; }
adb shell run-as $P touch files/callhelps; adb shell cmd media_session volume --stream 3 --set 12 >/dev/null; fresh; music true; heard "ear: call mode on" "the phone goes into call mode for a song" 15; heard "ear: call mode takes" "sees that the filter helps" 25; V=$(vol); echo "volume $V"
clear; speak open; heard "ear: a voice, music from" "the music goes down as soon as someone talks"; heard "quick: open" "hears the command"; heard "music back to $V" "the music comes back" 15; sleep 1; [ "$(vol)" = "$V" ]; ok $? "as loud as before ($(vol))"
sleep 10; music false; heard "ear: call mode off" "leaves call mode after the song" 20; sleep 1; adb shell dumpsys audio | grep -iE "^ *- mode|mode owner|Audio mode" | head -4
grep -oE "sharp: .*ms" $L | tail -12; adb shell dumpsys meminfo $P | grep -E "TOTAL PSS|TOTAL:" 
logs > $O/log.txt; adb logcat -d -s AndroidRuntime DEBUG > $O/crash.txt; ! grep -q "$P" $O/crash.txt; ok $? "no crash"
kill $S; pkill -f /tmp/host/helper.py; adb reverse --remove-all
