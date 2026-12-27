#!/usr/bin/env bash
# ============================================================
# 在线考试系统 接口冒烟测试（集成测试）
# 用法：bash tests/smoke_test.sh [BASE_URL]
# 默认 BASE_URL=http://localhost:8080/OnlineExamSystem
# 依赖：curl、grep。以 curl cookie jar 维持会话。
# ============================================================
set -u
BASE="${1:-http://localhost:8080/OnlineExamSystem}"
TMP="$(cd "$(dirname "$0")" && pwd)/.tmp"
mkdir -p "$TMP"
PASS=0
FAIL=0

check() {
    local name="$1" expect="$2" actual="$3" extra="${4:-}"
    if [ "$actual" = "$expect" ]; then
        PASS=$((PASS + 1))
        printf '[PASS] %-42s %s\n' "$name" "$extra"
    else
        FAIL=$((FAIL + 1))
        printf '[FAIL] %-42s expect=%s actual=%s %s\n' "$name" "$expect" "$actual" "$extra"
    fi
}

status_of() { curl -s --max-time 10 -o /dev/null -w '%{http_code}' "$@"; }
body_of()   { curl -s --max-time 10 "$@"; }

# 登录成功后 Servlet 返回 302 跳转角色主页并下发 JSESSIONID
login() {
    local user="$1" jar="$TMP/$1.jar"
    local code
    code=$(curl -s --max-time 10 -c "$jar" -o /dev/null -w '%{http_code}' \
                -X POST -d "username=$1&password=123456" "$BASE/login")
    if [ "$code" = "302" ] && grep -q 'JSESSIONID' "$jar"; then echo 0; else echo 1; fi
}

echo "=== 在线考试系统 接口冒烟测试 ==="
echo "BASE=$BASE"
echo

# ---------- 1. 页面与鉴权 ----------
check "登录页可访问" "200" "$(status_of "$BASE/login.html")"
check "未登录访问管理员页面跳转登录" "302" "$(status_of "$BASE/admin/home.html")"
check "未登录调用管理接口返回401" "401" "$(status_of "$BASE/api/admin/users")"
check "错误密码登录被拒绝" "302" "$(status_of -X POST -d 'username=admin&password=wrong' "$BASE/login")"

# ---------- 2. 三角色登录 ----------
A=$(login admin);   check "管理员登录" 0 "$A"
T=$(login teacher); check "教师登录"   0 "$T"
S=$(login student); check "学生登录"   0 "$S"

# ---------- 3. 角色越权 ----------
check "学生访问教师页面被拒" "403" "$(status_of -b "$TMP/student.jar" "$BASE/teacher/home.html")"
check "学生调用教师接口被拒" "403" "$(status_of -b "$TMP/student.jar" "$BASE/api/teacher/questions")"
check "教师调用管理员接口被拒" "403" "$(status_of -b "$TMP/teacher.jar" "$BASE/api/admin/users")"

# ---------- 4. 只读接口 ----------
for spec in \
  "管理员-班级列表|admin|/api/admin/classes" \
  "管理员-用户列表|admin|/api/admin/users" \
  "管理员-公告列表|admin|/api/common/notices" \
  "管理员-操作日志|admin|/api/admin/logs" \
  "教师-题库列表|teacher|/api/teacher/questions" \
  "教师-试卷列表|teacher|/api/teacher/papers" \
  "教师-考试列表|teacher|/api/teacher/exams" \
  "教师-成绩统计|teacher|/api/teacher/scores" \
  "学生-考试列表|student|/api/student/exams" \
  "学生-成绩查询|student|/api/student/scores" \
  "学生-个人信息|student|/api/common/profile" ; do
    IFS='|' read -r name role path <<< "$spec"
    body=$(body_of -b "$TMP/$role.jar" "$BASE$path")
    if echo "$body" | grep -q '"ok":true'; then r=0; else r=1; fi
    check "$name" 0 "$r" "$(echo "$body" | head -c 90)"
done

# ---------- 5. 进入考试与题目接口安全性 ----------
# 若演示数据中学生已交卷且不允许重考，接口应返回 403 防重复作答（同样属于正确行为）
EXAM_BODY=$(body_of -b "$TMP/student.jar" "$BASE/api/student/exam?examId=1")
if echo "$EXAM_BODY" | grep -q '"ok":true'; then
    check "学生进入进行中的考试" 0 0
    check "题目接口不含参考答案字段" 0 "$(echo "$EXAM_BODY" | grep -c '"answer"')"
    check "考试接口返回服务端剩余秒数" 1 "$(echo "$EXAM_BODY" | grep -c 'remainingSeconds')"
else
    check "已交卷学生被禁止重复作答(403)" 1 "$(echo "$EXAM_BODY" | grep -c '不允许重复作答')"
