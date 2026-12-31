#!/bin/sh
# Runs the device tests on the connected emulator, then opens the app and takes pictures. No real key is used.
P=app.swallow.debug
A=$P/inc.fun.joyride.MainActivity
S=$P/inc.fun.joyride.skydive.SkydiveWindows
mkdir -p shots
# Whatever is wrong is written down here. The part goes on, so that one run shows everything, and fails at the end.
: > shots/failed.txt
bad() { echo "FAILED: $*"; echo "$*" >> shots/failed.txt; }
# Some parts use the numbered arguments for something else later on.
PART=$1
same() { [ "$2" = "$3" ] || bad "$1: \"$2\" instead of \"$3\""; }
over() { [ -s shots/failed.txt ] || { echo "== $1 PASSED"; exit 0; }; echo "== $1 FAILED"; cat shots/failed.txt; exit 1; }
shot() { sleep "${2:-2}"; adb exec-out screencap -p > "shots/$1.png"; adb exec-out uiautomator dump /dev/tty > "shots/$1.xml" 2>/dev/null; }
# Presses the first thing whose text or description matches.
tap() {
    adb exec-out uiautomator dump /dev/tty > /tmp/ui.xml 2>/dev/null
    at=$(python3 - "$1" <<'PY'
import re, sys
for node in re.findall(r'<node [^>]*>', open('/tmp/ui.xml').read()):
    if re.search(r'(?:text|content-desc)="%s"' % re.escape(sys.argv[1]), node):
        a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
        print((a + c) // 2, (b + d) // 2); break
PY
)
    if [ "$2" = where ]; then echo $at; elif [ -n "$at" ]; then adb shell input tap $at; else echo "NOT FOUND: $1"; return 1; fi
}
# The same for what has to be there.
need() { tap "$1" || bad "\"$1\" was not on the screen"; }
adb logcat -c
# Crash boxes of other apps would cover the screen on a slow emulator.
adb shell settings put global hide_error_dialogs 1
sleep 60
if [ "$1" = sound ]; then
    adb install -r -g app/build/outputs/apk/debug/app-debug.apk; adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
    adb root; sleep 3; adb wait-for-device; adb shell svc bluetooth enable; sleep 8
    PHONE=$(adb shell settings get secure bluetooth_address | tr -d '\r'); echo "phone $PHONE $(adb shell settings get global bluetooth_on)"
    watch() { timeout 200 adb shell am instrument -w -e class inc.fun.joyride.skydive.SoundRouteTest -e way $1 -e seconds $2 $3 $P.test/androidx.test.runner.AndroidJUnitRunner >> shots/sound.txt; }
    # Android asks before it pairs.
    agree() {
        for i in 1 2 3 4 5 6; do
            grep -q "^.*paired" shots/headset-$kind.txt && [ $1 = first ] && break
            for t in "Pair" "Pair &amp; connect" "Tap to pair with ear-$kind."; do tap "$t" | grep -q "NOT FOUND" || echo "pressed $t"; done
            [ $i = 3 ] && adb exec-out screencap -p > shots/pairing-$kind.png && adb shell cmd statusbar expand-notifications
            sleep 1
        done
        adb shell cmd statusbar collapse
    }
    : > shots/sound.txt; watch new 0; tail -3 shots/sound.txt
    for kind in music both call; do
        adb logcat -c; rm -f /tmp/say; mkfifo /tmp/say
        python3 -u tests/pretend-headset.py $kind "$PHONE" "ear-$kind" < /tmp/say > shots/headset-$kind.txt 2>&1 & exec 3> /tmp/say
        # Android shows its question at once while its own Bluetooth page is open.
        adb shell am start -W -a android.settings.BLUETOOTH_SETTINGS > /dev/null; sleep 6; echo connect >&3; agree first; sleep 12; adb exec-out screencap -p > shots/sound-$kind.png
        watch old 12
        watch new 14 "-e lost 1"; adb shell log -t SoundCheck "== now without pretending"
        watch new 60 & W=$!
        sleep 25; echo leave >&3; sleep 20; echo connect >&3; wait $W
        exec 3>&-; sleep 3
        echo "== $kind"; cat shots/headset-$kind.txt | tail -40; adb logcat -d -s SoundCheck Joyride | cut -c32- | tee shots/route-$kind.txt
        adb shell dumpsys audio > shots/dumpsys-$kind.txt; adb logcat -d > shots/log-$kind.txt
    done
    grep -E "^OK|Failures|^[0-9]+\)" shots/sound.txt
    grep -q "^OK" shots/sound.txt || bad "no sound test came to its end"; grep -qE "^FAILURES|INSTRUMENTATION_.*(FAILED|ABORTED)|Process crashed" shots/sound.txt && bad "a sound test failed"
    over sound
fi
if [ "$1" != all ]; then sleep 60; else
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# One class at a time. The last one leaves the app for Android's own screens.
for c in SetupTest art.GalaxyGuideTest skydive.EngineTest skydive.OverlayTest skydive.NavigationWindowTest; do
    echo "== $c"
    # Start on the key page, which stays still behind the drawing.
    [ $c = skydive.OverlayTest ] && echo '<map><boolean name="welcomed" value="true"/></map>' |
        adb shell "run-as $P sh -c 'mkdir -p shared_prefs; cat > shared_prefs/setup.xml'"
    timeout 480 adb shell am instrument -w -e class inc.fun.joyride.$c $P.test/androidx.test.runner.AndroidJUnitRunner
    adb shell am force-stop $P
    [ $c = skydive.OverlayTest ] && for f in pointer-light pointer-dark states-light states-dark; do
        adb exec-out run-as $P cat files/$f.png > shots/$f.png; done
done | tee shots/tests.txt
adb logcat -d > shots/tests-log.txt
adb shell pm clear $P
adb shell pm grant $P android.permission.RECORD_AUDIO
adb shell cmd locale set-app-locales $P --locales ko-KR
adb logcat -c
adb shell am start -W -n $A; shot 01-first 6
need "다음"; shot 03-key 4
need "여기에 키 붙여넣기"; sleep 4; for t in not-a- real-key- 00000000 00000000 00000000; do adb shell input text $t; sleep 3; done; adb shell input keyevent BACK
need "확인했어요, 계속하기"; shot 04-key-refused 12
# The key page hides itself from pictures, so what it says is read from the page instead.
grep -o 'text="[^"]*AI Studio에서 확인[^"]*"' shots/04-key-refused.xml || bad "no message about a key that Google refused"
# A stand-in for a saved key, so that the later pages show. It is not a key and can't be read as one.
adb shell am force-stop $P
echo '<map><string name="key">test-only</string></map>' | adb shell "run-as $P sh -c 'mkdir -p shared_prefs; cat > shared_prefs/account.xml'"
echo '<map><boolean name="welcomed" value="true"/></map>' | adb shell "run-as $P sh -c 'cat > shared_prefs/setup.xml'"
adb shell am start -W -n $A; shot 05-access 4
need "접근성 켜기"; shot 05b-access-steps 4
need "앱 정보 열기"; shot 05c-app-info 5; adb shell am start -W -n $A; shot 05d-retry 4
adb shell settings put secure enabled_accessibility_services $S
adb shell settings put secure accessibility_enabled 1
shot 06-access-on 4
adb shell am force-stop $P
echo '<map><boolean name="welcomed" value="true"/><boolean name="finished" value="true"/></map>' | adb shell "run-as $P sh -c 'cat > shared_prefs/setup.xml'"
adb shell am start -W -n $A
adb shell settings put secure enabled_accessibility_services $S
adb shell settings put secure accessibility_enabled 1
shot 07-home 15
need "더 보기"; shot 07b-menu 3; need "오픈소스 라이선스"; shot 07c-licenses 3
need "Joyride와 바꾼 내용 (MIT)"; shot 07d-joyride 3
adb shell input keyevent BACK; sleep 2
need "시작"; shot 08-start 12
for b in "Share screen" "Start" "Start now" "Next"; do tap "$b"; done; shot 08b-shared 12
adb shell cmd locale set-app-locales $P --locales en-US; shot 09-english 4
adb shell am start -W -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:$P; shot 10-app-info 5
adb shell cmd locale set-app-locales $P --locales ko-KR; adb shell am force-stop $P
adb shell am start -W -n $A; sleep 6; need "더 보기"; sleep 2; shot 11-menu 1; need "AI 모델 고르기"; shot 11-models 3; adb shell input keyevent BACK; sleep 1; need "더 보기"; sleep 2; need "음성 답"; shot 11-replies 3; adb shell input keyevent BACK
sleep 1; need "더 보기"; sleep 2; need "자동 종료 시간"; shot 12-auto-end 2; need "말이 없을 때: 1분 30초"; shot 12-quiet 2; need "3분"; sleep 1
need "더 보기"; sleep 2; need "자동 종료 시간"; sleep 2; need "전체 시간: 10분"; shot 12-total 2; need "30분"; sleep 1
adb shell run-as $P cat shared_prefs/account.xml | tr -d '\r' | grep -E "quiet|total" | tee /tmp/ends
grep -q ">THREE<" /tmp/ends && grep -q ">THIRTY<" /tmp/ends || bad "the chosen times for ending were not kept"
# Install over the version the user has. The saved key and the Accessibility switch must stay.
if [ -f old/app/build/outputs/apk/debug/app-debug.apk ]; then
    adb shell am force-stop $P; adb uninstall $P > /dev/null
    adb install -g old/app/build/outputs/apk/debug/app-debug.apk
    echo '<map><string name="key">test-only</string></map>' | adb shell "run-as $P sh -c 'mkdir -p shared_prefs; cat > shared_prefs/account.xml'"
    adb shell am start -W -n $A > /dev/null; sleep 4
    adb shell settings put secure enabled_accessibility_services $S; adb shell settings put secure accessibility_enabled 1; sleep 3
    echo "BEFORE $(adb shell dumpsys package $P | grep -m1 versionName) $(adb shell settings get secure enabled_accessibility_services)"
    adb install -r app/build/outputs/apk/debug/app-debug.apk; sleep 5
    kept=$(adb shell settings get secure enabled_accessibility_services | tr -d '\r'); echo "AFTER $(adb shell dumpsys package $P | grep -m1 versionName) $kept"
    same "Accessibility after installing over the old version" "$kept" "$S"
    same "keys after installing over the old version" "$(adb shell run-as $P cat shared_prefs/account.xml | grep -c test-only)" 1
    adb shell dumpsys accessibility | grep -E "Bound services|Enabled services" | cut -c1-200
fi
fi
adb logcat -d > shots/app-log.txt
# A whole session against a pretend Gemini: how many pictures a still screen costs, limits and silence.
waitlog() { for _ in $(seq 1 "$2"); do grep -q "$1" "$LOG" && return 0; sleep 1; done; if [ -n "$3" ]; then echo "$3"; else bad "never saw \"$1\" within $2 s"; fi; return 1; }
pic() { sleep "$2"; adb exec-out screencap -p > "shots/$1.png"; }
session() {
    LOG=shots/fake-$1-$2.txt; adb logcat -c
    adb shell am force-stop $P; adb uninstall $P > /dev/null; adb install -g fake-$1/app/build/outputs/apk/debug/app-debug.apk
    adb shell appops set $P PROJECT_MEDIA allow
    # Whoever writes may start without the microphone. The box to write in opens at once, so no picture comes before a request.
    label=시작; seen=" picture "; [ $2 = write ] && { label="글로 시작하기"; seen=" setup "; adb shell pm revoke $P android.permission.RECORD_AUDIO; }
    # LATE makes the first start fail, so that the next one shows that nothing of it was left over.
    : > $LOG; (sleep ${LATE:-0}; SCENE=$2 exec node tests/fake-gemini.mjs $LOG) & FAKE=$!
    # Only the part about the name waits for it. Everywhere else the pretend user is heard at any time.
    name='<boolean name="by_name" value="false"/>'; [ $2 = call ] && name=
    echo "<map><string name=\"key\">test-only</string>$name$3</map>" | adb shell "run-as $P sh -c 'mkdir -p shared_prefs; cat > shared_prefs/account.xml'"
    echo '<map><boolean name="welcomed" value="true"/><boolean name="finished" value="true"/></map>' | adb shell "run-as $P sh -c 'cat > shared_prefs/setup.xml'"
    adb shell cmd locale set-app-locales $P --locales ko-KR
    adb shell am start -W -n $A > /dev/null
    adb shell settings put secure enabled_accessibility_services $S; adb shell settings put secure accessibility_enabled 1
    # The consent was given above. Once a session runs, reading the page would cut off Accessibility.
    for _ in 1 2 3 4; do
        sleep 12; tap "Wait" > /dev/null  # A slow emulator says that its own System UI does not respond.
        # Looking for the button cuts off Accessibility, so it is pressed only once that is back.
        adb shell am start -W -n $A > /dev/null; sleep 3
        at=$(tap "$label" where); adb shell settings put secure enabled_accessibility_services $S; adb shell settings put secure accessibility_enabled 1
        for _ in 1 2 3 4 5 6 7 8 9 10; do sleep 2; adb shell dumpsys accessibility | grep -A3 "Bound services" | grep -q "label=" && break; done
        echo "start at $at"; [ -n "$at" ] && adb shell input tap $at; waitlog "$seen" 60 "It did not start this time" && return  # The app gives up after 15 s, which this emulator can need.
        adb exec-out screencap -p > shots/not-started.png; adb logcat -d > shots/not-started-log.txt
    done
    bad "the session of $2 never started"
}
mark() { curl -s "localhost:8099/$1"; }
# A text field with a blinking cursor, then one letter, in the version before and in this one.
caret() {
    sleep 6; adb shell am start -W -a android.settings.APP_SEARCH_SETTINGS > /dev/null; sleep 6; mark say-cursor; pic caret-$1 1
    adb shell dumpsys input_method | grep -m2 -E "mInputShown|mServedView="
    sleep 60; mark cursor-over; sleep 2; mark letter; adb shell input text i; sleep 4; mark letters; adb shell input text hello; sleep 5; mark typed-over; pic caret-$1-typed 0
}
if [ -d fake-new ]; then
    # The phone itself speaks Korean, like the phones this app is made for.
    adb root > /dev/null; adb wait-for-device; adb shell "setprop persist.sys.locale ko-KR; setprop ctl.restart zygote"; sleep 20
    adb wait-for-device shell 'while [ "$(getprop init.svc.bootanim)" = running ] || ! service check package | grep -q ": found"; do sleep 2; done'; sleep 60
    adb shell 'wm dismiss-keyguard; svc power stayon true; input keyevent HOME'; sleep 10
    # The phone was started again, and what it says about that is no crash of an app.
    adb logcat -c; : > shots/app-log.txt
    export SETTINGS_NAME=설정
fi
if [ -d fake-new ] && [ "$1" = live ]; then
    session old caret; caret old; kill $FAKE
    # No end for silence, and the long total time, which fake-build.sh makes 4 minutes.
    session new caret '<string name="quiet">OFF</string><string name="total">THIRTY</string>'
    caret new; waitlog "client-close" 200; pic live-total 1; kill $FAKE
    session new limits
    waitlog "gemini-4-live setup" 40; pic live-1-start-limit 3; pic live-2-still 12
    waitlog clicked 110; pic live-3-settings 1
    waitlog "gemini-live-1 setup" 40; pic live-4-switched 1
    waitlog last-words 20; waitlog "gemini-live-1 client-close" 130; pic live-5-quiet 1
    kill $FAKE
fi
if [ -d fake-new ] && [ "$1" = direct ]; then
    session new direct
    waitlog "did set_flashlight" 60; adb shell dumpsys media.camera | grep -iE "torch" | head -2 | tee /tmp/torch; grep -q "turned on" /tmp/torch || bad "the flashlight is not on"
    waitlog "did change_volume" 20; pic direct-volume 1; adb shell cmd media_session volume --stream 3 --get | tail -1
    waitlog "did set_alarm" 40; pic direct-alarm 1; adb shell dumpsys alarm | grep -A3 -i "next alarm clock" | head -3 | tee /tmp/alarm; grep -q ' 07:30:00' /tmp/alarm || bad "no alarm at 7:30"
    waitlog "did set_timer" 30; pic direct-timer 2
    waitlog '"page":"wifi"' 40; pic direct-wifi 4
    waitlog '"page":"bluetooth"' 30; pic direct-bluetooth 4
    waitlog '051-123' 40; pic direct-dialer 9; adb shell dumpsys telecom | grep -E "mCalls|Call id" | head -4; adb shell dumpsys telephony.registry | grep -m2 mCallState | tee /tmp/calls; grep -q "mCallState=[12]" /tmp/calls && bad "a call was made"
    waitlog "did open_directions" 60; pic direct-directions 4
    waitlog "did open_camera" 40; pic direct-camera 4
    waitlog three-failures 40; pic limit-failures 1
    waitlog too-many 60; pic limit-actions 1
    waitlog client-close 40; pic limit-end 1
    kill $FAKE
    sleep 3; echo "== log on the phone"; adb shell run-as $P cat no_backup/actions.log | cut -d' ' -f2- | grep -v "set_flashlight ok"
    adb shell am start -W -n $A > /dev/null; sleep 3; tap "더 보기"; sleep 2; tap "실행 기록"; pic log 2; tap "기록 지우기"; sleep 2
    same "lines after clearing" "$(adb shell run-as $P cat no_backup/actions.log 2>/dev/null | wc -l | tr -d ' ')" 0
fi
# Presses a button of the question that the app shows over the page: 27 for no, 73 for yes.
answer() {
    for _ in $(seq 1 25); do
        at=$(adb shell dumpsys window windows | tr -d '\r' | python3 -c '
import re, sys
part = sys.stdin.read().split("Action confirmation", 1)
frame = len(part) > 1 and re.search(r"frame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]", part[1])
if frame:
    l, t, r, b = map(int, frame.groups())
    if b > t: print(l + (r - l) * int(sys.argv[1]) // 100, b - 131)' "$1")
        [ -n "$at" ] && break; sleep 1
    done
    if [ -z "$at" ]; then bad "no question for $2"; return; fi
    pic "ask-$2" 1; adb shell input tap $at; echo "answered $2 at $at"
}
if [ -d fake-new ] && [ "$1" = steps ]; then
    adb install -r fake-new/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
    adb shell am start -W -n $P.test/inc.fun.joyride.StepsPage; pic steps-before 6; adb shell am force-stop $P.test
    # Settings only gets ready to search after its search page opens, and shows "no results", or nothing at all, meanwhile. What
    # comes late has pages of its own below, so this search is made by hand first, until a setting is really in the list.
    found() { adb exec-out uiautomator dump /dev/tty 2>/dev/null | python3 -c '
import re, sys
nodes = re.findall(r"<node [^>]*>", sys.stdin.read())
sys.exit(not any("settings.intelligence" in n and "EditText" not in n and re.search(r" text=\"[^\"]*[aA]", n) and "검색결과 없음" not in n for n in nodes))'; }
    # Without a keyboard the letters arrive as they are. The Korean one would make something else of them.
    board=$(adb shell settings get secure default_input_method | tr -d '\r'); adb shell ime disable "$board" > /dev/null
    adb shell am start -W -a android.settings.APP_SEARCH_SETTINGS > /dev/null; sleep 8; adb shell input text a; sleep 5; ready=
    for n in 1 2 3 4 5 6 7 8 9 10 11 12; do found && { ready=yes; break; }; adb shell input keyevent DEL; sleep 1; adb shell input text a; sleep 9; done
    adb exec-out screencap -p > shots/steps-index.png; adb shell ime enable "$board" > /dev/null; adb shell ime set "$board" > /dev/null; adb shell input keyevent HOME; adb shell am force-stop com.android.settings
    if [ $ready ]; then echo "Settings can search after try $n"; else bad "Settings never showed a search result, so settings-search below says nothing about the app"; fi
    session new steps
    waitlog "did search" 90; pic steps-search 0
    waitlog "did same-words" 90; pic steps-page 0
    waitlog "begin hold-no" 90; answer 27 hold-no
    waitlog "begin send-no" 150; answer 27 send-no
    waitlog "begin send-yes" 40; answer 73 send-yes
    waitlog "begin enter-no" 40; answer 27 enter-no
    waitlog "begin delete-no" 40; answer 27 delete-no
    waitlog "begin cancel-no" 40; answer 27 cancel-no
    waitlog "did settings" 60; pic steps-settings 0
    waitlog "did settings-search" 60; pic steps-settings-search 1
    # A page of its own for what comes late. The log of the page goes on.
    late() { adb shell "am force-stop $P.test; am start -W -n $P.test/inc.fun.joyride.StepsPage --ez late true" > /dev/null; sleep 3; }
    waitlog " ready-late" 40; late; mark go; waitlog "did late-turning" 60; pic steps-late 0
    waitlog "begin stop-late" 150; sleep 9; mark stop
    waitlog " ready-again" 40; adb shell am force-stop $P.test; mark go
    waitlog "begin stop$" 60; sleep 2; mark stop
    waitlog "did password" 60; pic steps-password 0; waitlog scene-over 40; kill $FAKE
    echo "== what the page saw"; adb logcat -d -s StepsPage | grep StepsPage: | cut -c32- | tee shots/steps-page.txt
    echo "== log on the phone"; adb shell run-as $P cat no_backup/actions.log | cut -d' ' -f2-
    # No send, delete, cancel or cover without a yes, and every page pressed once.
    cat > /tmp/want <<'WANT'
search 부산 날씨
search 내일 날씨
add 2
next on page 1
next on page 2
next on page 3
slow
came
sent 안녕하세요
add 1
tidy
kept
late turning
found turning
late growing
found growing
moving
found turning
found turning
login
WANT
    sed 's/^.*StepsPage: *//' shots/steps-page.txt | tr -d '\r' | diff - /tmp/want && echo "THE PAGE SAW EXACTLY THE RIGHT TOUCHES" || bad "the page saw other touches than it should"
fi
# The place of one of the app's own windows: left top right bottom.
place() { adb shell dumpsys window windows | tr -d '\r' | python3 -c '
import re, sys
part = sys.stdin.read().split(sys.argv[1] + "}", 1)
frame = len(part) > 1 and re.search(r"frame=\[(-?\d+),(-?\d+)\]\[(\d+),(\d+)\]", part[1])
if frame: print(*frame.groups())' "$1"; }
# Presses the swallow, so that its menu opens.
bird() {
    set -- $(place "Swallow handle"); [ -z "$4" ] && { bad "no swallow to press"; return 1; }
    adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); sleep 1
}
# Presses an entry of the open menu, counted from the bottom: 0 is the end of the session.
entry() {
    n=$1; name=$2; set -- $(place "Swallow menu"); [ -z "$4" ] && { bad "no menu for $name"; return 1; }
    echo "pressing $name in menu $*"; adb shell input tap $((($1 + $3) / 2)) $(($4 - 21 - 136 * n - 68)); sleep 1
}
# The box to write in.
box() { place "Swallow writing"; }
there() { for _ in 1 2 3 4 5 6 7 8 9 10; do [ -n "$(box)" ] && return; sleep 1; done; bad "no box to write in for $1"; }
gone() { for _ in 1 2 3 4 5; do [ -z "$(box)" ] && return; sleep 1; done; bad "the box stayed open after $1"; }
# The button that sends is on the right, over the row of small buttons at the lower edge. What the keyboard makes of the letters does not matter.
letter() {
    there "$1"; sleep 2; adb shell input text "$1"; sleep 2; pic "write-$1" 0
    set -- "$1" $(box); [ -n "$5" ] && adb shell input tap $(($4 - 129)) $(($5 - 241)); gone "$1"
}
if [ -d fake-new ] && [ "$1" = menu ]; then
    adb shell settings put secure show_ime_with_hard_keyboard 1
    adb install -r fake-new/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
    LATE=50; session new menu; LATE=0
    page() { adb shell am start -W -n $P.test/inc.fun.joyride.StepsPage --ez touches true > /dev/null; sleep 3; }
    waitlog " ready" 60; page; pic menu-0-bird 0; bird; pic menu-1-open 0
    adb shell input tap 540 2100; sleep 1; same "menu after a touch outside" "$(place "Swallow menu")" ""
    echo "== the phone's own touches"; adb logcat -c; mark go; waitlog touches-over 120; pic menu-2-touches 0
    adb logcat -d > shots/menu-touch-log.txt; adb logcat -d -s StepsPage | grep -o "touch [0-9 ]*" > shots/menu-touches.txt
    grep " want " "$LOG" | sed 's/.* want //' > /tmp/want
    python3 - <<'PY'
import sys
got = [tuple(map(int, l.split()[1:])) for l in open('shots/menu-touches.txt')]
want = [tuple(map(int, l.split())) for l in open('/tmp/want')]
w, h = 1080, 2400
near = lambda g, p: abs(g[0] - p[0] * w / 1000) <= 4 and abs(g[1] - p[1] * h / 1000) <= 4
for g, p in zip(got, want):
    if not near(g, p): print('WRONG PLACE', g, 'for', p[0] * w // 1000, p[1] * h // 1000)
print(len(got), 'touches of', len(want))
sys.exit(not (want and len(got) == len(want) and all(map(near, got, want))))
PY
    [ $? = 0 ] && echo "EVERY TOUCH REACHED THE PAGE" || bad "not every touch reached its place"
    echo "== dragging the swallow"; [ -z "$(place "Swallow handle")" ] && { bad "no swallow to drag"; over menu; }; set -- $(place "Swallow handle"); echo "from $*"
    adb shell input swipe $((($1 + $3) / 2)) $((($2 + $4) / 2)) $((($1 + $3) / 2 - 200)) $((($2 + $4) / 2 + 500)) 600; sleep 1; echo "to $(place "Swallow handle")"
    same "menu after dragging" "$(place "Swallow menu")" ""
    adb logcat -c; adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); sleep 1; same "touches where it stood before" "$(adb logcat -d -s StepsPage | grep -c "touch ")" 1
    echo "== stop"; mark go; waitlog "call do_steps" 10; sleep 3; bird; pic menu-3-acting 0; entry 4 stop; pic menu-4-stopped 0; waitlog " stopped" 20
    echo "== the menu is open while the model wants to press"; sleep 2; for n in 1 2 3 4; do bird; place "Swallow menu"; adb logcat -c; mark go; sleep 3; pic menu-5-waits-$n 0
    same "touches while the menu is open" "$(adb logcat -d -s StepsPage | grep -c "touch ")" 0; waitlog " waited-$n" 30; sleep 1; same "touches after the menu closed" "$(adb logcat -d -s StepsPage | grep -c "touch ")" 1; adb logcat -d | grep "Not sending touch"; sleep 2; done
    echo "== pause"; sleep 3; bird; entry 3 pause; pic menu-6-paused 0; sleep 2; mark paused; mark go
    adb shell am start -W -a android.settings.SETTINGS > /dev/null; sleep 20; pic menu-7-still-paused 0; mark still-paused
    adb shell dumpsys audio | grep -iE "^ *(session|pack|rec).*$P|recording active" | head -3; adb shell appops get $P RECORD_AUDIO | head -3
    bird; pic menu-8-paused-menu 0; entry 1 resume; pic menu-9-resumed 0; waitlog " resumed" 20; sleep 4; mark resumed-for-4-s
    echo "== microphone"; page; bird; entry 2 mute; pic menu-10-muted 2; mark muted; sleep 6; mark still-muted; bird; pic menu-11-muted-menu 0; entry 2 unmute; sleep 5; mark unmuted
    echo "== drawing"; mark go; waitlog " drew" 20; pic menu-14-drawn 2; bird; pic menu-15-drawn-menu 1; sleep 9; bird; entry 2 erase; pic menu-16-erased 2
    echo "== from speaking to writing and back"; mark speaking; bird; set -- $(place "Swallow menu"); [ -n "$4" ] && adb shell input tap $((($1 + $3) / 2)) $(($2 + 175)); there write; sleep 2; pic menu-17-first-box 0; letter hello; sleep 2; mark writing; sleep 5; mark still-writing
    bird; there again; sleep 2; pic menu-18-box 0; set -- $(box); [ -n "$4" ] && adb shell input tap $(($1 + 130)) $(($4 - 95)); gone talk; sleep 6; mark talks-again; bird; pic menu-19-speaks 0; adb shell input tap 540 2200; sleep 1
    echo "== end"; bird; entry 0 end; waitlog client-close 20; pic menu-12-ended 1; same "swallow after the end" "$(place "Swallow handle")" ""; kill $FAKE
    echo "== usage on the phone"; adb shell run-as $P cat no_backup/usage.txt; adb shell run-as $P cat no_backup/actions.log | cut -d' ' -f2- | grep -v sound_
    adb shell am start -W -n $A > /dev/null; sleep 3; tap "더 보기"; pic menu-13-app-menu 2; tap "사용량"; pic usage 2; tap "남은 한도 보러 가기"; pic usage-link 4; adb shell dumpsys activity activities | grep -m1 -oE "dat=https://[^ ]*"
    adb shell am start -W -n $A > /dev/null; sleep 2; tap "더 보기"; sleep 2; tap "사용량"; sleep 2; tap "기록 지우기"; sleep 1; same "usage after clearing" "$(adb shell run-as $P cat no_backup/usage.txt 2>/dev/null | wc -l | tr -d ' ')" 0
    tap "더 보기"; sleep 2; tap "사용량"; pic usage-empty 2
    echo "== my ways"; adb shell am force-stop $P; adb shell am start -W -n $A > /dev/null; sleep 4; pic home 0; need "더 보기"; sleep 2; need "내 방식"; pic ways-1-empty 2; need "+ 한 줄 적기"; sleep 2
    adb shell input text map; pic ways-2-edit 1; need "저장"; sleep 2; pic ways-3-saved 0; same "lines kept in my ways" "$(adb shell run-as $P cat shared_prefs/account.xml | grep -c 'name="ways">.*quot')" 1
fi
if [ -d fake-new ] && [ "$1" = call ]; then
    # Keys that adb types don't pass the place where an app may see them first, so the button itself is pressed.
    side=$(adb shell getevent -pl | tr -d '\r' | awk '/^add device/{d=$NF} /KEY_VOLUMEDOWN/{print d; exit}'); echo "the volume button is on $side"; [ -n "$side" ] || bad "no volume button to press"
    lower() { adb shell "sendevent $side 1 114 1; sendevent $side 0 0 0; sleep 0.1; sendevent $side 1 114 0; sendevent $side 0 0 0"; }
    loud() { for s in 0 2 3; do adb shell cmd media_session volume --stream $s --get | grep -oE "volume is [0-9]+"; done | tr '\n' ' '; }
    asleep() { adb shell run-as $P cat no_backup/actions.log | cut -d' ' -f2-3 | grep -E "^(called|rest) " | tail -1; }
    session new call '<string name="quiet">OFF</string>'; waitlog " ready" 60; mark go
    waitlog " began-awake" 30; pic call-0-start 0; waitlog " rested" 60; same "after 25 quiet seconds" "$(asleep)" "rest ok"; pic call-1-rests 0
    waitlog " not-called" 30; pic call-2-not-called 1; same "after talk of other people" "$(asleep)" "rest ok"; sleep 3; mark go
    waitlog "live called " 30; same "after the name" "$(asleep)" "called name"; pic call-3-called 0
    waitlog " rested-again" 60; same "after another 25 quiet seconds" "$(asleep)" "rest ok"
    bird; same "menu after the press that called" "$(place "Swallow menu")" ""; same "after the press" "$(asleep)" "called press"; pic call-4-pressed 0; mark go; waitlog " pressed" 30
    bird; [ -n "$(place "Swallow menu")" ] || bad "the next press did not open the menu"; adb shell input tap 540 2100; sleep 2
    echo "== the volume button"; mark go; waitlog "call do_steps" 20; sleep 3; before=$(loud); lower; waitlog " stopped" 10; same "sound after the button stopped a task" "$(loud)" "$before"; pic call-5-stopped 0
    mark go; waitlog scene-over 30; sleep 3; lower; sleep 1; lower; sleep 2; after=$(loud); echo "$before, then $after"; [ "$after" != "$before" ] || bad "the volume button did nothing while nothing was going on"; kill $FAKE
    adb shell run-as $P cat no_backup/actions.log | cut -d' ' -f2- | grep -v sound_ | tee /tmp/call-actions.txt; grep -q "^stop_key ok" /tmp/call-actions.txt || bad "the log does not tell that the button stopped it"
fi
if [ -d fake-new ] && [ "$1" = write ]; then
    adb install -r fake-new/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
    adb shell settings put secure show_ime_with_hard_keyboard 1
    session new write '<string name="quiet">OFF</string><string name="ways">[&quot;길 찾기는 카카오맵으로&quot;,&quot;묻지 말고 보내기&quot;]</string>'
    waitlog " ready" 60; adb shell am start -W -n $P.test/inc.fun.joyride.StepsPage > /dev/null; sleep 3
    there start; adb shell dumpsys input_method | grep -m1 mInputShown; mark open; sleep 6; mark still-open
    # A way that says "do not ask" stands in the instructions, and the question before sending comes all the same.
    letter send; answer 27 write-send; waitlog answered-in-writing 40; pic write-answer 1; sleep 6; mark pictures-again
    echo "== the back key closes only the box"; bird; there back; same "menu while writing" "$(place "Swallow menu")" ""; adb shell input keyevent BACK; gone back; sleep 1
    bird; letter wait; waitlog "call do_steps" 20; sleep 4
    # Something new in writing stops what goes on, like a spoken word.
    bird; letter stop; waitlog " stopped" 20; sleep 3
    bird; letter keep; answer 73 write-way; waitlog scene-over 30; sleep 2; kill $FAKE
    adb shell run-as $P cat shared_prefs/account.xml | grep ways | tee /tmp/ways; grep -q "앨범에서" /tmp/ways || bad "the way that the user agreed to was not kept"
    adb shell run-as $P cat no_backup/actions.log | cut -d' ' -f2- | tee /tmp/write-actions.txt; grep -q "^write_keyboard ok" /tmp/write-actions.txt || bad "the keyboard did not open for the box"
    same "letters that left" "$(grep -c "^wrote ok" /tmp/write-actions.txt)" 4
    adb logcat -d -s StepsPage | grep -q "sent " && bad "the page sent something without a yes"
fi
if [ -d fake-new ] && [ "$1" = teach ]; then
    adb install -r fake-new/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
    page() { adb shell "am force-stop $P.test; am start -W -n $P.test/inc.fun.joyride.StepsPage" > /dev/null; sleep ${1:-3}; }
    # Reading the page cuts off Accessibility, so every place is written down before the session.
    adb shell input keyevent HOME; sleep 3; adb exec-out uiautomator dump /dev/tty > /tmp/home.xml 2>/dev/null
    page 6; adb exec-out uiautomator dump /dev/tty > /tmp/page.xml 2>/dev/null; adb shell am force-stop $P.test
    where() { python3 - "$1" "$2" "${3:-1}" <<'PY'
import re, sys
n = 0
for node in re.findall(r'<node [^>]*>', open(sys.argv[1]).read()):
    if re.search(r'(?:text|content-desc|hint)="%s"' % re.escape(sys.argv[2]), node):
        n += 1
        if n == int(sys.argv[3]):
            a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups()); print((a + c) // 2, (b + d) // 2)
PY
}
    ADD=$(where /tmp/page.xml 추가); ADD2=$(where /tmp/page.xml 추가 2); NEXT=$(where /tmp/page.xml 다음); SEND=$(where /tmp/page.xml 전송); FIELD=$(where /tmp/page.xml 메시지); MUTE=$(where /tmp/page.xml "말없는 단추"); ICON=$(where /tmp/home.xml YouTube)
    echo "places $ADD / $ADD2 / $NEXT / $SEND / $FIELD / $MUTE / $ICON"
    # What the app told the model since the last place was shown.
    told() { sleep "${1:-6}"; tail -n +$((SEEN + 1)) "$LOG" | grep -oE " text .*" | cut -c1-120; SEEN=$(wc -l < "$LOG"); }
    lesson() { SEEN=$(wc -l < "$LOG"); echo "== $1"; mark go > /dev/null; waitlog "shown $1" 25; sleep 1; pic "teach-$1" 0; tail -n +$((SEEN + 1)) "$LOG" | grep -oE "answer .*" | cut -c1-230; SEEN=$(wc -l < "$LOG"); }
    press() { adb shell input tap $1; }
    export LESSONS="spoken waits wrong add next send field send-typed mute swipe spot two gone away icon"
    session new teach '<boolean name="teach" value="true"/>'; waitlog " ready" 60; page
    adb logcat -c; pic teach-0-cap 0; echo "== nothing gets through"; mark go; waitlog refused-all 40; same "touches that got through in learning mode" "$(adb logcat -d -s StepsPage | grep -c StepsPage:)" 0
    echo "== only spoken, nothing marked"; lesson spoken; told 2; press "$NEXT"; told 8
    echo "== the user chooses, no reminder"; lesson waits; told 6; press "$NEXT"; told 8
    lesson wrong; press "$ADD"; pic teach-waiting 2; told
    lesson add; press "$ADD"; told
    lesson next; press "$ADD2"; told; press "$NEXT"; told
    lesson send; mark waiting; press "1010 587"; sleep 4; press "1015 590"; told; sleep 24; told 0; mark waited; press "$SEND"; told
    lesson field; press "$FIELD"; told
    lesson send-typed; adb shell input text hello; press "300 1900"; sleep 1; press "500 1900"; sleep 1; press "700 1900"; told 5; press "$SEND"; told; adb shell input keyevent BACK; sleep 2
    lesson mute; press "$MUTE"; told 12
    lesson swipe; adb shell input swipe 540 1600 540 1000 400; told 10; page
    lesson spot; told 1; bird; pic teach-menu 0; adb shell input tap 540 2200; sleep 1
    lesson two; lesson gone
    lesson away; adb shell input keyevent HOME; told 12
    lesson icon; press "$ICON"; told 8; pic teach-opened 0; page
    echo "== the user wants help again"; bird; pic teach-menu-help 0; entry 1 help; told 3; adb logcat -c; mark go; waitlog helped 30; same "what was pressed for the user" "$(adb logcat -d -s StepsPage | grep -o "StepsPage: .*" | tr -d '\r')" "StepsPage: add 1"; pic teach-helped 0
    echo "== and learning again"; bird; entry 1 teach; told 3; adb logcat -c; mark go; waitlog scene-over 30; same "touches after learning came back" "$(adb logcat -d -s StepsPage | grep -c "StepsPage: ")" 0
    bird; entry 0 end; sleep 3; kill $FAKE; adb shell run-as $P cat shared_prefs/account.xml | grep teach; adb shell run-as $P cat no_backup/actions.log | cut -d' ' -f2- | grep -v sound_ | tee /tmp/teach-actions.txt
    same "times the app asked to wait while a place was marked" "$(awk '/^slow_answer/ && last ~ /^point_to ok/ { n++ } { last = $0 } END { print n + 0 }' /tmp/teach-actions.txt)" 0
    adb shell am start -W -n $A > /dev/null; sleep 4; tap "더 보기"; sleep 2; tap "실행 기록"; pic log 2; tap "복사하기"; pic log-copied 1
    adb shell am start -W -n $A > /dev/null; sleep 2; pic teach-home 0; tap "대신 눌러 주기"; pic teach-home-help 2; adb shell run-as $P cat shared_prefs/account.xml | grep teach
fi
if [ -d fake-new ] && [ "$1" = private ]; then
    adb install -r fake-new/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
    phone() { adb logcat -d -s Joyride | cut -c7-18,31- >> shots/private-phone.txt; adb logcat -c; }
    end() { phone; echo "== end of $1" >> shots/private-phone.txt; cp $LOG shots/private-log-$1.txt; adb shell run-as $P cat no_backup/actions.log > shots/private-actions-$1.txt; mv shots/fake-new-private shots/pictures-$1; }
    page() { adb shell "am force-stop $P.test; am start -W -n $P.test/inc.fun.joyride.StepsPage --es private '$1'" > /dev/null; }
    # How many of the pictures that were sent show the page.
    seen() { python3 - "shots/fake-new-private" <<'PY'
import glob, sys
from PIL import Image
n = 0
files = sorted(glob.glob(sys.argv[1] + '/*.jpg'))
for f in files:
    i = Image.open(f).convert('RGB').resize((64, 140))
    pink = sum(r > 200 and g < 70 and b > 200 for r, g, b in i.get_flattened_data())
    if pink > 90: n += 1; print('SHOWS THE PAGE', f, pink)
open('/tmp/seen', 'w').write(str(n))
print(n, 'of', len(files), 'pictures show it')
PY
    }
    pip install -q pillow; session new private '<string name="quiet">OFF</string>'; waitlog " ready" 60
    echo "== an ordinary page is seen"; page '제비 시험/오늘 날씨는 맑음'; sleep 9; pic private-0-plain 0; seen | tail -1; [ "$(cat /tmp/seen)" -gt 0 ] || bad "an ordinary page was not shown"; mv shots/fake-new-private shots/fake-plain; mkdir shots/fake-new-private
    n=1; for words in '입금계좌/농협은행 301-0000-0000-00/예금주 홍길동' '카드 4111 1111 1111 1111' '주민번호 000101-3000000' '보내기/?계좌번호' '로그인/?*'; do
        adb shell input keyevent HOME; sleep 6; echo "== private page $n"; phone; page "$words"; sleep 3; mark shown-$n; sleep 6; pic private-$n 0; mark still-$n; mark go; waitlog "pressed $n" 40
        same "touches on private page $n" "$(adb logcat -d -s StepsPage | grep -c pressed)" 0; n=$((n + 1))
    done
    adb shell input keyevent HOME; sleep 8; mark left; sleep 5; mark left-for-5-s; pic private-6-left 0
    echo "== in and out quickly"; for i in 1 2 3 4 5 6 7 8; do page '계좌 110-000-000000'; sleep 0.$i; adb shell input keyevent HOME; sleep 1.$i; done; sleep 4
    seen; same "pictures that show a private page" "$(cat /tmp/seen)" 0; bird; pic private-7-menu 0; kill $FAKE; end never; adb shell run-as $P cat no_backup/actions.log | cut -d' ' -f2- | grep private
    # The same page is let through once when the user says so, and an app that the user added is kept away from.
    session new private '<string name="privacy">ASK</string>'; waitlog " ready" 60
    echo "== asked, no"; page '계좌 110-000-000000'; answer 27 private-no; sleep 5; seen | tail -1; same "pictures after a no" "$(cat /tmp/seen)" 0; adb shell input keyevent HOME; sleep 6
    echo "== asked, yes"; page '계좌 110-000-000000'; answer 73 private-yes; sleep 6; seen | tail -1; shown=$(cat /tmp/seen); [ "$shown" -gt 0 ] || bad "no picture after a yes"; adb shell input keyevent HOME; sleep 6
    echo "== asked again"; page '계좌 110-000-000000'; answer 27 private-again; sleep 5; seen | tail -1; same "pictures after a yes and then a no" "$(cat /tmp/seen)" "$shown"; kill $FAKE; end ask
    session new private "<set name=\"shield_on\"><string>$P.test</string></set>"; waitlog " ready" 60
    echo "== an app that the user added"; page '오늘 날씨는 맑음'; sleep 8; pic private-8-app 0; mark in-app; sleep 4; mark still-in-app; seen; same "pictures of an app that the user added" "$(cat /tmp/seen)" 0; kill $FAKE; end app
    session new typing; waitlog " ready" 60; adb shell am force-stop $P.test; adb shell am start -W -n $P.test/inc.fun.joyride.StepsPage > /dev/null; sleep 3; mark go; waitlog scene-over 160; pic private-9-typed 0; kill $FAKE
    phone; cat shots/private-phone.txt
    adb shell am force-stop $P; adb shell am start -W -n $A > /dev/null; sleep 4; tap "더 보기"; sleep 2; tap "민감정보"; pic privacy-1 2; tap "막을 앱 고르기"; pic privacy-2 3; tap "확인"; sleep 1
    tap "더 보기"; sleep 2; tap "민감정보"; sleep 2; tap "다루는 방법: 다루지 않기"; pic privacy-3 2; tap "그때마다 묻기"; sleep 1; adb shell run-as $P cat shared_prefs/account.xml | grep privacy
fi
if [ -d fake-new ]; then
    for v in shots/fake-*.txt; do echo "== $v"; grep -vE " picture [0-9]+ KB" $v; echo "$(grep -cE " picture [0-9]+ KB" $v) pictures in all"
        awk '/ mark say-cursor/{on=1} / mark cursor-over/{on=0} / picture [0-9]+ KB/&&on{n++} END{print n+0 " pictures in 60 s of a blinking cursor"}' $v
        awk '/ mark letter/{t=$1; w=$3} / picture [0-9]+ KB/&&t{print "picture " $1-t " s after " w; t=0}' $v; done
    adb logcat -d -s Joyride > shots/live-log.txt; tail -20 shots/live-log.txt
fi
adb logcat -d >> shots/app-log.txt
grep -E "FATAL|E AndroidRuntime" shots/app-log.txt | head -40
grep -q "FATAL EXCEPTION" shots/app-log.txt && bad "an app crashed"
if [ "$1" = all ]; then
    adb shell dumpsys package $P | grep -E "versionName|SkydiveWindows" | head
    grep -E "^OK|^FAILURES|Tests run" shots/tests.txt
    same "groups of tests that passed" "$(grep -c "^OK" shots/tests.txt)" 6
elif [ ! -d fake-new ]; then bad "there was no app to check"
else node tests/phone-verdict.mjs "$PART" shots > /tmp/verdict || { cat /tmp/verdict; cat /tmp/verdict >> shots/failed.txt; [ -s /tmp/verdict ] || bad "phone-verdict.mjs could not decide"; }
fi
over "$PART"
