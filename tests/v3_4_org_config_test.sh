#!/usr/bin/env bash
# ============================================================
# 在线考试系统 v3.4 组织架构自配与指挥处置端到端测试
# 用法：bash tests/v3_4_org_config_test.sh [BASE_URL]
# 覆盖：管理员自行配置总部/考区/考点、层级与删除保护、指挥中心动态统计、
#       真实延时/备用考场迁移/答卷冻结/解除冻结/离线应急包、审计哈希链。
# 不依赖任何预置演示组织；测试结束清理自身创建的组织与应急记录。
# ============================================================
set -u
BASE="${1:-http://localhost:8080/OnlineExamSystem}"
TMP="$(cd "$(dirname "$0")" && pwd)/.tmp_v34"
MYSQL_BIN="${MYSQL_BIN:-G:/mysqlchucun/MySQL57/bin/mysql.exe}"
mkdir -p "$TMP"
PASS=0; FAIL=0

check() {
    local name="$1" expect="$2" actual="$3" extra="${4:-}"
    if [ "$actual" = "$expect" ]; then
        PASS=$((PASS + 1)); printf '[PASS] %-46s %s\n' "$name" "$extra"
    else
        FAIL=$((FAIL + 1)); printf '[FAIL] %-46s expect=%s actual=%s %s\n' "$name" "$expect" "$actual" "$extra"
    fi
}
contains() {
    local name="$1" needle="$2" body="$3"
    if printf '%s' "$body" | grep -qF "$needle"; then
        PASS=$((PASS + 1)); printf '[PASS] %s\n' "$name"
    else
        FAIL=$((FAIL + 1)); printf '[FAIL] %s missing=%s\n' "$name" "$needle"
    fi
}
not_contains() {
    local name="$1" needle="$2" body="$3"
    if printf '%s' "$body" | grep -qF "$needle"; then
        FAIL=$((FAIL + 1)); printf '[FAIL] %s unexpected=%s\n' "$name" "$needle"
    else
        PASS=$((PASS + 1)); printf '[PASS] %s\n' "$name"
    fi
}
status_of() { curl -s --max-time 15 -o /dev/null -w '%{http_code}' "$@"; }
body_of()   { curl -s --max-time 20 "$@"; }
login() {
    curl -s --max-time 10 -c "$TMP/$1.jar" -o /dev/null -X POST \
        -d "username=$1&password=123456" "$BASE/login" >/dev/null
}
api() { body_of -b "$TMP/admin.jar" "$@"; }

echo "=== v3.4 组织架构自配与指挥处置测试 ==="
echo "BASE=$BASE"
echo
login admin; login student2
A="-b $TMP/admin.jar"

# ---------- 1. 管理员自行配置总部—考区—考点 ----------
HQ=$(api -X POST --data-urlencode "action=saveRegion" --data-urlencode "code=T34-HQ" \
    --data-urlencode "name=测试总部" --data-urlencode "level=1" --data-urlencode "manager=测试考务办" "$BASE/api/admin/org")
contains "新增总部成功" '"ok":true' "$HQ"
HQ_ID=$(printf '%s' "$HQ" | python -c "import sys,json;print(json.load(sys.stdin)['data'])")

BAD=$(api -X POST --data-urlencode "action=saveRegion" --data-urlencode "code=T34-AREA" \
    --data-urlencode "name=测试考区" --data-urlencode "level=2" "$BASE/api/admin/org")
check "考区未选总部被拒绝" "400" "$(printf '%s' "$BAD" | python -c "import sys,json;print(json.load(sys.stdin)['code'])")"

AREA=$(api -X POST --data-urlencode "action=saveRegion" --data-urlencode "code=T34-AREA" \
    --data-urlencode "name=测试考区" --data-urlencode "level=2" --data-urlencode "parentId=$HQ_ID" "$BASE/api/admin/org")
contains "新增考区成功" '"ok":true' "$AREA"
AREA_ID=$(printf '%s' "$AREA" | python -c "import sys,json;print(json.load(sys.stdin)['data'])")

BAD_SITE=$(api -X POST --data-urlencode "action=saveSite" --data-urlencode "siteCode=T34-SITE-A" \
    --data-urlencode "siteName=测试考点A" --data-urlencode "regionId=$HQ_ID" "$BASE/api/admin/org")