fi
if [ -n "${MYSQL_BIN:-}" ] && [ -f "$MYSQL_BIN" ]; then
    ORIG_START=$("$MYSQL_BIN" -uexamuser -p123456 -N -B exam_system -e "SELECT start_time FROM exam WHERE id=2" 2>/dev/null | tr -d '\r')
    "$MYSQL_BIN" -uexamuser -p123456 exam_system -e "UPDATE exam SET start_time=DATE_ADD(NOW(), INTERVAL 1 DAY) WHERE id=2" >/dev/null 2>&1
    check "考试未开始时禁止进入" 0 "$(body_of -b "$TMP/student.jar" "$BASE/api/student/exam?examId=2" | grep -c '"ok":true')"
    "$MYSQL_BIN" -uexamuser -p123456 exam_system -e "UPDATE exam SET start_time='$ORIG_START' WHERE id=2" >/dev/null 2>&1
else
    check "考试未开始时禁止进入" 0 "$(body_of -b "$TMP/student.jar" "$BASE/api/student/exam?examId=2" | grep -c '"ok":true')"
fi

# ---------- 6. 异常与边界 ----------
check "不存在的考试返回404" "404" "$(status_of -b "$TMP/student.jar" "$BASE/api/student/exam?examId=99999")"
check "非法分页参数不报错" 1 "$(body_of -b "$TMP/admin.jar" "$BASE/api/admin/users?page=abc&size=-1" | grep -c '"ok":true')"
curl -s --max-time 10 -b "$TMP/student.jar" -c "$TMP/student.jar" -o /dev/null "$BASE/logout"
check "退出登录后接口失效" "401" "$(status_of -b "$TMP/student.jar" "$BASE/api/common/profile")"
S=$(login student); check "学生重新登录" 0 "$S"

# ---------- 7. v2 增强功能 ----------
for spec in \
  "管理员仪表盘|admin|/api/common/dashboard" \
  "教师仪表盘|teacher|/api/common/dashboard" \
  "学生仪表盘|student|/api/common/dashboard" \
  "科目列表|admin|/api/common/subjects" \
  "教师题库画像|teacher|/api/teacher/autoPaper" \
  "教师考试分析JSON|teacher|/api/teacher/analysis?examId=1" \
  "教师考试监控|teacher|/api/teacher/monitor?examId=1" \
  "学生错题本|student|/api/student/mistakes" \
  "学生成绩争议列表|student|/api/student/disputes" \
  "教师成绩争议列表|teacher|/api/teacher/disputes" \
  "管理员异议列表|admin|/api/admin/disputes" \
  "Trie前缀检索|teacher|/api/teacher/questions?prefix=JDBC" ; do
    IFS='|' read -r name role path <<< "$spec"
    body=$(body_of -b "$TMP/$role.jar" "$BASE$path")
    if echo "$body" | grep -q '"ok":true'; then r=0; else r=1; fi
    check "$name" 0 "$r" "$(echo "$body" | head -c 80)"
done

check "仪表盘返回连接池指标" 1 "$(body_of -b "$TMP/admin.jar" "$BASE/api/common/dashboard" | grep -c '"pool":{')"
check "学生访问教师监控被拒" "403" "$(status_of -b "$TMP/student.jar" "$BASE/api/teacher/monitor?examId=1")"
check "违规接口非法考试返回404" "404" "$(status_of -b "$TMP/student.jar" -X POST -d 'examId=99999&type=BLUR' "$BASE/api/student/violation")"

# ---------- 8. 读写接口回落（防止“未知操作：null”回归） ----------
for spec in \
  "管理员用户列表POST无action回落|admin|/api/admin/users" \
  "班级列表POST无action回落|admin|/api/admin/classes" \
  "公告列表POST无action回落|admin|/api/admin/notices" \
  "科目列表POST无action回落|admin|/api/common/subjects" \
  "题库列表POST无action回落|teacher|/api/teacher/questions" \
  "试卷列表POST无action回落|teacher|/api/teacher/papers" \
  "考试列表POST无action回落|teacher|/api/teacher/exams" \
  "待批阅列表POST无action回落|teacher|/api/teacher/mark" ; do
    IFS='|' read -r name role path <<< "$spec"
    body=$(body_of -b "$TMP/$role.jar" -X POST -d 'x=1' "$BASE$path")
    if echo "$body" | grep -q '"ok":true'; then r=0; else r=1; fi
    check "$name" 0 "$r" "$(echo "$body" | head -c 70)"
done
check "非法action给出明确提示" 1 "$(body_of -b "$TMP/admin.jar" -X POST -d 'action=save' "$BASE/api/admin/users" | grep -c '未知的操作类型')"

XLSX_FILE="$TMP/analysis.xlsx"
XLSX_HEADERS="$TMP/analysis.hdr"
XLSX_CODE=$(curl -s --max-time 20 -b "$TMP/teacher.jar" \
    -H 'Accept-Encoding: gzip, deflate, br' --compressed \
    -D "$XLSX_HEADERS" -o "$XLSX_FILE" -w '%{http_code}' "$BASE/api/teacher/analysis?examId=1&action=export")
