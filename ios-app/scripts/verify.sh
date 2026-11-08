#!/bin/bash
# HealthCheckAssistant iOS 驗證腳本（在 Mac 上執行）：
#   cd <repo>/ios-app && bash scripts/verify.sh
#
# 步驟：專案檔檢查 → HealthCheckCore 單元測試 → Patient／Staff 的 Debug／Release 建置
#       → Release Demo 隔離掃描 → Simulator UI 操作測試（Patient 回歸、Staff V1／V2 Demo）→ 截圖。
# 後端刻意不連線（UI 測試指向 127.0.0.1:9），所有結果都不是真實後端驗收。
# 不會 commit、push，也不會修改 ios-app 以外的檔案。結果寫在 ios-app/build-logs/。
set -u
cd "$(dirname "$0")/.." || exit 1
IOS_DIR="$(pwd)"
LOG="$IOS_DIR/build-logs"
DD="$IOS_DIR/build/DerivedData"
PROJECT="HealthCheckiOS.xcodeproj"
mkdir -p "$LOG"
rm -rf "$LOG"/*.xcresult "$LOG"/attachments 2>/dev/null
SUMMARY="$LOG/summary.txt"
{
  echo "HealthCheckAssistant iOS verify — $(date '+%Y-%m-%d %H:%M:%S %z')"
  sw_vers 2>/dev/null | tr '\n' ' '; echo
  xcodebuild -version 2>/dev/null | tr '\n' ' '; echo
} > "$SUMMARY"
FAILED=0

step() {
  local name="$1"; shift
  printf '== %-22s ' "$name"
  if "$@" > "$LOG/$name.log" 2>&1; then
    echo "PASS"; echo "PASS  $name" >> "$SUMMARY"
  else
    echo "FAIL（詳見 build-logs/$name.log）"; echo "FAIL  $name" >> "$SUMMARY"
    grep -E "error:|failed|FAIL|XCTAssert" "$LOG/$name.log" | head -40 >> "$SUMMARY"
    FAILED=1
  fi
}

step project-lint plutil -lint "$PROJECT/project.pbxproj"

# SwiftPM 會對測試 bundle 做 ad-hoc 簽章；桌面資料夾的檔案常帶 Finder／iCloud 延伸屬性，
# 會造成「resource fork, Finder information, or similar detritus not allowed」。
# 因此先清除本專案測試資源的延伸屬性，並把 SwiftPM 建置目錄放在系統暫存區（不在 Desktop）。
CORE_SCRATCH="${TMPDIR:-/tmp}/HealthCheckCore-build"
core_test() {
  xattr -cr HealthCheckCore/Tests 2>/dev/null || true
  swift test --package-path HealthCheckCore --scratch-path "$CORE_SCRATCH"
}
step core-test core_test
grep -E "Executed [0-9]+ tests" "$LOG/core-test.log" | tail -1 >> "$SUMMARY"

build() {
  xcodebuild -project "$PROJECT" -scheme "$1" -configuration "$2" \
    -destination 'generic/platform=iOS Simulator' -derivedDataPath "$DD" \
    CODE_SIGNING_ALLOWED=NO build
}
step patient-debug build PatientApp Debug
step patient-release build PatientApp Release
step staff-debug build StaffApp Debug
step staff-release build StaffApp Release

# --- Demo 隔離：Release App 不可包含 Demo 程式或合成資料字串；Debug App 應包含（確認掃描方法有效）。
DEMO_PATTERN="DEMO-RULESET-SIMULATED|DEMO-RULESET-DRAFT|InMemoryPatientV2Repository|InMemoryStaffV2Repository|StaffDemoController|ScenarioStaffV2Repository"
demo_scan() {
  local app="$DD/Build/Products/$1-iphonesimulator/$2.app"
  [ -d "$app" ] || { echo "找不到 $app"; return 2; }
  grep -r -l -a -E "$DEMO_PATTERN" "$app"
}
isolation() {
  for app in PatientApp StaffApp; do
    echo "Debug $app 含 Demo 的檔案："
    demo_scan Debug "$app" || { echo "Debug $app 找不到 Demo 字串，掃描方法無效"; return 1; }
  done
  for app in PatientApp StaffApp; do
    echo "Release $app 掃描："
    local hits rc
    hits="$(demo_scan Release "$app")"; rc=$?
    if [ $rc -eq 2 ]; then echo "$hits"; return 1; fi
    if [ -n "$hits" ]; then echo "Release $app 含 Demo 內容：$hits"; return 1; fi
    echo "  無 Demo 內容"
  done
}
step demo-isolation isolation

# --- Simulator
UDID="$(xcrun simctl list devices available -j 2>/dev/null | python3 -c '
import json, sys
data = json.load(sys.stdin)["devices"]
for runtime in sorted(data, reverse=True):
    if "iOS" not in runtime:
        continue
    for d in data[runtime]:
        if d["name"].startswith("iPhone"):
            print(d["udid"]); sys.exit(0)
sys.exit(1)')"

if [ -z "$UDID" ]; then
  echo "FAIL  simulator（找不到可用的 iPhone Simulator，請在 Xcode → Settings → Components 安裝 iOS Simulator）" >> "$SUMMARY"
  FAILED=1
else
  echo "Simulator: $UDID" >> "$SUMMARY"
  xcrun simctl boot "$UDID" 2>/dev/null || true
  xcrun simctl bootstatus "$UDID" -b > /dev/null 2>&1

  # UI 操作測試（實際在 Simulator 點擊、輸入）。
  uitest() {
    local scheme="$1"
    xcodebuild -project "$PROJECT" -scheme "$scheme" -configuration Debug \
      -destination "platform=iOS Simulator,id=$UDID" -derivedDataPath "$DD" \
      -resultBundlePath "$LOG/$scheme-uitests.xcresult" \
      CODE_SIGNING_ALLOWED=NO test
    local rc=$?
    mkdir -p "$LOG/attachments/$scheme"
    xcrun xcresulttool export attachments --path "$LOG/$scheme-uitests.xcresult" \
      --output-path "$LOG/attachments/$scheme" > /dev/null 2>&1 || true
    return $rc
  }
  step patient-uitests uitest PatientApp
  grep -E "Test Case .* (passed|failed)" "$LOG/patient-uitests.log" | sed 's/^/    /' >> "$SUMMARY"
  step staff-uitests uitest StaffApp
  grep -E "Test Case .* (passed|failed)" "$LOG/staff-uitests.log" | sed 's/^/    /' >> "$SUMMARY"

  # 啟動截圖（Debug App）。
  screenshots() {
    local pdir="$DD/Build/Products/Debug-iphonesimulator"
    xcrun simctl install "$UDID" "$pdir/PatientApp.app" || return 1
    xcrun simctl install "$UDID" "$pdir/StaffApp.app" || return 1
    shot() {
      local bundle="$1" file="$2"; shift 2
      xcrun simctl terminate "$UDID" "$bundle" 2>/dev/null || true
      xcrun simctl launch "$UDID" "$bundle" "$@" || return 1
      sleep 8
      xcrun simctl io "$UDID" screenshot "$LOG/$file.png" || return 1
      echo "截圖：build-logs/$file.png"
    }
    shot com.healthcheck.patient.ios patient-1-home || return 1
    shot com.healthcheck.patient.ios patient-3-demo -HCLaunchRoute demo || return 1
    shot com.healthcheck.staff.ios staff-1-home || return 1
    shot com.healthcheck.staff.ios staff-2-demo -HCLaunchRoute demo || return 1
    shot com.healthcheck.staff.ios staff-3-demo-official -HCLaunchRoute demo -HCDemoScenario official || return 1
    xcrun simctl terminate "$UDID" com.healthcheck.staff.ios 2>/dev/null || true
  }
  step screenshots screenshots
fi

echo
if [ $FAILED -eq 0 ]; then
  echo "全部通過。" | tee -a "$SUMMARY"
else
  echo "有步驟失敗，請告訴 Claude「好了」，Claude 會讀取 build-logs/。" | tee -a "$SUMMARY"
fi
exit $FAILED
