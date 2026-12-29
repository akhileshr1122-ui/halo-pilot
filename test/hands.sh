#!/bin/bash
# Hands-free on an emulator: recordings go into the ear in place of the microphone; the speech model is the real one.
cd "$(dirname "$0")/.."; O=$PWD/out; mkdir -p $O; . test/fn.sh
. test/start.sh
speak() { echo "speak $1"; adb push test/voice/$1.pcm /data/local/tmp/say.pcm >/dev/null; adb shell "cat /data/local/tmp/say.pcm | run-as $P sh -c 'cat > files/say.tmp && mv files/say.tmp files/say.pcm'"; }
fresh() { adb shell am force-stop test.bank; adb shell am start -W -n test.msg/test.fake.Main >/dev/null; sleep 1; adb shell input keyevent HOME; sleep 10; clear; }
for p in POST_NOTIFICATIONS CALL_PHONE READ_CONTACTS SEND_SMS READ_CALENDAR WRITE_CALENDAR CAMERA; do adb shell pm grant $P android.permission.$p; done; adb shell dumpsys deviceidle whitelist +$P >/dev/null
adb shell content insert --uri content://com.android.contacts/raw_contacts --bind account_type:n: --bind account_name:n:; C=$(adb shell content query --uri content://com.android.contacts/raw_contacts --projection _id | tail -1 | sed 's/.*_id=//' | tr -d '\r'); echo "contact $C"
adb shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$C --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:'Sam Miller'"; adb shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$C --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:5551234 --bind data2:i:2"
count() { wc -l < $O/requests.jsonl; }
clear; press "Listen for “Halo”"; heard "ear: ready" "the ear starts" 60; sleep 2; shot 50-on; sleep 8; adb shell input keyevent HOME; sleep 2
echo "--- not for Halo"
clear; speak hello; sleep 8; speak talk; sleep 8; never "task:|quick:|device:" "ordinary talk starts nothing"; heard "No .Halo." "and it says why"
echo "--- quick things, without Claude"
fresh; N=$(count); speak open; heard "quick: open messages test: Opened" "opens an app by voice"; sleep 1; shot 51-opened
speak down; heard "quick: down .*Scrolled" "goes on without the name"; heard "scrolled [1-9]" "and it scrolls"; sleep 2; shot 52-more
clear; heard "orb" "gets small when nothing is said" 20; sleep 2; shot 52-orb; sleep 14; speak again; heard "quick: up .*Scrolled" "still listens much later, without the name"; heard "scrolled [0-9]" "and scrolls up"
speak home; heard "quick: home" "goes home"
echo "--- a touch ends it"
sleep 3; clear; adb shell input tap 540 1000; heard "needs the name again" "a touch on the screen ends it"; sleep 1; speak down; sleep 6; never "quick:" "then the name is needed"
echo "--- the phone does these by itself"
fresh; speak l3; heard "device: time: It's [0-9]" "tells the time"; sleep 3; shot 60-time; speak math; heard "device: math: That's 180" "does sums"
speak bton; heard "tiles: bluetooth was on|tiles: Bluetooth is on" "Bluetooth: knows it is on" 30; sleep 4; B=$(adb shell settings get global bluetooth_on | tr -d '\r'); echo "bluetooth is $B"; clear; speak btoff; heard "tiles: Bluetooth is off" "says it is off" 45; sleep 1; shot 61-bluetooth; [ "$(adb shell settings get global bluetooth_on | tr -d '\r')" = 0 ]; ok $? "turns Bluetooth off"; clear; speak bton; heard "tiles: Bluetooth is on" "says it is on" 45; [ "$(adb shell settings get global bluetooth_on | tr -d '\r')" = 1 ]; ok $? "and on"
fresh; speak alarm; heard "later: alarm .* in [0-9]+ s" "sets an alarm"; heard "device: alarm: Alarm set for 7 AM" "for the right time"; speak remind; heard "device: remind: I'll remind you to call the bank at 5 PM tomorrow" "sets a reminder"; sleep 1; shot 62-remind
clear; speak timer; heard "device: timer: Timer set for 20 seconds" "sets a timer"; heard "later: rings: Timer is done" "it rings" 40; sleep 2; shot 63-rings; speak quiet; heard "later: hushed" "and stop ends it"
[ $(count) = $N ]; ok $? "none of that asked Claude"
echo "--- a text message"
fresh; speak textsam; heard "device: text: Text Sam Miller: I will be there. Send it" "asks before a text"; sleep 2; shot 64-text; never "texts Sam" "sends nothing before the yes"; speak no; heard "ear: .No.* -> Answer" "hears no"; sleep 2; never "texts Sam" "and does not send it"; clear; speak textsam; heard "Send it" "asks again"; heard "waits for an answer" "waits"; speak yes; heard "texts Sam Miller: I will be there" "sends after yes"
echo "--- a question"
fresh; speak ask; heard "task: who was Isaac Newton" "a question goes to Claude"; heard "done: Isaac Newton was" "gets an answer" 40; sleep 1; shot 65-question; ! tail -1 $O/requests.jsonl | grep -q "App in front"; ok $? "without sending the screen"
echo "--- a whole task by voice, with a plan"
fresh; speak note; sleep 2; shot 53-hears; heard "task: quick note to Sam" "hears the task in one breath"; heard "asks: Send this to Sam" "asks before sending" 60; heard "ear: waits for an answer" "waits for a spoken answer"; shot 54-ask; never "SENT" "nothing is sent before the yes"
speak yes; heard "yes by voice" "takes yes by voice"; heard "SENT to Sam: hi Sam" "sends"; heard "done: Sent to Sam" "is done"; sleep 1; shot 55-done
logs | grep -c "step [0-9]* after" | { read n; echo "Claude was asked $n times"; [ "$n" -le 2 ]; }; ok $? "one plan did it"
echo "--- no by voice"
fresh; speak note; heard "asks: Send this to Sam" "asks" 60; heard "waits for an answer" "waits"; speak no; heard "no by voice" "takes no by voice"; heard "ended: Okay" "and stops"; never "SENT" "nothing was sent"
echo "--- stop by voice"
fresh; speak slow; heard "task: be slow" "a slow task starts"; sleep 4; speak stop; heard "halo.*: stopped" "Halo stop ends it" 12; sleep 1
echo "--- a bank by voice"
fresh; speak bank; heard "test bank: My Test Bank is off limits" "will not open a bank"; sleep 1; shot 56-bank
echo "--- just the name"
fresh; speak halo; heard "ear: .H[ae]l+o.* -> Listening" "hears its name"; sleep 1; shot 57-listening; speak open; heard "quick: open" "then the command"
echo "--- music plays"
fresh; adb shell am broadcast -n test.msg/test.fake.Say -a test.SAY --ez music true >/dev/null; heard "music plays" "music"; for i in $(seq 12); do adb shell input keyevent 24; done; clear; adb shell am broadcast -n test.msg/test.fake.Say -a test.SAY --ez music false >/dev/null; sleep 2; adb shell am broadcast -n test.msg/test.fake.Say -a test.SAY --ez music true >/dev/null; heard "ear: sees the music" "knows what the phone is playing" 8; sleep 1; clear; speak open; heard "music paused" "pauses the music"; heard "quick: open" "hears Halo over music"; sleep 9; clear; speak insong; heard "quick: open" "hears Halo in the middle of singing"; sleep 9; clear; speak down; heard "say .Halo. first" "but nothing else while it plays" 15; never "quick:" "so songs do nothing"; adb shell am broadcast -n test.msg/test.fake.Say -a test.SAY --ez music false >/dev/null
echo "--- a song by name"
sleep 6; fresh; N=$(count); speak song; heard "PLAY blinding lights" "asks the music app"; heard "play: blinding lights: plays" "and it plays" 20; sleep 4; shot 80-plays; never "SAYS" "says nothing over the song"; [ $(count) = $N ]; ok $? "without Claude"; adb shell am broadcast -n test.msg/test.fake.Say -a test.SAY --ez music false >/dev/null
echo "--- the user speaks while Halo speaks"
sleep 6; fresh; speak talks; heard "SAYS Once there was" "tells a story" 40; sleep 3; speak open; heard "SPEECH CUT" "stops talking when it hears Halo"; heard "quick: open" "and does it"
echo "--- paints"
fresh; python3 -c "
import zlib,struct,math
w,h=600,800; r=b''.join(b'\\0'+bytes(v for x in range(w) for v in ((250,190,60) if (x-300)**2+(y-260)**2<9000 else (40+y//8,110+y//10,200-y//12) if y<520 else (30,110+(x*7+y*3)%40,50))) for y in range(h))
c=lambda t,d: struct.pack('>I',len(d))+t+d+struct.pack('>I',zlib.crc32(t+d))
open('/tmp/picture.png','wb').write(b'\\x89PNG\\r\\n\\x1a\\n'+c(b'IHDR',struct.pack('>IIBBBBB',w,h,8,2,0,0,0))+c(b'IDAT',zlib.compress(r))+c(b'IEND',b''))"
speak paint; heard "paints" "opens the painter"; sleep 6; shot 81-show; adb push /tmp/picture.png /data/local/tmp/picture.png >/dev/null; adb shell "cat /data/local/tmp/picture.png | run-as $P sh -c 'cat > files/picture.png'"; speak now; heard "paint: plan after .*short, 1 places, 5 colours, 2 own strokes" "Claude decides how to paint it" 40; heard "paint: [0-9]+ strokes" "paints by voice" 60; sleep 9; shot 82-painting; heard "paint: done" "finishes" 90; sleep 1; shot 83-painted; clear; speak stormy; heard "paint: plan after .*swirl.*Night over the field" "paints it again the way it is told" 60; heard "paint: done" "finishes that too" 90; sleep 1; shot 87-night; python3 -m http.server 8091 --directory test/scene > $O/scene.txt 2>&1 & V=$!; adb shell "run-as $P sh -c 'echo http://10.0.2.2:8091/look.html?q= > files/lookup'"
clear; speak beach; heard "paint: looked up woman running, side view: true" "looks up how it looks, in the background" 60; heard "paint: shows [0-9]+ shapes" "shows the drawing while it is made" 60; shot 86-drawing; heard "paint: drawing of .* letters, new, 1 faces" "draws a new scene" 60; heard "paint: people fill" "looks for people in the photo, on the phone"; heard "paint: keeps the drawing" "looks at its own drawing" 60; heard "paint: plan after .*Evening run" "and paints that" 60; heard "paint: done" "finishes the scene" 100; sleep 1; shot 87-scene; grep -q "look.html" $O/scene.txt; ok $? "the search went out"; ! grep -q leak $O/scene.txt; ok $? "nothing in a drawing can load from the web"; adb shell run-as $P rm files/lookup; kill $V
clear; press "How to paint it"; adb shell input text "make%sthe%ssun%sblack"; sleep 1; shot 85-prompt; press "Send"; heard "paint: wish: make the sun black" "takes a typed wish"; heard "paint: drawing of 0 letters, on the photo, 0 faces, 1 recoloured" "changes only that, on the photo" 60; heard "paint: plan after .*Black sun" "and paints it" 60; heard "paint: done" "finishes the change" 100; sleep 1; shot 84-black
speak saveit; heard "paint: saved" "saves it"; sleep 1; adb shell input keyevent BACK; sleep 2
echo "--- a person in front of another place"
fresh; clear; adb push test/scene/person.png /data/local/tmp/picture.png >/dev/null; adb shell "cat /data/local/tmp/picture.png | run-as $P sh -c 'cat > files/picture.png'"; speak paint; heard "paints" "opens the painter again"; sleep 5; press "How to paint it"; adb shell input text "put%shim%sin%sheaven"; press "Send"; heard "paint: people fill [1-9][0-9]?%" "finds the person in the photo" 60; heard "paint: plan after .*Above the clouds" "draws the place behind him" 60; sleep 1; shot 89-drawn; heard "paint: done" "and paints both" 100; sleep 1; shot 90-heaven; adb shell input keyevent BACK; adb shell input keyevent BACK
echo "--- the TV, without internet and without an app"
python3 -c "
import http.server as h
class R(h.BaseHTTPRequestHandler):
    def go(s): print('TV', s.path, flush=True); s.send_response(200); s.send_header('Content-Length','0'); s.end_headers()
    do_GET=do_POST=go
    def log_message(s,*a): pass
h.ThreadingHTTPServer(('0.0.0.0',8060),R).serve_forever()" > $O/tv.txt & R=$!
tvgot() { for i in $(seq 15); do [ "$(grep -c "$1" $O/tv.txt)" = $2 ] && break; sleep 1; done; [ "$(grep -c "$1" $O/tv.txt)" = $2 ]; ok $? "$3"; }
fresh; N=$(count); speak tvup; heard "tv: found .*Roku" "finds the TV in the home" 40; heard "tv says: Volume up, 3 times" "turns it up"; tvgot keypress/VolumeUp 3 "the TV gets louder three times"; sleep 1; shot 84-tv
clear; speak tvapp; heard "tv says: Opening Netflix" "opens an app on the TV"; tvgot launch/12 1 "the TV gets it"; clear; speak tvoff; heard "tv says: Power" "turns it off"; tvgot keypress/Power 1 "the TV gets it too"; never "SAYS" "nothing is said aloud for that"; [ $(count) = $N ]; ok $? "without Claude"
echo "--- documents, on the phone itself"
pip install -q reportlab pypdf python-docx pypdfium2 >/dev/null 2>&1; mkdir -p /tmp/d; python3 test/docs.py make /tmp/d; touch -d '-90 sec' /tmp/d/second.pdf; adb shell appops set $P MANAGE_EXTERNAL_STORAGE allow
for f in second.pdf lease.pdf; do adb push /tmp/d/$f /sdcard/Download/$f >/dev/null; sleep 2; adb shell content call --uri content://media --method scan_volume --arg external_primary >/dev/null; done; sleep 2
got() { rm -f "/tmp/d/$1"; adb pull "/sdcard/Download/Halo/Documents/$1" "/tmp/d/$1" >/dev/null; }
fresh; N=$(count); speak merge; heard "device: doc: I merged 2 documents into one PDF with 3 pages" "merges two PDFs by voice" 40; sleep 1; shot 85-merged; [ $(count) = $N ]; ok $? "without Claude"; got "second merged.pdf"; python3 test/docs.py merged "/tmp/d/second merged.pdf"; ok $? "the merged PDF has all pages in order"
sleep 5; fresh; speak lease; heard "doc: read" "reads the lease" 60; heard "doc: replace .*I changed 1 place" "changes the date in it" 60; heard "doc: hide .*blacked out" "blacks out the phone number" 60; heard "done: The lease now starts" "says so" 60; tvgot keypress/VolumeUp 5 "and Claude can use the TV too"
got "lease edited.pdf"; python3 test/docs.py edited "/tmp/d/lease edited.pdf"; ok $? "only the date is different"; got "lease edited edited.pdf"; python3 test/docs.py hidden "/tmp/d/lease edited edited.pdf" $O/86-hidden.png; ok $? "the phone number is really gone"
kill $R
echo "--- a film through Halo TV"
fresh; clear; adb install -r fake/build/outputs/apk/tv/debug/fake-tv-debug.apk >/dev/null; speak matrix; heard "HALO TV ASKED [Tt]he [Mm]atrix 0 0" "asks Halo TV on the Fire TV for a film" 40; heard "tv says: Playing The Matrix .1999. on Halo TV" "and hears back that it plays" 20; sleep 1; shot 88-halotv; adb shell am force-stop com.halo.tv; adb shell input keyevent HOME; sleep 2
echo "--- Halo TV gone, then inside another app"
adb uninstall com.halo.tv >/dev/null; fresh; clear; speak matrix; heard "tv says: I looked on .* did not see Halo TV" "looks on the TV and says it plainly" 60; heard "glance: That did not work" "no card, only a glance"; sleep 1; shot 89-glance; never "at Close @" "nothing to close"; sleep 14; speak down; heard "quick: down" "still listens after a failure, without the name"
adb install -r fake/build/outputs/apk/halo/debug/fake-halo-debug.apk >/dev/null; fresh; clear; speak matrix; heard "HALO APP ASKED [Tt]he [Mm]atrix 0 0" "finds Halo TV under its other name" 60; heard "tv says: Playing The Matrix .1999. on Halo TV" "and it plays there" 20; adb shell am force-stop com.haloapps.halo; adb shell input keyevent HOME; sleep 2
echo "--- Halo TV that cannot be asked: looks at the TV and presses its buttons"
adb uninstall com.haloapps.halo >/dev/null; adb install -r fake/build/outputs/apk/duet/debug/fake-duet-debug.apk >/dev/null; fresh; clear; speak matrix; heard "title: the matrix sounds like The Matrix" "makes sure of the title" 30; heard "task: On the Fire TV: play" "goes on by looking at the TV" 90; heard "tv eyes: [0-9]+ kB" "sees what the TV shows" 40; heard "DUET TYPED [Tt]he [Mm]atrix" "types the title there" 60; heard "tv eyes: keys down ok" "presses the buttons" 40; heard "done: Playing [Tt]he [Mm]atrix" "until it plays" 40; tail -1 $O/requests.jsonl | grep -q 'is PLAYING on'; ok $? "and it knows that it plays"; adb shell am force-stop com.haloapps.duet; adb uninstall com.haloapps.duet >/dev/null; adb shell input keyevent HOME; sleep 2
echo "--- the screen goes dark, no lock"
sleep 3; adb shell input keyevent HOME; sleep 10; clear; adb shell input keyevent 223; sleep 3; speak l3; heard "device: time" "hears with the screen off"; speak open; heard "asks to unlock" "wakes the phone for an app"; heard "quick: open" "and opens it" 30
pin() { adb shell input text 1234; adb shell input keyevent 66; }
echo "--- locked with a PIN"
adb shell locksettings set-pin 1234; adb shell input keyevent HOME; sleep 8; clear; adb shell input keyevent 223; sleep 3; speak math; heard "device: math" "sums while locked"; sleep 2; speak ask; heard "done: Isaac Newton was" "questions while locked" 40; sleep 5; clear; speak open; heard "asks to unlock" "asks to unlock for an app"; sleep 7; never "quick:" "does nothing in apps while locked"; shot 66-locked; pin; heard "quick: open messages test: Opened" "goes on after unlocking" 30; sleep 2; shot 67-unlocked
sleep 6; clear; adb shell input keyevent 223; sleep 3; speak note; heard "asks to unlock" "a task waits for the unlock" 40; sleep 7; shot 68-locked; pin; heard "asks: Send this to Sam" "and goes on after it" 60; speak no; heard "ended: Okay" "ends"; adb shell locksettings clear --old 1234; adb shell input keyevent 224; adb shell wm dismiss-keyguard; pin; sleep 2; adb shell input keyevent HOME
echo "--- only my voice"
fresh; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 3; press "Safety and settings"; sleep 2; shot 58-settings; press "Teach Halo your voice"; heard "lesson: starts" "the voice lesson starts"; sleep 2; shot 70-lesson; for i in 1 2 3 4 5 6; do speak l$i; sleep 7; done; heard "lesson: done" "learns the voice"; sleep 1; shot 71-learned; adb shell input keyevent BACK; sleep 2; shot 72-settings
press "Halo's voice"; sleep 4; shot 73-voices; adb shell input keyevent BACK; sleep 1; press "Alarms and reminders"; sleep 2; shot 74-later; adb shell input keyevent BACK; sleep 1
fresh; speak other; heard "Not your voice" "someone else says Halo: nothing"; never "quick:" "and nothing opens"; speak open; heard "quick: open" "my voice works"; speak otherdown; sleep 7; heard "Not your voice .*|No .Halo." "someone else goes on: nothing"; never "quick: down" "and nothing scrolls"; speak down; heard "quick: down" "I go on"
adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 3; press "Safety and settings"; sleep 1; adb shell input swipe 540 1900 540 300 300; sleep 2; press "What Halo heard"; sleep 2; shot 75-heard; adb shell input keyevent BACK; sleep 1
adb shell am broadcast -n test.msg/test.fake.Say -a test.SAY --ez music true >/dev/null; sleep 2; adb shell input swipe 540 1900 540 300 300; sleep 2; clear; press "Test hearing with music"; sleep 10; shot 76-test; speak l3; sleep 8; heard "check: done" "the hearing test ends" 70; sleep 1; shot 77-tested; adb shell am broadcast -n test.msg/test.fake.Say -a test.SAY --ez music false >/dev/null; adb shell input keyevent BACK; sleep 1; adb shell input keyevent BACK; sleep 1
echo "--- another wake-up phrase"
fresh; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 3; press "Safety and settings"; sleep 2; press "Wake-up phrase"; sleep 2; shot 78-phrase; clear; press "Optimus"; heard "phrase: listens" "takes a new wake-up phrase"; sleep 2; shot 79-say; for i in 1 2 3; do speak opttime; sleep 5; done; heard "phrase: done" "learns how it sounds" 30; sleep 1; shot 80-learned; press "Done"; sleep 1; adb shell input keyevent BACK; sleep 1; adb shell input keyevent BACK; sleep 1; shot 81-home
fresh; clear; speak opttime; heard "device: time" "answers to the new phrase"; fresh; clear; speak l3; heard "Halo, what time is it.*-> No" "and no longer to Halo"; never "device: time" "nothing happens then"
fresh; clear; speak optname; heard "wake: Captain" "changes it by voice"; fresh; clear; speak captime; heard "device: time" "answers to that one"
fresh; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 3; press "Safety and settings"; sleep 2; press "Wake-up phrase"; sleep 2; clear; press "Halo"; heard "phrase: Halo" "back to Halo"; press "Skip"; sleep 1; adb shell input keyevent BACK; sleep 1; adb shell input keyevent BACK
echo "--- the ring still works, with Android's own speech recognition"
fresh; task "text Sam from the ring"; heard "asks: Send this to Sam" "a task from the ring" 60; press "Don't send"; heard "ended: Okay" "ends"; press Close
echo "--- off"
fresh; speak off; heard "hands-free off" "turns off by voice"; heard "ear: off" "and lets go of the microphone"; clear; speak open; sleep 6; never "quick:" "off is off"
logs > $O/log.txt; adb logcat -d -s AndroidRuntime DEBUG > $O/crash.txt; ! grep -q "$P" $O/crash.txt; ok $? "no crash"
grep -oE "quick: .*ms|step [0-9]+ after [0-9]+ ms" $L
kill $S; pkill -f /tmp/host/helper.py; adb reverse --remove-all
