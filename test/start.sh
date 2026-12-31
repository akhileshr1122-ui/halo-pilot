# Installs everything, starts the helper and goes through setup. Used by run.sh and hands.sh.
python3 test/claude.py $O/requests.jsonl > $O/claude.txt 2>&1 & S=$!
follow; trap "kill $S $LC; pkill -f /tmp/host/helper.py" EXIT
adb logcat -G 8M; sleep 1
adb install -r fake/build/outputs/apk/msg/debug/fake-msg-debug.apk; adb install -r fake/build/outputs/apk/bank/debug/fake-bank-debug.apk
adb shell settings put secure tts_default_synth test.msg; adb shell pm grant test.msg android.permission.RECORD_AUDIO; adb shell appops set test.msg RECORD_AUDIO allow; adb shell settings put secure voice_recognition_service test.msg/test.fake.Ears; adb shell settings get secure voice_recognition_service
# The release build is for phones (arm64) and does not install here; its parts are checked instead.
if [ -f app/build/outputs/apk/pilot/release/app-pilot-release.apk ]; then unzip -l app/build/outputs/apk/pilot/release/app-pilot-release.apk > /tmp/apk.txt; [ "$(grep -cE "arm64-v8a/lib(onnxruntime|sherpa-onnx-jni).so|assets/ear/(encoder|decoder|joiner).onnx|assets/ear/tokens.txt|assets/helper.py" /tmp/apk.txt)" = 7 ]; ok $? "the release build has all its parts"; fi
adb install -r app/build/outputs/apk/pilot/debug/app-pilot-debug.apk; ok $? "the test build installs"
adb shell am start -W -n $P/.MainActivity; sleep 4; shot 01-setup
T=$(adb shell run-as $P cat shared_prefs/settings.xml | sed -n 's/.*name="token">\([^<]*\)<.*/\1/p'); [ -n "$T" ]; ok $? "the app makes its own key"
# The helper runs outside the emulator here; plan.sh runs it in the real Termux.
H=/tmp/host; rm -rf $H; mkdir -p $H/bin $H/ubuntu/.local/bin; cp app/src/main/assets/helper.py $H/; echo "$T" > $H/token
printf '#!/bin/bash\nwhile [ "$1" != -- ]; do shift; done; shift\nexport HOME=/tmp/host/ubuntu HALO_NO_TOOLS=1\nexec "$@"\n' > $H/bin/proot-distro
printf '#!/bin/bash\nexport ANTHROPIC_BASE_URL=http://127.0.0.1:8080 ANTHROPIC_API_KEY=test CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC=1\nexec '$CLAUDE' "$@"\n' > $H/ubuntu/.local/bin/claude
echo '{"hasCompletedOnboarding":true,"customApiKeyResponses":{"approved":["test"]}}' > $H/ubuntu/.claude.json; chmod +x $H/bin/* $H/ubuntu/.local/bin/claude
PATH=$H/bin:$PATH python3 $H/helper.py setup | tee $O/setup-host.txt; grep -q "^READY" $O/setup-host.txt; ok $? "the helper is ready"
adb reverse tcp:8378 tcp:8378
adb shell pm grant $P android.permission.RECORD_AUDIO; adb shell am force-stop $P; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 4; shot 02-setup-last
adb shell settings put secure enabled_accessibility_services $P/$P.PilotService; adb shell settings put secure accessibility_enabled 1; heard "halo.*: ready" "phone control turns on"
clear; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 5; shot 03-home
RING=$(where "Start talking"); [ -n "$RING" ]; ok $? "setup is over and the start screen shows"
logs | grep "no light"; never "no light" "the halo's light works"

