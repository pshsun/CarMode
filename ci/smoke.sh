#!/bin/bash
# 에뮬레이터에서 카모드를 실제로 실행해 화면을 찍고, 앱이 죽는지 검사합니다.
# 테스트용 목적지는 공공장소(서울역)만 씁니다.
set -u
OUT=ci-out
mkdir -p $OUT
PKG=com.carmode.app
R=$OUT/result.txt
: > $R
log() { echo "$1" | tee -a $R; }
shot() { sleep "${2:-3}"; adb exec-out screencap -p > "$OUT/$1.png"; log "screenshot $1"; }

adb shell settings put system font_scale 1.3   # 글꼴을 크게 쓰는 폰과 같은 조건

if adb install -r -g CarMode.apk > $OUT/install.txt 2>&1; then log "install OK"; else log "install FAIL"; fi
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow
adb shell dumpsys deviceidle whitelist +$PKG > /dev/null
adb logcat -c

write_prefs() {
  NOW=$(($(date +%s) * 1000))
  cat > /tmp/carmode.xml <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <int name="role" value="$1" />
    <long name="pending_id" value="$NOW" />
    <string name="pending_text">서울역&#10;서울 용산구 한강대로 405&#10;37.5547, 126.9707</string>
    <boolean name="drive_on_start" value="false" />
</map>
XML
  adb shell am force-stop $PKG
  adb push /tmp/carmode.xml /data/local/tmp/carmode.xml > /dev/null
  adb shell "run-as $PKG mkdir -p shared_prefs; run-as $PKG cp /data/local/tmp/carmode.xml shared_prefs/carmode.xml" && log "prefs role=$1"
}

# 1) 설정 화면 (폰 역할), 위에서 아래로
write_prefs 1
adb shell am start -W -n $PKG/.MainActivity > /dev/null
shot 01_settings 5
for i in 2 3 4 5 6 7 8 9; do
  adb shell input swipe 540 1900 540 600 400
  shot "0${i}_settings" 2
done

adb shell settings put secure immersive_mode_confirmations confirmed
# 2) HUD + GPS 주행 흉내 (약 70km/h, 북쪽으로)
adb shell am start -W -n $PKG/.MainActivity --activity-clear-top --activity-single-top --es open hud > /dev/null
sleep 4
LAT=37.5400; LON=126.9700
for i in $(seq 1 20); do
  LAT=$(echo "$LAT + 0.00018" | bc -l)
  adb emu geo fix $LON $LAT 30 8 38 > /dev/null
  sleep 1
done
shot 20_hud 2
adb shell input tap 1200 540
sleep 1
for t in 1 2 3; do
  adb shell uiautomator dump /sdcard/u.xml > /dev/null 2>&1
  if adb shell cat /sdcard/u.xml | grep -q "주행 종료"; then log "HUD 버튼 보임"; break; fi
  log "HUD 버튼 안 보임 → 다시 누름 ($t)"
  adb shell input tap 1200 540; sleep 1
done
shot 21_hud_buttons 0
sleep 7
shot 22_hud_after 1

# 2-1) 앞차 표시 (가짜 앞차 4대) + 카메라 보기
adb shell am start -W -n $PKG/.MainActivity --activity-clear-top --activity-single-top --es open hud --ez demo_cars true > /dev/null
sleep 2
shot 23_hud_cars 2
if adb logcat -d | grep -q "차량 인식 준비됨"; then log "차량 인식 모델 OK"; else log "차량 인식 모델 못 읽음 (x86 에뮬레이터는 미지원, 실제 폰 ARM에서만 동작)"; adb logcat -d | grep -A6 "켜지 못했어요" | head -14 >> $R; fi

# 3) 녹화 파일
adb shell ls -la /sdcard/Android/data/$PKG/files/Movies/CarMode/normal/ > $OUT/recordings.txt 2>&1
log "recordings: $(grep -c mp4 $OUT/recordings.txt) files"

# 4) 녹화 목록 화면
adb shell am start -W -n $PKG/.MainActivity --activity-clear-top --activity-single-top --es open rec > /dev/null
shot 30_recordings 3

# 5) 공유로 목적지 받기
adb shell am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "[TMAP] 서울역 서울 용산구 한강대로 405" -n $PKG/.ShareReceiverActivity > /dev/null
sleep 2

# 6) 충전 연결/해제 (시동 켜짐/꺼짐 흉내)
adb shell dumpsys battery unplug; sleep 3
adb shell dumpsys battery set ac 1; sleep 8
shot 40_after_power_on 1
adb shell dumpsys battery set ac 0; adb shell dumpsys battery unplug; sleep 20
shot 41_after_power_off 1
adb shell dumpsys battery reset

# 7) 역할별 설정 화면 (태블릿, HUD 폰)
for role in 2 3; do
  write_prefs $role
  adb shell am start -W -n $PKG/.MainActivity > /dev/null
  shot "5${role}_settings_role$role" 4
  adb shell input swipe 540 1900 540 600 400
  shot "5${role}_settings_role${role}_b" 2
done

# 결과: 앱이 죽었는지
adb logcat -d -b crash > $OUT/crash.txt
adb logcat -d -s CarMode:V AndroidRuntime:E > $OUT/logcat.txt
if grep -q "$PKG" $OUT/crash.txt; then
  log "CRASH 있음"
  exit 1
fi
log "CRASH 없음"
exit 0
