#!/usr/bin/env bash
# ============================================================
# v3.2 实时屏幕共享与老师端抓拍端到端测试
# 用法：MYSQL_BIN=".../mysql.exe" bash tests/v3_2_live_share_test.sh [BASE_URL]
# 使用隔离临时考生 V3_2_STU，结束后自动清理数据与图片。
# ============================================================
set -u
BASE="${1:-http://localhost:8080/OnlineExamSystem}"
TMP="$(cd "$(dirname "$0")" && pwd)/.tmp_v3"
MYSQL_BIN="${MYSQL_BIN:-mysql}"
mkdir -p "$TMP"
PASS=0; FAIL=0
EXAM=6

check() {
    local name="$1" expect="$2" actual="$3"
    if [ "$actual" = "$expect" ]; then PASS=$((PASS+1)); printf '[PASS] %-46s %s\n' "$name" "$actual"
    else FAIL=$((FAIL+1)); printf '[FAIL] %-46s expect=%s actual=%s\n' "$name" "$expect" "$actual"; fi
}
contains() {
    local name="$1" needle="$2" body="$3"
    if printf '%s' "$body" | grep -qF "$needle"; then PASS=$((PASS+1)); printf '[PASS] %-46s\n' "$name"
    else FAIL=$((FAIL+1)); printf '[FAIL] %-46s missing=%s\n' "$name" "$needle"; fi
}
status_of() { curl -s --max-time 15 -o /dev/null -w '%{http_code}' "$@"; }
body_of()   { curl -s --max-time 20 "$@"; }
login() {
    curl -s --max-time 10 -c "$TMP/$1.jar" -o /dev/null -X POST \
        -d "username=$1&password=123456" "$BASE/login" >/dev/null
}

echo "=== v3.2 实时屏幕共享与老师端抓拍测试 ==="
echo "BASE=$BASE"

PWD_HASH=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT password FROM user WHERE username='student2'" 2>/dev/null | tr -d '\r')
"$MYSQL_BIN" -u examuser -p123456 -D exam_system -e "
    INSERT INTO user(username,password,real_name,role,class_id,status)
    VALUES('V3_2_STU','$PWD_HASH','实时共享测试考生',3,1,1)
    ON DUPLICATE KEY UPDATE status=1,real_name='实时共享测试考生';
" >/dev/null 2>&1
STU_ID=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT id FROM user WHERE username='V3_2_STU'" 2>/dev/null | tr -d '\r')
"$MYSQL_BIN" -u examuser -p123456 -D exam_system -e "
    DELETE FROM exam_monitor_signal WHERE exam_id=$EXAM AND student_id IN (0,$STU_ID);
    DELETE FROM exam_monitor_capture WHERE exam_id=$EXAM AND student_id=$STU_ID;
    DELETE FROM exam_monitor_share_state WHERE exam_id=$EXAM AND student_id=$STU_ID;
    DELETE FROM exam_rtc_signal WHERE exam_id=$EXAM AND (from_user=$STU_ID OR to_user=$STU_ID);
" >/dev/null 2>&1

login admin; login teacher; login V3_2_STU
A="-b $TMP/admin.jar"; T="-b $TMP/teacher.jar"; S="-b $TMP/V3_2_STU.jar"

# 取一张真实 JPEG 作为实时帧样本
IMG_FILE="$(find "G:/apache-tomcat-9.0.111/webapps/OnlineExamSystem/uploads/captures" -name '*.jpg' 2>/dev/null | head -1)"
if [ -n "$IMG_FILE" ]; then
    FRAME=$(base64 -w0 "$IMG_FILE")
else
    FRAME="/9j/4AAQSkZJRgABAQEAYABgAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwcJC4qIDEiLScpKC4nLy0pISElKzY2NxgZGScfHTU3NTWz/2wBDAQkKCg4NGh0aGh0bGx0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0sK////2gAIAQEAAD8A/wD/2Q=="
fi
CAP_BEFORE=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT COUNT(*) FROM exam_monitor_capture WHERE exam_id=$EXAM AND student_id=$STU_ID" 2>/dev/null | tr -d '\r')

# ---------- 1. 配置与合规 ----------
SIG=$(body_of $S "$BASE/api/student/monitorCapture?action=signal&examId=$EXAM")
contains "学生端返回实时共享模式" '"liveMode":1' "$SIG"
contains "学生端返回实时帧间隔" '"frameSec":1' "$SIG"
contains "学生端返回合规知情同意" '"consentText"' "$SIG"
OV=$(body_of $T "$BASE/api/teacher/monitorCapture?action=overview&examId=$EXAM")
contains "教师端返回抓拍集合与实时配置" '"captures"' "$OV"
check "管理员可查看监控概览" "200" "$(status_of $A "$BASE/api/admin/monitorCapture?action=overview&examId=$EXAM")"
check "学生不可访问教师监控接口" "403" "$(status_of $S "$BASE/api/teacher/monitorCapture?action=overview&examId=$EXAM")"

# ---------- 2. 共享授权状态 ----------
ST=$(body_of $S -X POST -d "action=shareStatus&examId=$EXAM&status=SHARING" "$BASE/api/student/monitorCapture")
contains "共享状态上报成功" '"status":"SHARING"' "$ST"

# ---------- 3. 学生实时帧只进内存，不写抓拍表 ----------
LIVE_PUSH=$(body_of $S -X POST --data-urlencode "action=liveFrame" --data-urlencode "examId=$EXAM" \
    --data-urlencode "imageData=$FRAME" "$BASE/api/student/monitorCapture")
contains "学生实时帧推送成功" '"version"' "$LIVE_PUSH"
LIVE_CODE=$(curl -s --max-time 15 -o "$TMP/live.jpg" -w '%{http_code}' $T \
    "$BASE/api/teacher/monitorCapture?action=liveFrame&examId=$EXAM&studentId=$STU_ID")
