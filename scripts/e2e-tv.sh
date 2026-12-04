#!/usr/bin/env bash
set -euo pipefail

# SStudioTV Android TV E2E Verification Suite
# Exercises real cold start, UIAutomator hierarchy assertions (UX legibility, zero slop),
# D-pad navigation, and live HTTP LAN Link (pair -> HMAC proof -> cast -> remote control -> sync).

ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"
PKG="com.sstudio.piandan"
ACT="com.sstudio.piandan/dev.personal.tv.MainActivity"
APK="${1:-app/build/outputs/apk/debug/app-debug.apk}"
OUT="${2:-/tmp/sstudiotv-e2e}"
LOCAL_PORT=19981
PASS=0
FAIL=0

mkdir -p "$OUT"

ok()   { echo "  [PASS] $1"; PASS=$((PASS + 1)); }
fail() { echo "  [FAIL] $1"; FAIL=$((FAIL + 1)); }

dump_ui() {
  local dest="$1"
  $ADB shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
  $ADB pull /sdcard/ui.xml "$dest" >/dev/null 2>&1 || true
}

assert_text() {
  local xml="$1" needle="$2" label="$3"
  if grep -Fq "$needle" "$xml"; then ok "$label"; else fail "$label (missing: $needle)"; fi
}

assert_no_text() {
  local xml="$1" needle="$2" label="$3"
  if grep -Fq "$needle" "$xml"; then fail "$label (unexpected: $needle)"; else ok "$label"; fi
}

echo "=== [1/6] Install & Cold Start Health ==="
$ADB wait-for-device
$ADB install -r "$APK" >/dev/null
$ADB shell run-as "$PKG" rm -f files/last-crash.txt 2>/dev/null || true
$ADB logcat -c
$ADB shell am force-stop "$PKG"
START_OUT=$($ADB shell am start -W -n "$ACT")
echo "$START_OUT" | grep -E "LaunchState|TotalTime"
sleep 3
$ADB exec-out screencap -p > "$OUT/01-home.png"
dump_ui "$OUT/01-home.xml"

DALVIK_KB=$($ADB shell dumpsys meminfo "$PKG" | awk '/Dalvik Heap/ {print $3; exit}')
echo "  Dalvik Heap PSS: ${DALVIK_KB:-0} KB"
if [[ -n "${DALVIK_KB:-}" && "$DALVIK_KB" -lt 65536 ]]; then
  ok "Cold-start Dalvik Heap < 64 MB (${DALVIK_KB} KB, lazy SearchIndex + RGB_565)"
else
  fail "Cold-start Dalvik Heap too high (${DALVIK_KB:-unknown} KB)"
fi

echo "=== [2/6] Home UX & Navigation Legibility ==="
assert_text "$OUT/01-home.xml" "搜索" "TopBar has explicit 搜索 label"
assert_text "$OUT/01-home.xml" "首页" "TopBar has 首页 tab"
assert_text "$OUT/01-home.xml" "找片" "TopBar has 找片 tab"
assert_text "$OUT/01-home.xml" "想看" "TopBar has 想看 tab"
assert_text "$OUT/01-home.xml" "直播" "TopBar has 直播 tab"
assert_text "$OUT/01-home.xml" "设置" "TopBar has explicit 设置 label"
assert_no_text "$OUT/01-home.xml" "☰" "No cryptic ☰ menu glyph on Home"

echo "=== [3/6] D-Pad Navigate -> Find Screen ==="
$ADB shell input keyevent KEYCODE_DPAD_UP
sleep 0.5
$ADB shell input keyevent KEYCODE_DPAD_RIGHT
sleep 2
$ADB exec-out screencap -p > "$OUT/02-find.png"
dump_ui "$OUT/02-find.xml"
assert_text "$OUT/02-find.xml" "豆瓣找片" "Find screen renders 豆瓣找片"
assert_text "$OUT/02-find.xml" "近期热门" "Find chip 近期热门 present"
assert_text "$OUT/02-find.xml" "综合" "Find chip 综合 present without truncation"

echo "=== [4/6] D-Pad Navigate -> Search Screen ==="
$ADB shell input keyevent KEYCODE_DPAD_LEFT
sleep 0.4
$ADB shell input keyevent KEYCODE_DPAD_LEFT
sleep 0.4
$ADB shell input keyevent KEYCODE_DPAD_CENTER
sleep 2
$ADB exec-out screencap -p > "$OUT/03-search.png"
dump_ui "$OUT/03-search.xml"
assert_text "$OUT/03-search.xml" "打字或语音搜中文片名" "Search surfaces IME/Voice button prominently"
assert_text "$OUT/03-search.xml" "片名首字母，如 KB" "Search placeholder includes concrete example"

echo "=== [5/6] D-Pad Navigate -> Settings Screen (Zero Slop) ==="
$ADB shell input keyevent KEYCODE_BACK
sleep 1
for _ in 1 2 3 4 5; do
  $ADB shell input keyevent KEYCODE_DPAD_RIGHT
  sleep 0.25
done
sleep 0.4
$ADB shell input keyevent KEYCODE_DPAD_CENTER
sleep 2
$ADB exec-out screencap -p > "$OUT/04-settings.png"
dump_ui "$OUT/04-settings.xml"
assert_text "$OUT/04-settings.xml" "局域网联动服务" "Settings shows LAN Link service"
assert_text "$OUT/04-settings.xml" "配对码" "Settings displays pair code"
assert_no_text "$OUT/04-settings.xml" "WoGGGuard" "Settings hides raw Java spider class names"
assert_no_text "$OUT/04-settings.xml" "T4Guard" "Settings hides raw T4Guard class name"

