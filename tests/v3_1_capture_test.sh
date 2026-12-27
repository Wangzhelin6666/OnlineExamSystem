#!/usr/bin/env bash
# ============================================================
# v3.1 考试监控：屏幕共享与不定时截图抓拍端到端测试
# 用法：MYSQL_BIN=".../mysql.exe" bash tests/v3_1_capture_test.sh [BASE_URL]
# 使用隔离临时考生 V3_CAP_STU，结束后自动清理数据与图片。
# ============================================================
set -u
BASE="${1:-http://localhost:8080/OnlineExamSystem}"
TMP="$(cd "$(dirname "$0")" && pwd)/.tmp_v3"
MYSQL_BIN="${MYSQL_BIN:-mysql}"
mkdir -p "$TMP"
PASS=0; FAIL=0

check() {
    local name="$1" expect="$2" actual="$3"
    if [ "$actual" = "$expect" ]; then PASS=$((PASS+1)); printf '[PASS] %-44s %s\n' "$name" "$actual"
    else FAIL=$((FAIL+1)); printf '[FAIL] %-44s expect=%s actual=%s\n' "$name" "$expect" "$actual"; fi
}
contains() {
    local name="$1" needle="$2" body="$3"
    if printf '%s' "$body" | grep -qF "$needle"; then PASS=$((PASS+1)); printf '[PASS] %-44s\n' "$name"
    else FAIL=$((FAIL+1)); printf '[FAIL] %-44s missing=%s\n' "$name" "$needle"; fi
}
status_of() { curl -s --max-time 15 -o /dev/null -w '%{http_code}' "$@"; }
body_of()   { curl -s --max-time 20 "$@"; }
login() {
    curl -s --max-time 10 -c "$TMP/$1.jar" -o /dev/null -X POST \
        -d "username=$1&password=123456" "$BASE/login" >/dev/null
}

echo "=== v3.1 屏幕共享与不定时抓拍测试 ==="
echo "BASE=$BASE"

PWD_HASH=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT password FROM user WHERE username='student2'" 2>/dev/null | tr -d '\r')
"$MYSQL_BIN" -u examuser -p123456 -D exam_system -e "
    INSERT INTO user(username,password,real_name,role,class_id,status)
    VALUES('V3_CAP_STU','$PWD_HASH','抓拍测试考生',3,1,1)
    ON DUPLICATE KEY UPDATE status=1,real_name='抓拍测试考生';
" >/dev/null 2>&1
CAP_SID=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT id FROM user WHERE username='V3_CAP_STU'" 2>/dev/null | tr -d '\r')
"$MYSQL_BIN" -u examuser -p123456 -D exam_system -e "
    DELETE FROM exam_monitor_signal WHERE exam_id=1 AND student_id IN (0,$CAP_SID);
    DELETE FROM exam_monitor_capture WHERE exam_id=1 AND student_id=$CAP_SID;
    DELETE FROM exam_monitor_share_state WHERE exam_id=1 AND student_id=$CAP_SID;
" >/dev/null 2>&1

login admin; login teacher; login student; login V3_CAP_STU
A="-b $TMP/admin.jar"; T="-b $TMP/teacher.jar"; S="-b $TMP/student.jar"; C="-b $TMP/V3_CAP_STU.jar"

# ---------- 1. 配置与合规策略 ----------
SIG=$(body_of $C "$BASE/api/student/monitorCapture?action=signal&examId=1")
contains "学生端返回随机抓拍配置" '"minSec":45' "$SIG"
contains "学生端返回合规知情同意" '"consentText"' "$SIG"
OV=$(body_of $T "$BASE/api/teacher/monitorCapture?action=overview&examId=1")
contains "教师端包含合规抓拍范围" '"captureScope"' "$OV"
contains "教师端返回指令/抓拍集合" '"captures"' "$OV"
check "管理员可查看监控画面概览" "200" "$(status_of $A "$BASE/api/admin/monitorCapture?action=overview&examId=1")"
check "学生不可访问教师监控接口" "403" "$(status_of $C "$BASE/api/teacher/monitorCapture?action=overview&examId=1")"
check "缺少考试编号返回400" "400" "$(status_of $T "$BASE/api/teacher/monitorCapture?action=overview")"

