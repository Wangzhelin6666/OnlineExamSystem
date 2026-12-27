#!/usr/bin/env bash
# ============================================================
# 系统公告三角色可见性端到端测试（学生 / 教师 / 管理员）
# 用法：MYSQL_BIN=".../mysql.exe" bash tests/notice_visibility_test.sh [BASE_URL]
# 仅创建 NOTICE_TEST_ 前缀公告并在结束时自动清理。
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
not_contains() {
    local name="$1" needle="$2" body="$3"
    if printf '%s' "$body" | grep -qF "$needle"; then FAIL=$((FAIL+1)); printf '[FAIL] %-46s unexpected=%s\n' "$name" "$needle"
    else PASS=$((PASS+1)); printf '[PASS] %-46s\n' "$name"; fi
}
status_of() { curl -s --max-time 15 -o /dev/null -w '%{http_code}' "$@"; }
body_of()   { curl -s --max-time 20 "$@"; }
login() {
    curl -s --max-time 10 -c "$TMP/$1.jar" -o /dev/null -X POST \
        -d "username=$1&password=123456" "$BASE/login" >/dev/null
}
cleanup() {
    "$MYSQL_BIN" -u examuser -p123456 -D exam_system -e \
        "DELETE FROM notice WHERE title LIKE 'NOTICE_TEST_%';" >/dev/null 2>&1 || true
}
trap cleanup EXIT

echo "=== 系统公告三角色可见性测试 ==="
echo "BASE=$BASE"
cleanup
login admin; login teacher; login student
A="-b $TMP/admin.jar"; T="-b $TMP/teacher.jar"; S="-b $TMP/student.jar"

# 1. 三角色均可查看已发布公告完整内容
for role in admin teacher student; do
    case "$role" in admin) C="$A";; teacher) C="$T";; student) C="$S";; esac
    LIST=$(body_of $C "$BASE/api/common/notices")
    contains "[$role] 公告列表包含完整正文" "客观题提交后自动判分" "$LIST"
    DETAIL=$(body_of $C "$BASE/api/common/notices?action=detail&id=1")
    contains "[$role] 详情接口返回完整正文" "答题过程中系统会自动保存答案" "$DETAIL"
    check "[$role] 公告页可访问" "200" "$(status_of $C "$BASE/common/notice.html")"
    check "[$role] 首页仪表盘可访问" "200" "$(status_of $C "$BASE/${role}/home.html")"
    HOME=$(body_of $C "$BASE/${role}/home.html")
    contains "[$role] 首页引入仪表盘脚本" "dashboard.js" "$HOME"
done

# 2. 未登录跳转登录页
check "未登录访问公告页跳转登录" "302" "$(status_of "$BASE/common/notice.html")"

# 3. 菜单与前端全文查看入口
contains "教师侧栏包含系统公告菜单" "/common/notice.html" "$(body_of $T "$BASE/js/common.js?v=3.0")"
contains "学生侧栏包含系统公告菜单" "系统公告" "$(body_of $S "$BASE/js/common.js?v=3.0")"
contains "仪表盘支持点击公告查看全文" "showNoticeDetail" "$(body_of $A "$BASE/js/dashboard.js")"
contains "仪表盘提供查看全部公告入口" "查看全部" "$(body_of $A "$BASE/js/dashboard.js")"
contains "管理员公告管理提供查看全文" "查看全文" "$(body_of $A "$BASE/admin/noticeList.html")"
contains "公告查看页展示完整正文" "notice-detail-body" "$(body_of $A "$BASE/common/notice.html")"
contains "公共脚本识别common目录上下文" "student|common" "$(body_of $A "$BASE/js/common.js?v=3.0")"

# 4. 管理员新发布公告：三角色均可见完整正文
PUB=$(body_of $A -X POST --data-urlencode "action=add" \
    --data-urlencode "title=NOTICE_TEST_全员可见公告" \
    --data-urlencode "content=第一段：请全体考生于开考前15分钟进入考场。第二段：考试期间请保持网络畅通。" \
    "$BASE/api/admin/notices")
contains "管理员发布测试公告成功" '"ok":true' "$PUB"
NID=$("$MYSQL_BIN" -u examuser -p123456 -D exam_system -N -e \
    "SELECT id FROM notice WHERE title='NOTICE_TEST_全员可见公告' ORDER BY id DESC LIMIT 1" 2>/dev/null | tr -d '\r')
for role in admin teacher student; do
    case "$role" in admin) C="$A";; teacher) C="$T";; student) C="$S";; esac
    contains "[$role] 新公告列表可见" "NOTICE_TEST_全员可见公告" "$(body_of $C "$BASE/api/common/notices")"
    contains "[$role] 新公告正文完整可见" "第二段：考试期间请保持网络畅通" \
        "$(body_of $C "$BASE/api/common/notices?action=detail&id=$NID")"
done

# 5. 下线后：管理员仍可管理查看详情，师生不可见
DOWN=$(body_of $A -X POST -d "action=update&id=$NID&title=NOTICE_TEST_全员可见公告&status=0" "$BASE/api/admin/notices")
contains "管理员下线公告成功" '"ok":true' "$DOWN"
contains "管理员仍可查看下线公告正文" "第二段：考试期间请保持网络畅通" \
    "$(body_of $A "$BASE/api/admin/notices?action=detail&id=$NID")"
for role in teacher student; do
    case "$role" in teacher) C="$T";; student) C="$S";; esac
    check "[$role] 下线公告详情返回404" "404" "$(status_of $C "$BASE/api/common/notices?action=detail&id=$NID")"
    not_contains "[$role] 下线公告不在列表中" "NOTICE_TEST_全员可见公告" "$(body_of $C "$BASE/api/common/notices")"
done

# 6. 参数健壮性
check "详情缺少编号返回400" "400" "$(status_of $A "$BASE/api/common/notices?action=detail")"
check "详情编号无效返回400" "400" "$(status_of $A "$BASE/api/common/notices?action=detail&id=abc")"
check "POST detail回落GET" "200" "$(status_of $A -X POST -d "action=detail&id=1" "$BASE/api/common/notices")"

echo "=== 结果: PASS=$PASS FAIL=$FAIL ==="
[ "$FAIL" -eq 0 ]