check "考点挂到总部被拒绝" "400" "$(printf '%s' "$BAD_SITE" | python -c "import sys,json;print(json.load(sys.stdin)['code'])")"

SITE_A=$(api -X POST --data-urlencode "action=saveSite" --data-urlencode "siteCode=T34-SITE-A" \
    --data-urlencode "siteName=测试考点A" --data-urlencode "regionId=$AREA_ID" \
    --data-urlencode "capacity=60" --data-urlencode "bandwidthMbps=50" "$BASE/api/admin/org")
contains "新增考点A成功" '"ok":true' "$SITE_A"
SITE_B=$(api -X POST --data-urlencode "action=saveSite" --data-urlencode "siteCode=T34-SITE-B" \
    --data-urlencode "siteName=测试考点B" --data-urlencode "regionId=$AREA_ID" \
    --data-urlencode "capacity=80" --data-urlencode "bandwidthMbps=60" "$BASE/api/admin/org")
contains "新增考点B成功" '"ok":true' "$SITE_B"

ORG=$(api "$BASE/api/admin/org")
contains "组织树包含总部与考区" '"T34-HQ"' "$ORG"
contains "组织树包含考区" '"T34-AREA"' "$ORG"
contains "组织树包含考点" '"T34-SITE-A"' "$ORG"
contains "审计链记录组织配置" '"ORG_SITE_SAVE"' "$(api "$BASE/api/admin/privacyCenter")"

DEL_HQ=$(api -X POST -d "action=deleteRegion&id=$HQ_ID" "$BASE/api/admin/org")
check "有下级考区时禁止删除总部" "400" "$(printf '%s' "$DEL_HQ" | python -c "import sys,json;print(json.load(sys.stdin)['code'])")"

# ---------- 2. 动态组织统计与真实可执行处置 ----------
IDS=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT id,site_id FROM exam_candidate WHERE exam_id=1 ORDER BY id LIMIT 2" 2>/dev/null | tr -d '\r')
STU1=$(printf '%s' "$IDS" | sed -n '1p' | cut -f1); OLD1=$(printf '%s' "$IDS" | sed -n '1p' | cut -f2)
STU2=$(printf '%s' "$IDS" | sed -n '2p' | cut -f1); OLD2=$(printf '%s' "$IDS" | sed -n '2p' | cut -f2)
if [ "$OLD1" = "NULL" ] || [ -z "$OLD1" ]; then OLD1=0; fi
if [ "$OLD2" = "NULL" ] || [ -z "$OLD2" ]; then OLD2=0; fi
SITE_A_ID=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT id FROM exam_site WHERE site_code='T34-SITE-A'" 2>/dev/null | tr -d '\r')
SITE_B_ID=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT id FROM exam_site WHERE site_code='T34-SITE-B'" 2>/dev/null | tr -d '\r')
"$MYSQL_BIN" -u examuser -p123456 -D exam_system -e \
    "UPDATE exam_candidate SET site_id=$SITE_A_ID WHERE id IN ($STU1,$STU2)" 2>/dev/null

CMD=$(api "$BASE/api/admin/command?examId=1")
contains "指挥中心按配置统计总部" '"headquarters":' "$CMD"
contains "指挥中心包含在线与风险口径" '"usedBandwidthMbps"' "$CMD"
contains "指挥中心返回配置的考点A" '"T34-SITE-A"' "$CMD"

BEFORE_END=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT end_time FROM exam WHERE id=1" 2>/dev/null | tr -d '\r')
DELAY=$(api -X POST --data-urlencode "action=延时" --data-urlencode "examId=1" \
    --data-urlencode "siteId=$SITE_A_ID" --data-urlencode "eventType=NET_DOWN" \
    --data-urlencode "delayMinutes=10" --data-urlencode "reason=v3.4自测延时" "$BASE/api/admin/emergency")
contains "延时处置真实执行" '"ok":true' "$DELAY"
AFTER_END=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT end_time FROM exam WHERE id=1" 2>/dev/null | tr -d '\r')
check "考试结束时间真实顺延" "1" "$([ "$BEFORE_END" != "$AFTER_END" ] && echo 1 || echo 0)"

BAD_MIG=$(api -X POST --data-urlencode "action=启用备用考场" --data-urlencode "examId=1" \
    --data-urlencode "siteId=$SITE_A_ID" --data-urlencode "eventType=NET_DOWN" "$BASE/api/admin/emergency")