# ---------- 2. 指令下发与学生轮询 ----------
REQ=$(body_of $T -X POST -d "action=signal&examId=1&studentId=$CAP_SID&cmd=REQUEST_SHARE" "$BASE/api/teacher/monitorCapture")
contains "教师下发请求屏幕共享" '"signalId"' "$REQ"
REQ_ID=$(printf '%s' "$REQ" | grep -oE '"signalId":[0-9]+' | head -1 | cut -d: -f2)
SIG=$(body_of $C "$BASE/api/student/monitorCapture?action=signal&examId=1")
contains "学生端收到屏幕共享请求" '"cmd":"REQUEST_SHARE"' "$SIG"
check "考生上报授权共享状态" "200" "$(status_of $C -X POST -d "action=shareStatus&examId=1&status=SHARING&signalId=$REQ_ID" "$BASE/api/student/monitorCapture")"
OV=$(body_of $T "$BASE/api/teacher/monitorCapture?action=overview&examId=1")
contains "监控端即时显示共享中" '"status":"SHARING"' "$OV"

RND=$(body_of $T -X POST -d "action=signal&examId=1&studentId=$CAP_SID&cmd=START_RANDOM&minSec=20&maxSec=40" "$BASE/api/teacher/monitorCapture")
contains "教师下发不定时抓拍策略" '"minSec":20' "$RND"
SIG=$(body_of $C "$BASE/api/student/monitorCapture?action=signal&examId=1")
contains "学生端收到随机间隔参数" '"paramsObj":{"minSec":20' "$SIG"
contains "学生端收到START_RANDOM" '"cmd":"START_RANDOM"' "$SIG"
check "非法监控指令被拒绝" "400" "$(status_of $T -X POST -d "action=signal&examId=1&studentId=$CAP_SID&cmd=HACK_ALL" "$BASE/api/teacher/monitorCapture")"

# ---------- 3. 抓拍上报与鉴权读取 ----------
JPEG='data:image/jpeg;base64,/9j/4AAQSkZJRgABAQEAYABgAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwcJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/wAALCAABAAEBAREA/8QAFAABAAAAAAAAAAAAAAAAAAAACf/EABQQAQAAAAAAAAAAAAAAAAAAAAD/2gAIAQEAAD8AVN//2Q=='
FRAME=$(body_of $C -X POST --data-urlencode "action=frame" --data-urlencode "examId=1" \
    --data-urlencode "source=SCREEN" --data-urlencode "triggerType=TEACHER" \
    --data-urlencode "imageData=$JPEG" --data-urlencode "deviceId=v31-capture-test" \
    --data-urlencode "clientTs=1700000000001" "$BASE/api/student/monitorCapture")
contains "抓拍上报返回编号" '"captureId"' "$FRAME"
CAP_ID=$(printf '%s' "$FRAME" | grep -oE '"captureId":[0-9]+' | head -1 | cut -d: -f2)
check "非法图片数据被拒绝" "400" "$(status_of $C -X POST -d "action=frame&examId=1&imageData=not-a-jpeg" "$BASE/api/student/monitorCapture")"
OV=$(body_of $T "$BASE/api/teacher/monitorCapture?action=overview&examId=1")
contains "监控端抓拍列表含新画面" "\"id\":$CAP_ID" "$OV"
contains "监控端显示抓拍次数" '"captureCount":1' "$OV"
IMG_CODE=$(curl -s -o "$TMP/cap_test.jpg" -w '%{http_code}' $T "$BASE/api/common/captureImage?id=$CAP_ID")
check "教师可读取抓拍图片" "200" "$IMG_CODE"
check "抓拍图片为JPEG格式" "image/jpeg" "$(curl -sI $T "$BASE/api/common/captureImage?id=$CAP_ID" | tr -d '\r' | grep -i '^Content-Type:' | awk '{print $2}')"
check "考生本人可查看自己画面" "200" "$(status_of $C "$BASE/api/common/captureImage?id=$CAP_ID")"
check "其他考生越权查看画面被拒" "403" "$(status_of $S "$BASE/api/common/captureImage?id=$CAP_ID")"
check "管理员可查看抓拍画面" "200" "$(status_of $A "$BASE/api/common/captureImage?id=$CAP_ID")"

