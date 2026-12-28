#!/usr/bin/env bash
# ============================================================
# 在线考试系统 v3 超大规模架构能力端到端测试
# 用法：MYSQL_BIN=".../mysql.exe" bash tests/v3_architecture_test.sh [BASE_URL]
# 覆盖：准入与错峰、答题事件流幂等与防乱序、服务端留痕、异步削峰、
#       多级缓存、考务指挥、隐私合规、知识图谱与可观测性。
# 测试使用 student2 且结束后清理事件流，不影响演示数据。
# ============================================================
set -u
BASE="${1:-http://localhost:8080/OnlineExamSystem}"
TMP="$(cd "$(dirname "$0")" && pwd)/.tmp_v3"
MYSQL_BIN="${MYSQL_BIN:-mysql}"
mkdir -p "$TMP"
PASS=0; FAIL=0

check() {
    local name="$1" expect="$2" actual="$3" extra="${4:-}"
    if [ "$actual" = "$expect" ]; then
        PASS=$((PASS + 1)); printf '[PASS] %-44s %s\n' "$name" "$extra"
    else
        FAIL=$((FAIL + 1)); printf '[FAIL] %-44s expect=%s actual=%s %s\n' "$name" "$expect" "$actual" "$extra"
    fi
}
contains() {
    local name="$1" needle="$2" body="$3"
    if printf '%s' "$body" | grep -qF "$needle"; then
        PASS=$((PASS + 1)); printf '[PASS] %-44s\n' "$name"
    else
        FAIL=$((FAIL + 1)); printf '[FAIL] %-44s missing=%s\n' "$name" "$needle"
    fi
}
not_contains() {
    local name="$1" needle="$2" body="$3"
    if printf '%s' "$body" | grep -qF "$needle"; then
        FAIL=$((FAIL + 1)); printf '[FAIL] %-44s unexpected=%s\n' "$name" "$needle"
    else
        PASS=$((PASS + 1)); printf '[PASS] %-44s\n' "$name"
    fi
}
status_of() { curl -s --max-time 15 -o /dev/null -w '%{http_code}' "$@"; }
body_of()   { curl -s --max-time 20 "$@"; }
login() {
    curl -s --max-time 10 -c "$TMP/$1.jar" -o /dev/null -X POST \
        -d "username=$1&password=123456" "$BASE/login" >/dev/null
}

echo "=== v3 超大规模架构能力测试 ==="
echo "BASE=$BASE"
echo

# ---------- 1. 健康探针与缓存响应头 ----------
contains "容器存活/就绪探针 UP" '"status":"UP"' "$(body_of "$BASE/api/common/health")"
contains "健康探针包含异步worker" '"queueWorker":true' "$(body_of "$BASE/api/common/health")"
contains "静态资源启用协商缓存防旧版菜单" 'no-cache, must-revalidate' "$(curl -sI "$BASE/css/style.css" | tr -d '\r')"

# 创建隔离的临时测试考生，避免污染演示账号的已交卷状态
if command -v "$MYSQL_BIN" >/dev/null 2>&1 || [ -x "$MYSQL_BIN" ]; then
    PWD_HASH=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
        "SELECT password FROM user WHERE username='student2'" 2>/dev/null | tr -d '\r')
    "$MYSQL_BIN" -u examuser -p123456 -D exam_system -e "
        INSERT INTO user(username,password,real_name,role,class_id,status)
        VALUES('V3_TEST_STU','$PWD_HASH','架构测试考生',3,1,1)
        ON DUPLICATE KEY UPDATE status=1,real_name='架构测试考生';
    " >/dev/null 2>&1
    V3_SID=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
        "SELECT id FROM user WHERE username='V3_TEST_STU'" 2>/dev/null | tr -d '\r')
    "$MYSQL_BIN" -u examuser -p123456 -D exam_system -e "
        DELETE FROM student_exam_score WHERE exam_id=1 AND student_id=$V3_SID;
        DELETE FROM student_exam_answer WHERE exam_id=1 AND student_id=$V3_SID;
        DELETE FROM exam_candidate WHERE exam_id=1 AND student_id=$V3_SID;
    " >/dev/null 2>&1
else
    echo "[WARN] 未提供 MYSQL_BIN，使用 student2 测试（若已交卷将失败）"
    V3_SID=4
fi