check "考试分析三Sheet导出" "200" "$XLSX_CODE"
check "导出文件为有效xlsx压缩包" 1 "$(head -c 2 "$XLSX_FILE" | grep -c 'PK')"
check "xlsx附件未被Gzip压缩" 0 "$(grep -ic '^Content-Encoding: gzip' "$XLSX_HEADERS")"
S1=$(unzip -p "$XLSX_FILE" xl/worksheets/sheet1.xml 2>/dev/null)
S2=$(unzip -p "$XLSX_FILE" xl/worksheets/sheet2.xml 2>/dev/null)
S3=$(unzip -p "$XLSX_FILE" xl/worksheets/sheet3.xml 2>/dev/null)
check "成绩明细Sheet含数据行" 1 "$(echo "$S1" | grep -c '<row r="2"')"
check "统计分析Sheet含指标数据" 1 "$(echo "$S2" | grep -c '参考人数')"
check "题目正确率Sheet含数据行" 1 "$(echo "$S3" | grep -c '<row r="2"')"
check "Excel包含分析结论Sheet" 1 "$(unzip -Z1 "$XLSX_FILE" 2>/dev/null | grep -c 'xl/worksheets/sheet4.xml')"
check "分析结论Sheet含文字诊断" 1 "$(unzip -p "$XLSX_FILE" xl/worksheets/sheet4.xml 2>/dev/null | grep -c '文字诊断结论')"
ANALYSIS_BODY=$(body_of -b "$TMP/teacher.jar" "$BASE/api/teacher/analysis?examId=1")
check "分析JSON包含stats与ranking" 1 "$(echo "$ANALYSIS_BODY" | grep -c '"stats"')"
check "分析JSON包含统计聚合字段" 1 "$(echo "$ANALYSIS_BODY" | grep -c '"avg_score"')"
check "分析JSON包含文字诊断结论" 1 "$(echo "$ANALYSIS_BODY" | grep -c '"summary"')"
check "分析JSON包含教学建议" 1 "$(echo "$ANALYSIS_BODY" | grep -c '"suggestions"')"
REPORT_FILE="$TMP/report.html"
REPORT_CODE=$(curl -s --max-time 20 -b "$TMP/teacher.jar" -o "$REPORT_FILE" -w '%{http_code}' "$BASE/api/teacher/analysis?action=report&examId=1")
check "可视化HTML报告导出" "200" "$REPORT_CODE"
check "可视化报告含4张SVG图表" "4" "$(grep -o '<svg' "$REPORT_FILE" | wc -l)"
check "可视化报告含4张数据表" "4" "$(grep -o '<table' "$REPORT_FILE" | wc -l)"
check "可视化报告含文字诊断与打印" 1 "$(grep -c '文字诊断结论' "$REPORT_FILE")"
check "可视化报告含教学建议" 1 "$(grep -c '教学建议' "$REPORT_FILE")"
DETAIL_BODY=$(body_of -b "$TMP/teacher.jar" "$BASE/api/teacher/papers?action=detail&paperId=1")
check "试卷详情组卷接口(GET)返回题目" 1 "$(echo "$DETAIL_BODY" | grep -c '"questionId"')"
DETAIL_POST=$(body_of -b "$TMP/teacher.jar" -X POST -d 'action=detail&paperId=1' "$BASE/api/teacher/papers")
check "试卷详情组卷接口(POST回落)返回题目" 1 "$(echo "$DETAIL_POST" | grep -c '"questionId"')"

AUTO_BODY=$(body_of -b "$TMP/teacher.jar" -X POST \
    -d 'paperName=冒烟测试-智能组卷&type1=2&type3=1&type5=1&ratio1=0.5&ratio2=0.3&ratio3=0.2' \
    "$BASE/api/teacher/autoPaper")
check "智能组卷返回结构化题目" 1 "$(echo "$AUTO_BODY" | grep -c '"questionType"')"
check "智能组卷无对象地址泄漏" 0 "$(echo "$AUTO_BODY" | grep -c 'com.exam.entity.Question@')"
if echo "$AUTO_BODY" | grep -q '"paperId"'; then
    AUTO_PID=$(echo "$AUTO_BODY" | sed -n 's/.*"paperId":\([0-9]*\).*/\1/p')
    if [ -n "${MYSQL_BIN:-}" ] && [ -f "$MYSQL_BIN" ] && [ -n "$AUTO_PID" ]; then
        "$MYSQL_BIN" -uexamuser -p123456 exam_system \
            -e "DELETE FROM paper_question WHERE paper_id=$AUTO_PID; DELETE FROM paper WHERE id=$AUTO_PID;" >/dev/null 2>&1
    fi
fi

echo
echo "=== 结果：PASS=$PASS FAIL=$FAIL 合计=$((PASS+FAIL)) ==="
rm -f "$TMP"/*.jar "$TMP"/*.login "$TMP"/*.xlsx "$TMP"/*.hdr "$TMP"/*.html
rmdir "$TMP" 2>/dev/null
[ "$FAIL" -eq 0 ]
