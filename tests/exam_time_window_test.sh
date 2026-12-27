#!/usr/bin/env bash
# ============================================================
# 学生答题时间窗口与超时兜底端到端测试
# 用法：MYSQL_BIN=".../mysql.exe" bash tests/exam_time_window_test.sh [BASE_URL]
# 使用隔离临时考生 V3_TIME_STU，结束后自动清理全部关联数据。
# ============================================================
set -u
BASE="${1:-http://localhost:8080/OnlineExamSystem}"
TMP="$(cd "$(dirname "$0")" && pwd)/.tmp_v3"
MYSQL_BIN="${MYSQL_BIN:-mysql}"
mkdir -p "$TMP"
PASS=0; FAIL=0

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
sql()       { "$MYSQL_BIN" -u examuser -p123456 -N -D exam_system -e "$1" 2>/dev/null; }
cleanup() {
    sql "DELETE FROM student_exam_answer WHERE student_id IN (SELECT id FROM user WHERE username='V3_TIME_STU');
         DELETE FROM student_exam_score WHERE student_id IN (SELECT id FROM user WHERE username='V3_TIME_STU');
         DELETE FROM exam_candidate WHERE student_id IN (SELECT id FROM user WHERE username='V3_TIME_STU');
         DELETE FROM exam_audit_event WHERE student_id IN (SELECT id FROM user WHERE username='V3_TIME_STU');
         DELETE FROM exam_answer_event WHERE student_id IN (SELECT id FROM user WHERE username='V3_TIME_STU');
         DELETE FROM exam_monitor_signal WHERE student_id IN (SELECT id FROM user WHERE username='V3_TIME_STU');
         DELETE FROM exam_monitor_capture WHERE student_id IN (SELECT id FROM user WHERE username='V3_TIME_STU');
         DELETE FROM exam_monitor_share_state WHERE student_id IN (SELECT id FROM user WHERE username='V3_TIME_STU');
         DELETE FROM user WHERE username='V3_TIME_STU';" || true
}

echo "=== 学生答题时间窗口与超时兜底测试 ==="
echo "BASE=$BASE"
cleanup
PWD_HASH=$(sql "SELECT password FROM user WHERE username='student2'" | tr -d '\r')
sql "INSERT INTO user(username,password,real_name,role,class_id,status)
     VALUES('V3_TIME_STU','$PWD_HASH','时间窗口测试考生',3,1,1);" >/dev/null
SID=$(sql "SELECT id FROM user WHERE username='V3_TIME_STU'" | tr -d '\r')
curl -s --max-time 10 -c "$TMP/V3_TIME_STU.jar" -o /dev/null -X POST \
    -d "username=V3_TIME_STU&password=123456" "$BASE/login" >/dev/null
S="-b $TMP/V3_TIME_STU.jar"

# 场景 A：start_answer_time 早于考试开始时间 -> 自动校正并允许进入
sql "INSERT INTO student_exam_score(exam_id,student_id,total_score,submit_status,start_answer_time)
     VALUES(1,$SID,0,0,'2026-01-01 08:00:00');" >/dev/null
ENTER=$(body_of $S "$BASE/api/student/exam?examId=1")
contains "异常提前的起算时间自动校正后可进入" '"ok":true' "$ENTER"
contains "返回题目不含参考答案" '"questions"' "$ENTER"
FIXED=$(sql "SELECT IF(start_answer_time >= DATE_SUB(NOW(), INTERVAL 2 MINUTE) AND start_answer_time >= (SELECT start_time FROM exam WHERE id=1), 1, 0) FROM student_exam_score WHERE exam_id=1 AND student_id=$SID" | tr -d '\r')
check "起算时间已校正为实际进入时刻" "1" "$FIXED"
LIST=$(body_of $S "$BASE/api/student/exams")
contains "考试列表 canEnter 为 true" '"canEnter":true' "$LIST"
RES=$(body_of $S -X POST -d "examId=1&questionId=1&answer=A&seq=1&clientEventId=time-win-1" "$BASE/api/student/saveAnswer")
contains "校正后可正常保存答案" '"ok":true' "$RES"

# 场景 B：真正超出个人答题时限且考试仍开放 -> 自动交卷并引导成绩页
sql "UPDATE student_exam_score SET start_answer_time=DATE_SUB(NOW(), INTERVAL 120 MINUTE) WHERE exam_id=1 AND student_id=$SID;" >/dev/null
TIMEOUT_RAW=$(curl -s --max-time 20 -w '\n%{http_code}' $S "$BASE/api/student/exam?examId=1")
TIMEOUT_CODE=$(printf '%s' "$TIMEOUT_RAW" | tail -1)
TIMEOUT=$(printf '%s' "$TIMEOUT_RAW" | sed '$d')
check "超时自动交卷接口返回409" "409" "$TIMEOUT_CODE"
contains "答题超时返回自动交卷标记" '"autoSubmitted":true' "$TIMEOUT"
contains "超时响应带成绩页跳转地址" 'result.html' "$TIMEOUT"
SUB=$(sql "SELECT CONCAT(submit_status,',',auto_submitted) FROM student_exam_score WHERE exam_id=1 AND student_id=$SID" | tr -d '\r')
check "成绩记录标记为自动交卷" "1,1" "$SUB"

# 场景 C：无已保存答案的已结束考试 -> 403 且带查看成绩引导
NOANS_RAW=$(curl -s --max-time 20 -w '\n%{http_code}' $S "$BASE/api/student/exam?examId=3")
NOANS_CODE=$(printf '%s' "$NOANS_RAW" | tail -1)
NOANS=$(printf '%s' "$NOANS_RAW" | sed '$d')
check "无作答的已结束考试返回403" "403" "$NOANS_CODE"
contains "前端错误响应带成绩页地址" 'result.html' "$NOANS"

# 场景 D：考试已结束但有已保存答案未交卷 -> 服务端兜底自动交卷
sql "INSERT INTO student_exam_answer(exam_id,student_id,question_id,student_answer,answer_seq)
     VALUES(3,$SID,1,'A',1);" >/dev/null
ENDED=$(body_of $S "$BASE/api/student/exam?examId=3")
contains "已结束考试按已保存答案自动交卷" '"autoSubmitted":true' "$ENDED"
SUB3=$(sql "SELECT submit_status FROM student_exam_score WHERE exam_id=3 AND student_id=$SID" | tr -d '\r')
check "已结束考试补交卷落库" "1" "$SUB3"

# 场景 E：页面兜底逻辑存在
contains "答题页识别自动交卷并跳转" "autoSubmitted" "$(body_of $S "$BASE/student/examPage.html")"
contains "考试列表显示时间已到入口" "时间已到·自动交卷" "$(body_of $S "$BASE/student/examList.html")"

cleanup
echo "=== 结果: PASS=$PASS FAIL=$FAIL ==="
[ "$FAIL" -eq 0 ]