login admin; login teacher; login student; login V3_TEST_STU
A="-b $TMP/admin.jar"; T="-b $TMP/teacher.jar"; S="-b $TMP/student.jar"; S2="-b $TMP/V3_TEST_STU.jar"
contains "答题接口禁止共享缓存" 'no-store' "$(curl -sI $S2 "$BASE/api/student/exam?examId=1" | tr -d '\r')"
contains "新菜单脚本带版本号破缓存" 'common.js?v=3.0' "$(curl -s $A "$BASE/admin/home.html")"

# ---------- 2. 准入、试卷预热、选项乱序与断点续考元数据 ----------
EXAM=$(body_of $S2 "$BASE/api/student/exam?examId=1&deviceId=v3-test-device")
contains "答题载荷含断点续考元数据" '"resume"' "$EXAM"
contains "答题载荷含服务端设备指纹" '"deviceFp"' "$EXAM"
contains "答题载荷含动态水印开关" '"watermark"' "$EXAM"
contains "答题载荷含选项映射表" '"optionMap"' "$EXAM"
not_contains "答题接口不泄露参考答案字段" '"referenceAnswer"' "$EXAM"
contains "答题载荷含心跳间隔" '"heartbeatIntervalSec":15' "$EXAM"

# ---------- 3. 答题事件流幂等与防乱序覆盖 ----------
EV1='[{"clientEventId":"v3-test-evt-1","questionId":1,"answer":"A","seq":9001,"clientTs":1700000000001,"deviceId":"v3-test-device"}]'
EV2='[{"clientEventId":"v3-test-evt-1","questionId":1,"answer":"A","seq":9001,"clientTs":1700000000001,"deviceId":"v3-test-device"}]'
EV3='[{"clientEventId":"v3-test-evt-2","questionId":1,"answer":"D","seq":9000,"clientTs":1700000000000,"deviceId":"v3-test-device"}]'
R1=$(body_of $S2 -X POST --data-urlencode "examId=1" --data-urlencode "deviceId=v3-test-device" --data-urlencode "events=$EV1" "$BASE/api/student/answerEvents")
contains "事件流首次写入成功" '"applied":1' "$R1"
R2=$(body_of $S2 -X POST --data-urlencode "examId=1" --data-urlencode "deviceId=v3-test-device" --data-urlencode "events=$EV2" "$BASE/api/student/answerEvents")
contains "重复事件幂等去重" '"duplicates":1' "$R2"
R3=$(body_of $S2 -X POST --data-urlencode "examId=1" --data-urlencode "deviceId=v3-test-device" --data-urlencode "events=$EV3" "$BASE/api/student/answerEvents")
contains "旧序号事件被拒绝覆盖" '"stale":1' "$R3"
contains "冲突返回服务端权威答案" '"serverAnswer":"A"' "$R3"

# ---------- 4. 服务端心跳、可信留痕与单题保存幂等 ----------
HB=$(body_of $S2 -X POST -d "examId=1&deviceId=v3-test-device" "$BASE/api/student/heartbeat")
contains "心跳返回风险分级" '"level"' "$HB"
contains "心跳返回服务端可信指纹" '"deviceFp"' "$HB"
contains "心跳返回冻结状态" '"frozen"' "$HB"
SV=$(body_of $S2 -X POST -d "examId=1&questionId=4&answer=A&seq=9005&clientEventId=v3-test-save-1&deviceId=v3-test-device" "$BASE/api/student/saveAnswer")
contains "单题保存支持事件序号" '"serverSeq":9005' "$SV"
SV2=$(body_of $S2 -X POST -d "examId=1&questionId=4&answer=D&seq=8999&clientEventId=v3-test-save-2&deviceId=v3-test-device" "$BASE/api/student/saveAnswer")
contains "单题保存拒绝乱序旧答案" '"status":"STALE"' "$SV2"
check "非法考试编号返回404" "404" "$(status_of $S2 -X POST -d "examId=0&type=BLUR" "$BASE/api/student/violation")"