check "老师端拉取实时帧 HTTP 200" "200" "$LIVE_CODE"
check "实时帧为 JPEG 图像" "200" "$(printf '%s' "$(head -c 2 "$TMP/live.jpg" | od -An -tx1 | tr -d ' \n')" | grep -qi 'ffd8' && echo 200 || echo 0)"
CAP_AFTER_LIVE=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT COUNT(*) FROM exam_monitor_capture WHERE exam_id=$EXAM AND student_id=$STU_ID" 2>/dev/null | tr -d '\r')
check "实时共享不产生抓拍留痕" "$CAP_BEFORE" "$CAP_AFTER_LIVE"
OV2=$(body_of $T "$BASE/api/teacher/monitorCapture?action=overview&examId=$EXAM")
contains "监控概览包含实时画面版本" '"liveVersion"' "$OV2"
check "学生不可调用老师抓拍接口" "403" "$(status_of $S -X POST -d "action=teacherCapture&examId=$EXAM&studentId=$STU_ID" "$BASE/api/teacher/monitorCapture")"

# ---------- 4. 老师端自行抓拍留痕 ----------
CAP_RES=$(body_of $T -X POST --data-urlencode "action=teacherCapture" --data-urlencode "examId=$EXAM" \
    --data-urlencode "studentId=$STU_ID" --data-urlencode "triggerType=TEACHER" \
    --data-urlencode "imageData=$FRAME" "$BASE/api/teacher/monitorCapture")
contains "老师端抓拍留痕成功" '"captureId"' "$CAP_RES"
CAP_AFTER_SNAP=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT COUNT(*) FROM exam_monitor_capture WHERE exam_id=$EXAM AND student_id=$STU_ID" 2>/dev/null | tr -d '\r')
check "抓拍表仅新增 1 条老师抓拍" "$((CAP_BEFORE + 1))" "$CAP_AFTER_SNAP"
TRIG=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT trigger_type FROM exam_monitor_capture WHERE exam_id=$EXAM AND student_id=$STU_ID ORDER BY id DESC LIMIT 1" 2>/dev/null | tr -d '\r')
check "抓拍触发方式为 TEACHER" "TEACHER" "$TRIG"

# ---------- 5. WebRTC 实时流信令 ----------
OFFER=$(body_of $T -X POST --data-urlencode "action=rtc" --data-urlencode "examId=$EXAM" \
    --data-urlencode "toUser=$STU_ID" --data-urlencode "type=OFFER" \
    --data-urlencode 'payload={"sdp":"v=0\r\n"}' "$BASE/api/teacher/monitorCapture")
contains "老师端下发 OFFER 成功" '"signalId"' "$OFFER"
PULL_S=$(body_of $S "$BASE/api/student/monitorCapture?action=rtcPull&examId=$EXAM&afterId=0")
contains "学生端拉取到 OFFER" '"type":"OFFER"' "$PULL_S"
ANSWER=$(body_of $S -X POST --data-urlencode "action=rtc" --data-urlencode "examId=$EXAM" \
    --data-urlencode "toUser=2" --data-urlencode "type=ANSWER" \
    --data-urlencode 'payload={"sdp":"v=0\r\n"}' "$BASE/api/student/monitorCapture")
contains "学生端回 ANSWER 成功" '"signalId"' "$ANSWER"
PULL_T=$(body_of $T "$BASE/api/teacher/monitorCapture?action=rtcPull&examId=$EXAM&afterId=0")
contains "老师端拉取到 ANSWER" '"type":"ANSWER"' "$PULL_T"

# ---------- 6. 指令边界 ----------
check "拒绝旧版学生端抓拍指令" "400" "$(status_of $T -X POST -d "action=signal&examId=$EXAM&studentId=$STU_ID&cmd=CAPTURE_NOW" "$BASE/api/teacher/monitorCapture")"
REQ=$(body_of $T -X POST -d "action=signal&examId=$EXAM&studentId=$STU_ID&cmd=REQUEST_SHARE" "$BASE/api/teacher/monitorCapture")
contains "请求实时共享指令正常" '"signalId"' "$REQ"

# ---------- 7. 停止共享后实时帧清空 ----------
STOP=$(body_of $S -X POST -d "action=shareStatus&examId=$EXAM&status=STOPPED" "$BASE/api/student/monitorCapture")
contains "停止共享状态成功" '"status":"STOPPED"' "$STOP"
check "停止共享后实时帧不可用" "404" "$(status_of $T "$BASE/api/teacher/monitorCapture?action=liveFrame&examId=$EXAM&studentId=$STU_ID")"

# ---------- 清理 ----------
"$MYSQL_BIN" -u examuser -p123456 -D exam_system -e "
    DELETE FROM exam_monitor_signal WHERE exam_id=$EXAM AND student_id=$STU_ID;
    DELETE FROM exam_monitor_share_state WHERE exam_id=$EXAM AND student_id=$STU_ID;
    DELETE FROM exam_rtc_signal WHERE exam_id=$EXAM AND (from_user=$STU_ID OR to_user=$STU_ID);
    DELETE FROM exam_monitor_capture WHERE exam_id=$EXAM AND student_id=$STU_ID;
    DELETE FROM exam_audit_event WHERE exam_id=$EXAM AND student_id=$STU_ID;
    DELETE FROM user WHERE id=$STU_ID;
" >/dev/null 2>&1
rm -rf "G:/apache-tomcat-9.0.111/webapps/OnlineExamSystem/uploads/captures/e$EXAM/s$STU_ID"

echo "=== 结果：PASS=$PASS FAIL=$FAIL ==="
[ "$FAIL" -eq 0 ]
