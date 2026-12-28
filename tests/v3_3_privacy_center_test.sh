#!/usr/bin/env bash
# ============================================================
# v3.3 隐私与审计中心端到端测试
# 用法：bash tests/v3_3_privacy_center_test.sh [BASE_URL]
# 覆盖：数据处理清单、告知确认、申诉、证据访问审批、限时水印、
#       禁止下载、策略变更审批、争议冻结、只追加哈希链校验。
# ============================================================
set -u
BASE="${1:-http://localhost:8080/OnlineExamSystem}"
TMP="$(cd "$(dirname "$0")" && pwd)/.tmp_v3"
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
login() {
    curl -s --max-time 10 -c "$TMP/$1.jar" -o /dev/null -X POST \
        -d "username=$1&password=123456" "$BASE/login" >/dev/null
}
api() { curl -s --max-time 20 -b "$TMP/$1.jar" "$@"; }

echo "=== v3.3 隐私与审计中心测试 ==="
login admin; login teacher; login student2

OVERVIEW=$(api admin "$BASE/api/admin/privacyCenter?view=overview")
contains "策略版本 v3.3" "CONSENT-v3.3" "$OVERVIEW"
contains "哈希链校验通过" '"ok":true' "$(printf '%s' "$OVERVIEW" | grep -o '"chain":{[^}]*}' | head -1)"

INV=$(api admin "$BASE/api/admin/privacyCenter?view=inventory")
contains "不做人脸识别" "不做人脸识别" "$INV"
contains "实时共享默认不落盘" "不落盘" "$INV"
contains "争议冻结规则" "争议冻结" "$INV"
contains "具体脱敏规则" "学号掩码" "$INV"
contains "成绩与原始快照分离" "原始答题快照" "$INV"

# 考前告知确认
CONSENT=$(api student2 -X POST -d "action=confirmConsent&examId=6&consentVersion=CONSENT-v3.3" "$BASE/api/student/privacyCenter")
contains "考生告知确认留痕" '"ok":true' "$CONSENT"
STU_VIEW=$(api student2 "$BASE/api/student/privacyCenter?examId=6")
contains "考生可查看告知文案" "CONSENT-v3.3" "$STU_VIEW"

# 考生申诉与人工复核
APPEAL=$(api student2 -X POST --data-urlencode "action=submitAppeal" --data-urlencode "examId=6" \
  --data-urlencode "markType=疑似切屏" --data-urlencode "appealReason=授权共享弹窗导致页面失焦，申请人工复核" \
  "$BASE/api/student/privacyCenter")
contains "考生提交异常复核申诉" '"ok":true' "$APPEAL"
APPEAL_ID=$(printf '%s' "$APPEAL" | grep -o '"data":[0-9]*' | grep -o '[0-9]*' | head -1)
RESOLVE=$(api admin -X POST --data-urlencode "action=resolveAppeal" --data-urlencode "id=$APPEAL_ID" \
  --data-urlencode "decision=ACCEPTED" --data-urlencode "reviewResult=经人工核实为授权弹窗触发，撤销疑似异常预警" \
  "$BASE/api/admin/privacyCenter")
contains "人工复核裁定归档" '"ok":true' "$RESOLVE"

# 证据访问申请—审批—限时访问—禁止下载
REQ=$(api teacher -X POST --data-urlencode "action=applyEvidence" --data-urlencode "examId=6" \
  --data-urlencode "studentId=4" --data-urlencode "evidenceType=TEACHER_CAPTURE" \
  --data-urlencode "reason=关联疑似异常，需人工复核老师端抓拍" "$BASE/api/teacher/privacyCenter")
contains "教师提交证据访问申请" '"ok":true' "$REQ"
REQ_ID=$(printf '%s' "$REQ" | grep -o '"data":[0-9]*' | grep -o '[0-9]*' | head -1)
APPROVE=$(api admin -X POST --data-urlencode "action=approveEvidence" --data-urlencode "id=$REQ_ID" \
  --data-urlencode "decision=APPROVED" --data-urlencode "approveComment=同意限时查阅并强制水印" \
  "$BASE/api/admin/privacyCenter")
contains "管理员批准证据访问" '"ok":true' "$APPROVE"
ACCESS=$(api admin -X POST --data-urlencode "action=accessEvidence" --data-urlencode "id=$REQ_ID" \
  --data-urlencode "durationSec=30" "$BASE/api/admin/privacyCenter")
contains "限时访问带水印" '"watermark":' "$ACCESS"
contains "默认禁止下载" '"allowDownload":false' "$ACCESS"
DENY=$(api admin -X POST --data-urlencode "action=downloadEvidence" --data-urlencode "id=$REQ_ID" "$BASE/api/admin/privacyCenter")
contains "未授权下载被拒绝" '"code":403' "$DENY"

# 策略变更必须填原因并走审批
BAD=$(api admin -X POST --data-urlencode "action=requestPolicyChange" --data-urlencode "dataKey=TEACHER_CAPTURE" \
  --data-urlencode "changeType=RETENTION" --data-urlencode "afterValue=60" --data-urlencode "reason=短" \
  "$BASE/api/admin/privacyCenter")
contains "变更原因不足被拒绝" '"code":400' "$BAD"
CHG=$(api admin -X POST --data-urlencode "action=requestPolicyChange" --data-urlencode "dataKey=TEACHER_CAPTURE" \
  --data-urlencode "changeType=RETENTION" --data-urlencode "afterValue=60" \
  --data-urlencode "reason=按数据最小化原则缩短老师端异常抓拍留存周期" "$BASE/api/admin/privacyCenter")
contains "策略变更申请入审批" '"ok":true' "$CHG"
CHG_ID=$(api admin "$BASE/api/admin/privacyCenter" | sed -n 's/.*"policyChanges":\[\(.*\)\],"consents".*/\1/p' | tr '{' '\n' | grep '"status":"PENDING"' | grep -o '"id":[0-9]*' | head -1 | grep -o '[0-9]*')
APPROVE_CHG=$(api admin -X POST --data-urlencode "action=approvePolicyChange" --data-urlencode "id=$CHG_ID" \
  --data-urlencode "decision=APPROVED" --data-urlencode "approveComment=符合最小采集原则，批准发布" \
  "$BASE/api/admin/privacyCenter")
contains "策略变更审批通过" '"ok":true' "$APPROVE_CHG"
CHANGES=$(api admin "$BASE/api/admin/privacyCenter?view=inventory")
contains "审批通过后留存生效" '"retention_base_days":60' "$CHANGES"

# 争议冻结与哈希链完整性
CHAIN=$(api admin -X POST --data-urlencode "action=verifyChain" "$BASE/api/admin/privacyCenter")
contains "只追加哈希链完整" '"broken":0' "$CHAIN"
FROZEN=$(api admin "$BASE/api/admin/privacyCenter")
contains "争议冻结任务存在" '"status":"FROZEN"' "$FROZEN"
contains "证据访问记录可查" "EVIDENCE_ACCESS" "$FROZEN"
contains "脱敏展示" "***" "$FROZEN"

printf '\n=== 结果：PASS=%d FAIL=%d ===\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