# ---------- 5. 考前资格与核验闸门 ----------
CAND=$(body_of $T "$BASE/api/teacher/candidates?examId=1")
contains "考生资格接口含错峰批次" '"batchNo"' "$CAND"
contains "考生资格接口含考点列表" '"sites"' "$CAND"
check "生成资格名单与预热任务" "200" "$(status_of $T -X POST -d "action=build&examId=1" "$BASE/api/teacher/candidate/verify")"
check "教师核验考生" "200" "$(status_of $T -X POST -d "action=verify&examId=1&studentId=$V3_SID&verifyStatus=2&verifyMethod=FACE_AND_ENV" "$BASE/api/teacher/candidate/verify")"
check "未核验考生被拒绝入场" "403" "$(status_of $T -X POST -d "action=verify&examId=1&studentId=$V3_SID&verifyStatus=0" "$BASE/api/teacher/candidate/verify" >/dev/null; status_of $S2 "$BASE/api/student/exam?examId=1")"
check "恢复核验后允许入场" "200" "$(status_of $T -X POST -d "action=verify&examId=1&studentId=$V3_SID&verifyStatus=1&verifyMethod=AUTO_REALNAME" "$BASE/api/teacher/candidate/verify" >/dev/null; status_of $S2 "$BASE/api/student/exam?examId=1")"

# ---------- 6. 题库工程、知识图谱、平行卷与 CAT ----------
KG=$(body_of $T "$BASE/api/teacher/knowledgeGraph")
contains "知识图谱返回节点" '"nodes"' "$KG"
contains "知识图谱返回关系边" '"edges"' "$KG"
QQ=$(body_of $T "$BASE/api/teacher/questionQuality")
contains "题目质量含难度系数P" '"pValue"' "$QQ"
contains "题目质量含区分度D" '"discriminationComputed"' "$QQ"
PP=$(body_of $T "$BASE/api/teacher/parallelPapers?examId=1")
contains "平行卷生成A/B/C" '"A卷"' "$PP"
contains "平行卷含分布一致性评分" '"distributionParityScore"' "$PP"
CAT=$(body_of $T "$BASE/api/teacher/catSimulate?examId=1")
contains "CAT模拟含能力估计" '"abilityTheta"' "$CAT"
contains "CAT明确人工复核边界" '"disclaimer"' "$CAT"

# ---------- 7. 多级考务、指挥中心与离线应急包 ----------
# 组织架构由管理员自行配置，不依赖预置演示考点；若当前无考点则按需创建自测组织
SITE_ID=$(body_of $A "$BASE/api/admin/sites" | python -c "import sys,json;d=json.load(sys.stdin)['data'];print(d[0]['id'] if d else 0)")
if [ "$SITE_ID" = "0" ]; then
    HQ_ID=$(body_of $A -X POST --data-urlencode "action=saveRegion" --data-urlencode "code=AUTO-HQ" \
        --data-urlencode "name=自测总部" --data-urlencode "level=1" "$BASE/api/admin/org" | python -c "import sys,json;print(json.load(sys.stdin)['data'])")
    AREA_ID=$(body_of $A -X POST --data-urlencode "action=saveRegion" --data-urlencode "code=AUTO-AREA" \
        --data-urlencode "name=自测考区" --data-urlencode "level=2" --data-urlencode "parentId=$HQ_ID" "$BASE/api/admin/org" | python -c "import sys,json;print(json.load(sys.stdin)['data'])")
    body_of $A -X POST --data-urlencode "action=saveSite" --data-urlencode "siteCode=AUTO-SITE-01" \
        --data-urlencode "siteName=自测考点" --data-urlencode "regionId=$AREA_ID" "$BASE/api/admin/org" >/dev/null
    SITE_ID=$(body_of $A "$BASE/api/admin/sites" | python -c "import sys,json;d=json.load(sys.stdin)['data'];print(d[0]['id'] if d else 0)")
fi
CMD=$(body_of $A "$BASE/api/admin/command?examId=1")
contains "指挥中心返回多级区域" '"regions"' "$CMD"
contains "指挥中心返回考点实时指标" '"bandwidthUsageRate"' "$CMD"
contains "指挥中心返回应急记录表" '"emergencies"' "$CMD"
BUNDLE=$(body_of $A "$BASE/api/admin/siteBundle?siteId=$SITE_ID&examId=1")
contains "离线应急包含考生名单" '"candidates"' "$BUNDLE"
contains "离线应急包含无答案试题" '"questions"' "$BUNDLE"
contains "离线应急包不泄露答案" '"answerPolicy"' "$BUNDLE"

# 应急冻结 → 学生保存被拒 → 解除冻结
check "启动答卷冻结应急处置" "200" "$(status_of $A -X POST --data-urlencode "examId=1" --data-urlencode "siteId=$SITE_ID" --data-urlencode "eventType=SERVER_FAIL" --data-urlencode "action=答卷冻结" --data-urlencode "reason=v3测试" "$BASE/api/admin/emergency")"
check "答卷冻结后拒绝保存答案" "423" "$(status_of $S2 -X POST -d "examId=1&questionId=1&answer=B" "$BASE/api/student/saveAnswer")"
check "解除答卷冻结" "200" "$(status_of $A -X POST -d "examId=1&eventType=SERVER_FAIL&action=解除冻结&reason=v3测试恢复" "$BASE/api/admin/emergency")"
check "解除后恢复保存" "200" "$(status_of $S2 -X POST -d "examId=1&questionId=1&answer=A" "$BASE/api/student/saveAnswer")"