# ---------- 4. 回执、状态、审计与清理 ----------
check "学生指令回执成功" "200" "$(status_of $C -X POST -d "action=ack&examId=1&signalId=$REQ_ID&result=EXECUTED" "$BASE/api/student/monitorCapture")"
OV=$(body_of $T "$BASE/api/teacher/monitorCapture?action=overview&examId=1")
contains "指令状态更新为已执行" '"status":1' "$OV"
check "更新为已拒绝状态" "200" "$(status_of $C -X POST -d "action=shareStatus&examId=1&status=DECLINED" "$BASE/api/student/monitorCapture")"
OV=$(body_of $T "$BASE/api/teacher/monitorCapture?action=overview&examId=1")
contains "监控端显示拒绝授权" '"status":"DECLINED"' "$OV"
check "教师下发停止不定时抓拍" "200" "$(status_of $T -X POST -d "action=signal&examId=1&studentId=$CAP_SID&cmd=STOP_RANDOM" "$BASE/api/teacher/monitorCapture")"
check "教师下发停止共享" "200" "$(status_of $T -X POST -d "action=signal&examId=1&studentId=$CAP_SID&cmd=STOP_SHARE" "$BASE/api/teacher/monitorCapture")"
AUDIT=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT GROUP_CONCAT(DISTINCT event_type) FROM exam_audit_event WHERE exam_id=1 AND student_id=$CAP_SID" 2>/dev/null | tr -d '\r')
contains "审计含SCREEN_CAPTURE留痕" 'SCREEN_CAPTURE' "$AUDIT"
contains "审计含SCREEN_SHARE留痕" 'SCREEN_SHARE' "$AUDIT"
contains "审计含MONITOR_SIGNAL留痕" 'MONITOR_SIGNAL' "$AUDIT"
check "学生端采集脚本可访问" "200" "$(status_of "$BASE/js/examProctor.js?v=3.1")"
check "监控端控制台脚本可访问" "200" "$(status_of "$BASE/js/monitorProctor.js?v=3.1")"
contains "学生答题页引入采集脚本" 'examProctor.js?v=3.1' "$(body_of $C "$BASE/student/examPage.html?examId=1")"
contains "教师监控页引入控制台脚本" 'monitorProctor.js?v=3.1' "$(body_of $T "$BASE/teacher/monitor.html")"
contains "管理员监控页引入控制台脚本" 'monitorProctor.js?v=3.1' "$(body_of $A "$BASE/admin/monitor.html")"

# ---------- 5. 清理 ----------
"$MYSQL_BIN" -u examuser -p123456 -D exam_system -e "
    DELETE FROM exam_audit_event WHERE exam_id=1 AND student_id=$CAP_SID;
    DELETE FROM exam_monitor_signal WHERE exam_id=1 AND student_id IN (0,$CAP_SID);
    DELETE FROM exam_monitor_capture WHERE exam_id=1 AND student_id=$CAP_SID;
    DELETE FROM exam_monitor_share_state WHERE exam_id=1 AND student_id=$CAP_SID;
    DELETE FROM user WHERE id=$CAP_SID AND username='V3_CAP_STU';
" >/dev/null 2>&1
rm -rf "G:/apache-tomcat-9.0.111/webapps/OnlineExamSystem/uploads/captures/e1/s$CAP_SID" 2>/dev/null || true
rm -f "$TMP/cap_test.jpg"

echo
echo "=== 结果：PASS=$PASS FAIL=$FAIL 合计=$((PASS+FAIL)) ==="
[ "$FAIL" -eq 0 ]