check "未选迁移目标考点被拒绝" "400" "$(printf '%s' "$BAD_MIG" | python -c "import sys,json;print(json.load(sys.stdin)['code'])")"

MIG=$(api -X POST --data-urlencode "action=启用备用考场" --data-urlencode "examId=1" \
    --data-urlencode "siteId=$SITE_A_ID" --data-urlencode "targetSiteId=$SITE_B_ID" \
    --data-urlencode "eventType=NET_DOWN" --data-urlencode "reason=v3.4自测迁移" "$BASE/api/admin/emergency")
contains "备用考场迁移真实执行" '"ok":true' "$MIG"
MOVED=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT COUNT(*) FROM exam_candidate WHERE exam_id=1 AND site_id=$SITE_B_ID" 2>/dev/null | tr -d '\r')
check "考生考点已真实迁移" "1" "$([ "$MOVED" -ge 2 ] && echo 1 || echo 0)"

FREEZE=$(api -X POST --data-urlencode "action=答卷冻结" --data-urlencode "examId=1" \
    --data-urlencode "siteId=$SITE_B_ID" --data-urlencode "eventType=SERVER_FAIL" \
    --data-urlencode "reason=v3.4自测冻结" "$BASE/api/admin/emergency")
contains "答卷冻结生效" '"ok":true' "$FREEZE"
check "冻结后学生保存被423阻断" "423" "$(status_of -b "$TMP/student2.jar" -X POST -d "examId=1&questionId=1&answer=B" "$BASE/api/student/saveAnswer")"
UNFREEZE=$(api -X POST --data-urlencode "action=解除冻结" --data-urlencode "examId=1" \
    --data-urlencode "eventType=SERVER_FAIL" --data-urlencode "reason=v3.4自测解除" "$BASE/api/admin/emergency")
contains "解除冻结生效" '"ok":true' "$UNFREEZE"
CODE_AFTER=$(status_of -b "$TMP/student2.jar" -X POST -d "examId=1&questionId=1&answer=A" "$BASE/api/student/saveAnswer")
check "解除后不再423阻断" "1" "$([ "$CODE_AFTER" != "423" ] && echo 1 || echo 0)"

BUNDLE=$(api "$BASE/api/admin/siteBundle?siteId=$SITE_B_ID&examId=1")
contains "离线应急包包含考生" '"candidates"' "$BUNDLE"
contains "离线应急包包含无答案试题" '"questions"' "$BUNDLE"
contains "离线应急包声明不含答案" '"answerPolicy"' "$BUNDLE"
not_contains "离线应急包不含参考答案字段" '"correct_answer"' "$BUNDLE"

CHAIN=$(api -X POST -d "action=verifyChain" "$BASE/api/admin/privacyCenter")
contains "只追加哈希链完整" '"ok":true' "$CHAIN"
contains "组织与处置进入审计链" '"EMERGENCY_ACTION"' "$(api "$BASE/api/admin/privacyCenter")"

# ---------- 3. 清理测试组织与临时数据 ----------
"$MYSQL_BIN" -u examuser -p123456 -D exam_system -e "
UPDATE exam SET end_time='$BEFORE_END' WHERE id=1;
DELETE FROM exam_emergency_event WHERE reason LIKE 'v3.4自测%';
UPDATE exam_candidate SET site_id=NULLIF('$OLD1','0') WHERE id=$STU1;
UPDATE exam_candidate SET site_id=NULLIF('$OLD2','0') WHERE id=$STU2;
" 2>/dev/null
DEL_SA=$(api -X POST -d "action=deleteSite&id=$SITE_A_ID" "$BASE/api/admin/org")
contains "无引用后可删除测试考点A" '"ok":true' "$DEL_SA"
DEL_SB=$(api -X POST -d "action=deleteSite&id=$SITE_B_ID" "$BASE/api/admin/org")
contains "无引用后可删除测试考点B" '"ok":true' "$DEL_SB"
DEL_AREA=$(api -X POST -d "action=deleteRegion&id=$AREA_ID" "$BASE/api/admin/org")
contains "无引用后可删除测试考区" '"ok":true' "$DEL_AREA"
DEL_HQ2=$(api -X POST -d "action=deleteRegion&id=$HQ_ID" "$BASE/api/admin/org")
contains "无引用后可删除测试总部" '"ok":true' "$DEL_HQ2"

echo
echo "PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ]