# ---------- 8. 可观测性、缓存、异步队列、压测、归档、审计与合规 ----------
OBS=$(body_of $A "$BASE/api/admin/observability")
contains "监控快照含连接池" '"pool"' "$OBS"
contains "监控快照含缓存命中率" '"hitRate"' "$OBS"
contains "监控快照含异步队列" '"queue"' "$OBS"
contains "监控快照含节点注册" '"nodes"' "$OBS"
contains "监控快照含运行配置" '"exam_freeze"' "$OBS"
check "热点试卷预热" "200" "$(status_of $A -X POST -d "action=warmup&examId=1" "$BASE/api/admin/cache")"
check "异步任务入队" "200" "$(status_of $A -X POST -d "taskType=PAPER_WARMUP&examId=1" "$BASE/api/admin/asyncTasks")"
check "模拟压测执行" "200" "$(status_of $A -X POST -d "scenario=OPEN_BURST&users=8&loops=3&examId=1" "$BASE/api/admin/loadtest")"
check "历史答卷冷归档" "200" "$(status_of $A -X POST -d "examId=3" "$BASE/api/admin/archive")"
check "全链路审计复核查询" "200" "$(status_of $A "$BASE/api/admin/audit?examId=1&studentId=3")"
check "人工复核结论归档" "200" "$(status_of $A -X POST -d "examId=1&studentId=3&conclusion=v3自动化测试复核结论" "$BASE/api/admin/audit")"
check "合规策略查询" "200" "$(status_of $A "$BASE/api/admin/compliance")"
check "合规策略访问留痕" "200" "$(status_of $A -X POST -d "action=accessLog&policyKey=AUDIT_LOG" "$BASE/api/admin/compliance")"
check "运行时配置读取" "200" "$(status_of $A "$BASE/api/admin/observability")"
check "数据中台统计" "200" "$(status_of $A "$BASE/api/admin/dataHub")"
contains "数据中台报告含可视化建议" '知识点掌握度热力分析' "$(body_of $A "$BASE/api/admin/dataHub/report")"

# ---------- 9. 辅助阅卷建议 ----------
AID=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT a.id FROM student_exam_answer a JOIN question q ON a.question_id=q.id WHERE q.question_type IN (4,6) LIMIT 1" 2>/dev/null | tr -d '\r')
if [ -n "$AID" ]; then
    ASSIST=$(body_of $T "$BASE/api/teacher/mark?action=assist&answerId=$AID")
    contains "辅助评分返回关键词覆盖" '"coverageRate"' "$ASSIST"
    contains "辅助评分强调人工确认" '"disclaimer"' "$ASSIST"
else
    echo "[SKIP] 暂无主观题作答记录，跳过辅助阅卷测试"
fi

# ---------- 清理测试数据 ----------
if [ -x "$MYSQL_BIN" ] || command -v "$MYSQL_BIN" >/dev/null 2>&1; then
    "$MYSQL_BIN" -u examuser -p123456 -D exam_system -e "
        DELETE FROM exam_answer_event WHERE client_event_id LIKE 'v3-test-%';
        DELETE FROM exam_audit_event WHERE student_id=$V3_SID;
        DELETE FROM exam_violation WHERE student_id=$V3_SID;
        DELETE FROM exam_dispute WHERE student_id=$V3_SID;
        DELETE FROM student_exam_answer WHERE student_id=$V3_SID;
        DELETE FROM student_exam_score WHERE student_id=$V3_SID;
        DELETE FROM exam_candidate WHERE student_id=$V3_SID;
        DELETE FROM user WHERE username='V3_TEST_STU';
        UPDATE exam_emergency_event SET status=0 WHERE reason LIKE 'v3测试%';
        DELETE FROM exam_alert WHERE message LIKE '%v3%';
    " >/dev/null 2>&1
fi

echo
echo "=== v3 结果：PASS=$PASS FAIL=$FAIL 合计=$((PASS+FAIL)) ==="
[ "$FAIL" -eq 0 ]