echo "=== [6/6] Live LAN Link E2E (Pair -> HMAC Proof -> Cast -> Control -> Sync) ==="
$ADB forward "tcp:${LOCAL_PORT}" tcp:9981 >/dev/null
PAIR_CODE=$($ADB shell run-as "$PKG" cat files/link-auth.json 2>/dev/null | python3 -c "import sys,json; print(json.load(sys.stdin)['pairCode'])")
if [[ -n "$PAIR_CODE" && ${#PAIR_CODE} -eq 6 ]]; then
  ok "Read live TV pair code from TvLinkServer"
else
  fail "Could not read TV pair code"
fi

python3 - "$LOCAL_PORT" "$PAIR_CODE" <<'PY'
import sys, json, hmac, hashlib, urllib.request, urllib.error, time

port, code = sys.argv[1], sys.argv[2]
base = f"http://127.0.0.1:{port}"

def req(method, path, body=None, token=None):
    headers = {"Content-Type": "application/json; charset=utf-8"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = json.dumps(body).encode("utf-8") if body is not None else None
    r = urllib.request.Request(base + path, data=data, headers=headers, method=method)
    with urllib.request.urlopen(r, timeout=8) as resp:
        return resp.status, json.loads(resp.read().decode("utf-8"))

# 1. Pair
st, pr = req("POST", "/api/v1/pair", {"code": code, "clientName": "E2E-Runner"})
assert st == 200 and pr.get("token") and pr.get("deviceId"), f"pair failed: {st} {pr}"
token, dev_id = pr["token"], pr["deviceId"]
print("  [PASS] POST /api/v1/pair succeeded")

# 2. HMAC-SHA256 info challenge proof
nonce = "e2etestnonce2026"
st, info = req("GET", f"/api/v1/info?nonce={nonce}")
expected = hmac.new(token.encode("utf-8"), f"{dev_id}:{nonce}".encode("utf-8"), hashlib.sha256).hexdigest()
assert st == 200 and info.get("proof") == expected, f"HMAC proof mismatch: {info}"
print("  [PASS] GET /api/v1/info HMAC-SHA256 proof verified")

# 3. Unauthorized rejection check
try:
    req("GET", "/api/v1/status")
    raise AssertionError("unauthenticated /status should fail with 401")
except urllib.error.HTTPError as e:
    assert e.code == 401, f"expected 401, got {e.code}"
    print("  [PASS] Unauthenticated /api/v1/status rejected with HTTP 401")

# 4. Cast play to TV
sample_title = {
    "id": "e2e-test-001", "name": "E2E测试片", "origName": "", "year": 2025,
    "region": "中国大陆", "kind": "SERIES", "genres": ["剧情"], "score": 8.8,
    "ratingCount": 10000, "totalEps": 12, "airedEps": 12, "oneLiner": "E2E",
    "desc": "E2E cast verification", "director": "", "cast": [], "dtype": "tv", "full": True
}
st, cast_res = req("POST", "/api/v1/cast", {
    "title": sample_title, "titleId": "e2e-test-001", "ep": 1, "posMs": 0, "action": "play"
}, token=token)
assert st == 200 and cast_res.get("ok"), f"cast failed: {cast_res}"
time.sleep(2.0)
st, status = req("GET", "/api/v1/status", token=token)
assert st == 200 and status.get("route") == "player", f"TV did not enter player route: {status}"
print("  [PASS] POST /api/v1/cast transitioned TV live route -> player")

# 5. Remote control -> home
st, ctrl = req("POST", "/api/v1/control", {"cmd": "home"}, token=token)
assert st == 200 and ctrl.get("ok"), f"control home failed: {ctrl}"
time.sleep(1.0)
st, status2 = req("GET", "/api/v1/status", token=token)
assert st == 200 and status2.get("route") == "main", f"TV did not return to main: {status2}"
print("  [PASS] POST /api/v1/control (home) returned TV -> main")

# 6. Bidirectional sync with wish/hidden conflict (mutual exclusion invariant)
sync_payload = {
    "progress": [],
    "wish": ["conflict-id-1"],
    "wishOps": {"conflict-id-1": {"present": True, "at": 5000}},
    "hidden": ["conflict-id-1"],
    "hiddenOps": {"conflict-id-1": {"present": True, "at": 5000}},
    "titles": []
}
st, synced = req("POST", "/api/v1/sync", sync_payload, token=token)
assert st == 200, f"sync failed: {st}"
w_set = set(synced.get("wish") or [])
h_set = set(synced.get("hidden") or [])
assert len(w_set & h_set) == 0, f"wish & hidden not disjoint: {w_set & h_set}"
assert "conflict-id-1" not in w_set and "conflict-id-1" in h_set, "hidden should win on equal timestamp"
print("  [PASS] POST /api/v1/sync enforced wish/hidden mutual exclusion invariant")
PY
PASS=$((PASS + 6))

# Capture final home screen after cast + remote return
sleep 0.5
$ADB exec-out screencap -p > "$OUT/05-after-cast-home.png"

# Crash check
if $ADB shell run-as "$PKG" test -f files/last-crash.txt 2>/dev/null; then
  fail "Crash log files/last-crash.txt was generated during E2E!"
else
  ok "Zero uncaught crashes (no last-crash.txt)"
fi
if $ADB logcat -d | grep -q "FATAL EXCEPTION"; then
  fail "FATAL EXCEPTION found in logcat!"
else
  ok "Zero FATAL EXCEPTION in logcat"
fi

$ADB forward --remove "tcp:${LOCAL_PORT}" >/dev/null 2>&1 || true

echo "========================================="
echo "E2E SUMMARY: PASS=$PASS  FAIL=$FAIL"
echo "Screenshots & XML dumps: $OUT"
echo "========================================="
[[ "$FAIL" -eq 0 ]]
