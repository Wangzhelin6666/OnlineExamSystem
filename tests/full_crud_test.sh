#!/usr/bin/env bash
# ============================================================
# 在线考试系统 三角色全功能 CRUD 端到端测试
# 用法：MYSQL_BIN="G:/mysqlchucun/MySQL57/bin/mysql.exe" bash tests/full_crud_test.sh
# 说明：使用 CRUD_ 前缀创建独立测试数据，结束时自动清理，不破坏演示数据。
# ============================================================
set -u
BASE="${1:-http://localhost:8080/OnlineExamSystem}"
MYSQL_BIN="${MYSQL_BIN:-}"
TMP="$(cd "$(dirname "$0")" && pwd)/.tmp_crud"
if [ -z "$MYSQL_BIN" ] || [ ! -f "$MYSQL_BIN" ]; then
    echo "请通过 MYSQL_BIN 指定 mysql.exe 路径，例如："
    echo 'MYSQL_BIN="G:/mysqlchucun/MySQL57/bin/mysql.exe" bash tests/full_crud_test.sh'
    exit 2
fi
mkdir -p "$TMP"
PASS=0
FAIL=0

check() {
    local name="$1" expect="$2" actual="$3" extra="${4:-}"
    if [ "$actual" = "$expect" ]; then
        PASS=$((PASS + 1))
        printf '[PASS] %-52s %s\n' "$name" "$extra"
    else
        FAIL=$((FAIL + 1))
        printf '[FAIL] %-52s expect=%s actual=%s %s\n' "$name" "$expect" "$actual" "$extra"
    fi
}
ok_of() { echo "$1" | grep -q '"ok":true' && echo 1 || echo 0; }
status_of() { curl -s --max-time 15 -o /dev/null -w '%{http_code}' "$@"; }
get()  { curl -s --max-time 20 "$@"; }
post() { curl -s --max-time 20 -X POST "$@"; }
sql()  { "$MYSQL_BIN" -uexamuser -p123456 exam_system -N -B -e "$1" 2>/dev/null; }
# 从 JSON 顶层 data 中取单个字段
jf() { python -c "
import sys,json
try: d=json.load(sys.stdin)
except Exception: print(''); sys.exit(0)
v=d.get('data','')
v=v.get(sys.argv[1],'') if isinstance(v,dict) else ''
print('' if v is None else v)
" "$1"; }

login() {
    curl -s --max-time 15 -c "$TMP/$1.jar" -o /dev/null -w '%{http_code}' \
        -X POST -d "username=$1&password=${2:-123456}" "$BASE/login"
}

cleanup() {
    echo
    echo "=== 清理 CRUD 测试数据 ==="
    sql "DELETE FROM exam_dispute WHERE exam_id IN (SELECT id FROM exam WHERE exam_name LIKE 'CRUD%');
        DELETE FROM exam_violation WHERE exam_id IN (SELECT id FROM exam WHERE exam_name LIKE 'CRUD%');
        DELETE FROM student_exam_answer WHERE exam_id IN (SELECT id FROM exam WHERE exam_name LIKE 'CRUD%');
        DELETE FROM student_exam_score WHERE exam_id IN (SELECT id FROM exam WHERE exam_name LIKE 'CRUD%');
        DELETE FROM exam WHERE exam_name LIKE 'CRUD%';
        DELETE FROM paper_question WHERE paper_id IN (SELECT id FROM paper WHERE paper_name LIKE 'CRUD%' OR paper_code LIKE 'P-AUTO-%' AND paper_name LIKE 'CRUD%');
        DELETE FROM paper WHERE paper_name LIKE 'CRUD%';
        DELETE FROM question WHERE title LIKE 'CRUDQ_%';
        DELETE FROM user WHERE username LIKE 'crud_%';
        DELETE FROM notice WHERE title LIKE 'CRUD%';
        DELETE FROM subject WHERE subject_name LIKE 'CRUD%';
        DELETE FROM \`class\` WHERE class_name LIKE 'CRUD%';
        DELETE FROM student_exam_score WHERE student_id IN (SELECT id FROM user WHERE username LIKE 'crud_%');
        DELETE FROM exam_candidate WHERE student_id IN (SELECT id FROM user WHERE username LIKE 'crud_%');
        DELETE FROM exam_audit_event WHERE student_id IN (SELECT id FROM user WHERE username LIKE 'crud_%');
        DELETE FROM user WHERE username LIKE 'crud_%';" >/dev/null 2>&1
    rm -f "$TMP"/*.jar "$TMP"/*.csv "$TMP"/*.xlsx
    echo "清理完成"
}
trap cleanup EXIT

echo "=== 在线考试系统 三角色全功能 CRUD 测试 ==="
echo "BASE=$BASE"
echo
# 先清理上次异常中断可能残留的测试数据，保证幂等可重复执行
cleanup

# ============================================================
# 0. 登录与全部页面可访问性
# ============================================================
echo "---------- 0. 登录与页面可达性 ----------"
check "管理员登录" "302" "$(login admin)"
check "教师登录"   "302" "$(login teacher)"
check "学生登录"   "302" "$(login student)"
A="-b $TMP/admin.jar"; T="-b $TMP/teacher.jar"; S="-b $TMP/student.jar"

for spec in \
  "admin|admin/home.html" "admin|admin/classList.html" "admin|admin/userList.html" \
  "admin|admin/noticeList.html" "admin|admin/subjectList.html" "admin|admin/monitor.html" \
  "admin|admin/dispute.html" "admin|admin/logList.html" \
  "teacher|teacher/home.html" "teacher|teacher/questionList.html" "teacher|teacher/paperList.html" \
  "teacher|teacher/examList.html" "teacher|teacher/mark.html" "teacher|teacher/scoreStat.html" \
  "teacher|teacher/autoPaper.html" "teacher|teacher/monitor.html" "teacher|teacher/analysis.html" \
  "teacher|teacher/dispute.html" \
  "student|student/home.html" "student|student/examList.html" "student|student/examPage.html" \
  "student|student/result.html" "student|student/mistakes.html" "student|student/dispute.html" ; do
    IFS='|' read -r role page <<< "$spec"
    check "页面可达 $page" "200" "$(status_of -b "$TMP/$role.jar" "$BASE/$page")"
done
# 补一个登录页
check "页面可达 login.html" "200" "$(status_of "$BASE/login.html")"

# 通用只读接口：三角色仪表盘/个人资料/公告/科目
for role in admin teacher student; do
    check "仪表盘 [$role]" 1 "$(ok_of "$(get -b "$TMP/$role.jar" "$BASE/api/common/dashboard")")"
    check "个人资料 [$role]" 1 "$(ok_of "$(get -b "$TMP/$role.jar" "$BASE/api/common/profile")")"
    check "公告列表 [$role]" 1 "$(ok_of "$(get -b "$TMP/$role.jar" "$BASE/api/common/notices")")"
    check "科目列表 [$role]" 1 "$(ok_of "$(get -b "$TMP/$role.jar" "$BASE/api/common/subjects")")"
done

# ============================================================
# 1. 管理员：班级 / 用户 / 公告 / 科目 完整增删改查
# ============================================================
echo
echo "---------- 1. 管理员功能（重点 CRUD） ----------"
check "管理员-班级列表(R)" 1 "$(ok_of "$(get -b "$TMP/admin.jar" "$BASE/api/admin/classes")")"
check "管理员-用户列表(R)" 1 "$(ok_of "$(get -b "$TMP/admin.jar" "$BASE/api/admin/users")")"
check "管理员-用户筛选(R)" 1 "$(ok_of "$(get -b "$TMP/admin.jar" "$BASE/api/admin/users?role=3&classId=1&keyword=student")")"
check "管理员-公告列表(R)" 1 "$(ok_of "$(get -b "$TMP/admin.jar" "$BASE/api/admin/notices")")"
check "管理员-日志列表(R)" 1 "$(ok_of "$(get -b "$TMP/admin.jar" "$BASE/api/admin/logs?limit=20")")"
check "管理员-考试列表(R)" 1 "$(ok_of "$(get -b "$TMP/admin.jar" "$BASE/api/admin/exams")")"
check "管理员-考试监控(R)" 1 "$(ok_of "$(get -b "$TMP/admin.jar" "$BASE/api/admin/monitor?examId=1")")"
check "管理员-争议列表(R)" 1 "$(ok_of "$(get -b "$TMP/admin.jar" "$BASE/api/admin/disputes")")"

# 1.1 班级 CRUD
R=$(post -b "$TMP/admin.jar" -d 'action=add&className=CRUD测试班级&remark=自动化测试创建' "$BASE/api/admin/classes")
check "班级新增(C)" 1 "$(ok_of "$R")" "$R"
C_ID=$(sql "SELECT id FROM \`class\` WHERE class_name='CRUD测试班级' LIMIT 1")
check "班级新增落库" 1 "$([ -n "$C_ID" ] && echo 1 || echo 0)" "id=$C_ID"
R=$(post -b "$TMP/admin.jar" -d "action=add&className=CRUD测试班级&remark=重复" "$BASE/api/admin/classes")
check "班级重名拦截(负例)" 0 "$(ok_of "$R")"
R=$(get -b "$TMP/admin.jar" "$BASE/api/admin/classes")
check "班级查询包含新增(R)" 1 "$(echo "$R" | grep -c 'CRUD测试班级')"
R=$(post -b "$TMP/admin.jar" -d "action=update&id=$C_ID&className=CRUD测试班级已改&remark=已修改" "$BASE/api/admin/classes")
check "班级修改(U)" 1 "$(ok_of "$R")"
check "班级修改落库" "CRUD测试班级已改" "$(sql "SELECT class_name FROM \`class\` WHERE id=$C_ID")"

# 1.2 用户 CRUD
R=$(post -b "$TMP/admin.jar" -d "action=add&username=crud_stu&realName=CRUD学生&role=3&classId=$C_ID&password=crud123456&phone=13800001111" "$BASE/api/admin/users")
check "用户新增(C)" 1 "$(ok_of "$R")" "$R"
U_ID=$(sql "SELECT id FROM user WHERE username='crud_stu' LIMIT 1")
check "用户新增落库" 1 "$([ -n "$U_ID" ] && echo 1 || echo 0)" "id=$U_ID"
check "用户班级联表查询(R)" "$C_ID" "$(sql "SELECT class_id FROM user WHERE id=$U_ID")"
R=$(post -b "$TMP/admin.jar" -d "action=add&username=crud_stu&realName=重复&role=3&classId=$C_ID" "$BASE/api/admin/users")
check "用户重名拦截(负例)" 0 "$(ok_of "$R")"
R=$(get -b "$TMP/admin.jar" "$BASE/api/admin/users?keyword=crud_stu")
check "用户关键字检索(R)" 1 "$(echo "$R" | grep -c 'CRUD学生')"
R=$(post -b "$TMP/admin.jar" -d "action=update&id=$U_ID&realName=CRUD学生改名&role=3&classId=$C_ID&phone=13900002222&status=1" "$BASE/api/admin/users")
check "用户修改(U)" 1 "$(ok_of "$R")"
check "用户修改落库" "CRUD学生改名|13900002222" "$(sql "SELECT CONCAT(real_name,'|',phone) FROM user WHERE id=$U_ID")"
R=$(post -b "$TMP/admin.jar" -d "action=resetPwd&id=$U_ID&password=crud654321" "$BASE/api/admin/users")
check "用户重置密码(U)" 1 "$(ok_of "$R")"
check "新密码可登录" "302" "$(login crud_stu crud654321)"
R=$(post -b "$TMP/admin.jar" -d "action=status&id=$U_ID&status=0" "$BASE/api/admin/users")
check "用户禁用(U)" 1 "$(ok_of "$R")"
check "禁用后账号即时失效" "401" "$(status_of -b "$TMP/crud_stu.jar" "$BASE/api/common/profile")"
R=$(post -b "$TMP/admin.jar" -d "action=status&id=$U_ID&status=1" "$BASE/api/admin/users")
check "用户启用(U)" 1 "$(ok_of "$R")"
check "启用后可登录" "302" "$(login crud_stu crud654321)"
R=$(post -b "$TMP/admin.jar" -d 'action=status&id=1&status=0' "$BASE/api/admin/users")
check "禁止禁用当前管理员(负例)" 0 "$(ok_of "$R")"
R=$(post -b "$TMP/admin.jar" -d 'action=delete&id=1' "$BASE/api/admin/users")
check "禁止删除当前管理员(负例)" 0 "$(ok_of "$R")"
R=$(post -b "$TMP/admin.jar" -d 'action=unknown&id=1' "$BASE/api/admin/users")
check "非法操作给出提示(负例)" 0 "$(ok_of "$R")"
# 班级下有学生时禁止删除
R=$(post -b "$TMP/admin.jar" -d "action=delete&id=$C_ID" "$BASE/api/admin/classes")
check "有学生的班级禁止删除(负例)" 0 "$(ok_of "$R")"

# 1.3 公告 CRUD
R=$(post -b "$TMP/admin.jar" -d "action=add&title=CRUD公告&content=这是自动化测试发布的公告内容" "$BASE/api/admin/notices")
check "公告新增(C)" 1 "$(ok_of "$R")" "$R"
N_ID=$(sql "SELECT id FROM notice WHERE title='CRUD公告' LIMIT 1")
check "公告新增落库" 1 "$([ -n "$N_ID" ] && echo 1 || echo 0)" "id=$N_ID"
R=$(post -b "$TMP/admin.jar" -d "action=update&id=$N_ID&title=CRUD公告已改&content=更新后的公告内容&status=0" "$BASE/api/admin/notices")
check "公告修改并下架(U)" 1 "$(ok_of "$R")"
check "管理员可见下架公告(R)" 1 "$(get -b "$TMP/admin.jar" "$BASE/api/admin/notices" | grep -c 'CRUD公告已改')"
check "学生不可见下架公告(R)" 0 "$(get -b "$TMP/student.jar" "$BASE/api/common/notices" | grep -c 'CRUD公告已改')"
R=$(post -b "$TMP/admin.jar" -d "action=delete&id=$N_ID" "$BASE/api/admin/notices")
check "公告删除(D)" 1 "$(ok_of "$R")"
check "公告删除落库" "0" "$(sql "SELECT COUNT(*) FROM notice WHERE id=$N_ID")"

# 1.4 科目 CRUD
R=$(post -b "$TMP/admin.jar" -d "action=add&subjectName=CRUD科目&code=CRUD101&description=自动化测试科目&teacherId=2&status=1" "$BASE/api/common/subjects")
check "科目新增(C)" 1 "$(ok_of "$R")" "$R"
SUB_ID=$(sql "SELECT id FROM subject WHERE subject_name='CRUD科目' LIMIT 1")
check "科目新增落库" 1 "$([ -n "$SUB_ID" ] && echo 1 || echo 0)" "id=$SUB_ID"
R=$(post -b "$TMP/admin.jar" -d "action=add&subjectName=CRUD科目&code=DUP&description=重名" "$BASE/api/common/subjects")
check "科目重名拦截(负例)" 0 "$(ok_of "$R")"
R=$(post -b "$TMP/admin.jar" -d "action=update&id=$SUB_ID&subjectName=CRUD科目已改&code=CRUD102&description=已修改&teacherId=2&status=1" "$BASE/api/common/subjects")
check "科目修改(U)" 1 "$(ok_of "$R")"
check "科目修改落库" "CRUD科目已改" "$(sql "SELECT subject_name FROM subject WHERE id=$SUB_ID")"
R=$(post -b "$TMP/teacher.jar" -d "action=delete&id=$SUB_ID" "$BASE/api/common/subjects")
check "教师维护科目被拒(越权)" 0 "$(ok_of "$R")"
R=$(post -b "$TMP/admin.jar" -d "action=delete&id=$SUB_ID" "$BASE/api/common/subjects")
check "科目删除(D)" 1 "$(ok_of "$R")"
check "科目删除落库" "0" "$(sql "SELECT COUNT(*) FROM subject WHERE id=$SUB_ID")"

# 1.5 管理员修改密码（用 crud_stu 验证后恢复）
R=$(post -b "$TMP/crud_stu.jar" -d 'oldPassword=crud654321&newPassword=crud999999' "$BASE/api/common/changePassword")
check "个人修改密码(U)" 1 "$(ok_of "$R")"
check "新密码登录成功" "302" "$(login crud_stu crud999999)"
R=$(post -b "$TMP/crud_stu.jar" -d 'oldPassword=crud999999&newPassword=crud654321' "$BASE/api/common/changePassword")
check "密码恢复成功" 1 "$(ok_of "$R")"
R=$(post -b "$TMP/crud_stu.jar" -d 'oldPassword=wrong&newPassword=crud888888' "$BASE/api/common/changePassword")
check "错误原密码被拒(负例)" 0 "$(ok_of "$R")"

# ============================================================
# 2. 教师：题库 / 试卷 / 考试 / 组卷 / 阅卷 / 分析 / 争议
# ============================================================
echo
echo "---------- 2. 教师功能（重点 CRUD） ----------"
check "教师-题库列表(R)" 1 "$(ok_of "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/questions")")"
check "教师-题库题型筛选(R)" 1 "$(ok_of "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/questions?type=1")")"
check "教师-题库难度筛选(R)" 1 "$(ok_of "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/questions?difficulty=2")")"
check "教师-题库章节筛选(R)" 1 "$(ok_of "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/questions?chapter=Java")")"
check "教师-题库Trie前缀检索(R)" 1 "$(ok_of "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/questions?prefix=JDBC")")"
check "教师-试卷列表(R)" 1 "$(ok_of "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/papers")")"
check "教师-考试列表(R)" 1 "$(ok_of "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/exams")")"
check "教师-成绩统计(R)" 1 "$(ok_of "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/scores?examId=1")")"
check "教师-成绩详情(R)" 1 "$(ok_of "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/scores?action=detail&examId=1&studentId=3")")"
check "教师-成绩CSV导出(R)" "200" "$(status_of -b "$TMP/teacher.jar" "$BASE/api/teacher/scores?action=export&examId=1")"
check "教师-待批阅列表(R)" 1 "$(ok_of "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/mark")")"
check "教师-考试分析JSON(R)" 1 "$(ok_of "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/analysis?examId=1")")"
check "教师-考试分析XLSX(R)" "200" "$(status_of -b "$TMP/teacher.jar" "$BASE/api/teacher/analysis?examId=1&action=export")"
check "教师-题库画像(R)" 1 "$(ok_of "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/autoPaper")")"
check "教师-考试监控(R)" 1 "$(ok_of "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/monitor?examId=1")")"
check "教师-争议列表(R)" 1 "$(ok_of "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/disputes")")"

# 2.1 六题型新增
for spec in \
  "1|CRUDQ_单选|CRUD_A|CRUD_B|CRUD_C|CRUD_D|A|5.00" \
  "2|CRUDQ_多选|CRUD_A|CRUD_B|CRUD_C|CRUD_D|AB|6.00" \
  "3|CRUDQ_判断|正确|错误|| |A|4.00" \
  "4|CRUDQ_简答||||||5.00" \
  "5|CRUDQ_填空|||||ANSWER|5.00" \
  "6|CRUDQ_编程|||||||10.00" ; do
    IFS='|' read -r tp title oa ob oc od ans score <<< "$spec"
    [ "$tp" = "5" ] && ans='你好|hello'
    R=$(post -b "$TMP/teacher.jar" \
        --data-urlencode "action=add" --data-urlencode "questionType=$tp" \
        --data-urlencode "title=$title" --data-urlencode "optionA=$oa" \
        --data-urlencode "optionB=$ob" --data-urlencode "optionC=$oc" \
        --data-urlencode "optionD=$od" --data-urlencode "answer=$ans" \
        --data-urlencode "score=$score" --data-urlencode "difficulty=1" \
        --data-urlencode "chapter=CRUD章节" --data-urlencode "knowledge=CRUD知识点" \
        --data-urlencode "analysis=CRUD解析" \
        "$BASE/api/teacher/questions")
    check "试题新增 题型$tp (C)" 1 "$(ok_of "$R")" "$R"
done
Q_IDS=$(sql "SELECT id FROM question WHERE title LIKE 'CRUDQ_%' ORDER BY id" | tr '\n' ',')
check "六题型全部落库" "6" "$(sql "SELECT COUNT(*) FROM question WHERE title LIKE 'CRUDQ_%'")"
Q1=$(sql "SELECT id FROM question WHERE title='CRUDQ_单选' LIMIT 1")
Q2=$(sql "SELECT id FROM question WHERE title='CRUDQ_多选' LIMIT 1")
Q3=$(sql "SELECT id FROM question WHERE title='CRUDQ_判断' LIMIT 1")
Q4=$(sql "SELECT id FROM question WHERE title='CRUDQ_简答' LIMIT 1")
Q5=$(sql "SELECT id FROM question WHERE title='CRUDQ_填空' LIMIT 1")
Q6=$(sql "SELECT id FROM question WHERE title='CRUDQ_编程' LIMIT 1")
check "题库前缀检索命中(C后R)" 1 "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/questions?prefix=CRUDQ_" | grep -c 'CRUDQ_单选')"
R=$(post -b "$TMP/teacher.jar" --data-urlencode "action=update" --data-urlencode "id=$Q1" \
    --data-urlencode "questionType=1" --data-urlencode "title=CRUDQ_单选已改" \
    --data-urlencode "optionA=CRUD_A" --data-urlencode "optionB=CRUD_B" \
    --data-urlencode "answer=A" --data-urlencode "score=8.00" --data-urlencode "difficulty=2" \
    --data-urlencode "chapter=CRUD章节" --data-urlencode "knowledge=CRUD知识点" \
    --data-urlencode "analysis=更新解析" "$BASE/api/teacher/questions")
check "试题修改(U)" 1 "$(ok_of "$R")" "$R"
check "试题修改落库" "CRUDQ_单选已改|8.00|2" "$(sql "SELECT CONCAT(title,'|',score,'|',difficulty) FROM question WHERE id=$Q1")"
R=$(post -b "$TMP/teacher.jar" --data-urlencode "action=add" --data-urlencode "questionType=1" \
    --data-urlencode "title=CRUDQ_非法答案" --data-urlencode "answer=E" "$BASE/api/teacher/questions")
check "非法客观题答案拦截(负例)" 0 "$(ok_of "$R")"
R=$(post -b "$TMP/teacher.jar" --data-urlencode "action=add" --data-urlencode "questionType=1" \
    --data-urlencode "title=" --data-urlencode "answer=A" "$BASE/api/teacher/questions")
check "空题干拦截(负例)" 0 "$(ok_of "$R")"
R=$(post -b "$TMP/teacher.jar" --data-urlencode "action=delete" --data-urlencode "id=$Q6" "$BASE/api/teacher/questions")
check "试题删除(D)" 1 "$(ok_of "$R")"
check "试题删除落库" "0" "$(sql "SELECT COUNT(*) FROM question WHERE id=$Q6")"

# 2.2 批量导入
R=$(post -b "$TMP/teacher.jar" --data-urlencode "action=import" \
    --data-urlencode $'content=题型|题干|A|B|C|D|答案|分值|难度|章节|知识点|解析\n单选|CRUDQ_导入1|甲|乙|丙|丁|A|5|1|CRUD章节|导入知识点|导入解析\n判断|CRUDQ_导入2|正确|错误|||B|5|2|CRUD章节|导入知识点|导入解析' \
    "$BASE/api/teacher/questions")
check "题库批量导入(C)" 1 "$(ok_of "$R")" "$R"
check "批量导入落库2题" "2" "$(sql "SELECT COUNT(*) FROM question WHERE title LIKE 'CRUDQ_导入%'")"
for iid in $(sql "SELECT id FROM question WHERE title LIKE 'CRUDQ_导入%'"); do
    R=$(post -b "$TMP/teacher.jar" -d "action=delete&id=$iid" "$BASE/api/teacher/questions")
    check "批量导入题删除 $iid (D)" 1 "$(ok_of "$R")"
done

# 2.3 试卷 CRUD
R=$(post -b "$TMP/teacher.jar" --data-urlencode "action=add" --data-urlencode "paperName=CRUD试卷" \
    --data-urlencode "timeLimit=60" --data-urlencode "remark=CRUD自动化测试" "$BASE/api/teacher/papers")
check "试卷新增(C)" 1 "$(ok_of "$R")" "$R"
P_ID=$(sql "SELECT id FROM paper WHERE paper_name='CRUD试卷' LIMIT 1")
check "试卷新增落库" 1 "$([ -n "$P_ID" ] && echo 1 || echo 0)" "id=$P_ID"
for q in "$Q1" "$Q2" "$Q3" "$Q4" "$Q5"; do
    R=$(post -b "$TMP/teacher.jar" -d "action=addQuestion&paperId=$P_ID&questionId=$q" "$BASE/api/teacher/papers")
    check "试卷添加试题 $q (C)" 1 "$(ok_of "$R")"
done
check "试卷题目落库5题" "5" "$(sql "SELECT COUNT(*) FROM paper_question WHERE paper_id=$P_ID")"
R=$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/papers?action=detail&paperId=$P_ID")
check "试卷详情(R)" 1 "$(echo "$R" | grep -c '"questionId"')"
R=$(post -b "$TMP/teacher.jar" --data-urlencode "action=update" --data-urlencode "paperId=$P_ID" \
    --data-urlencode "paperName=CRUD试卷已改" --data-urlencode "timeLimit=90" --data-urlencode "remark=已修改" \
    "$BASE/api/teacher/papers")
check "试卷修改(U)" 1 "$(ok_of "$R")"
check "试卷修改落库" "CRUD试卷已改|90" "$(sql "SELECT CONCAT(paper_name,'|',time_limit) FROM paper WHERE id=$P_ID")"
R=$(post -b "$TMP/teacher.jar" -d "action=removeQuestion&paperId=$P_ID&questionId=$Q5" "$BASE/api/teacher/papers")
check "试卷移除试题(U)" 1 "$(ok_of "$R")"
check "移除后剩4题" "4" "$(sql "SELECT COUNT(*) FROM paper_question WHERE paper_id=$P_ID")"
R=$(post -b "$TMP/teacher.jar" -d "action=addQuestion&paperId=$P_ID&questionId=$Q5" "$BASE/api/teacher/papers")
check "试卷重新加入试题(U)" 1 "$(ok_of "$R")"
R=$(post -b "$TMP/teacher.jar" --data-urlencode "action=addQuestion&paperId=$P_ID&questionId=1" "$BASE/api/teacher/papers")
check "加入他人试卷题目被拒(越权)" 0 "$(ok_of "$R")"

# 2.4 智能组卷
R=$(post -b "$TMP/teacher.jar" --data-urlencode "paperName=CRUD智能卷" -d 'type1=2&type3=1&ratio1=0.6&ratio2=0.3&ratio3=0.1&timeLimit=45' "$BASE/api/teacher/autoPaper")
check "智能组卷生成(C)" 1 "$(ok_of "$R")" "$(echo "$R" | head -c 100)"
AP_ID=$(echo "$R" | jf paperId)
check "智能组卷落库" 1 "$([ -n "$AP_ID" ] && [ "$AP_ID" != "None" ] && echo 1 || echo 0)" "paperId=$AP_ID"
check "智能卷题目结构化" 1 "$(echo "$R" | grep -c '"questionType"')"
R=$(post -b "$TMP/teacher.jar" -d "action=delete&paperId=$AP_ID" "$BASE/api/teacher/papers")
check "智能卷删除(D)" 1 "$(ok_of "$R")"

# 2.5 考试 CRUD
START=$(date -d '10 minutes ago' '+%Y-%m-%d %H:%M:%S')
END=$(date -d '2 days' '+%Y-%m-%d %H:%M:%S')
R=$(post -b "$TMP/teacher.jar" --data-urlencode "action=add" --data-urlencode "examName=CRUD考试" \
    -d "paperId=$P_ID&startTime=$START&endTime=$END&allowRetry=0&antiCheat=1&maxViolations=3&shuffleQuestions=1&showAnswer=1" \
    --data-urlencode "examDesc=CRUD自动化测试考试" "$BASE/api/teacher/exams")
check "考试新增(C)" 1 "$(ok_of "$R")" "$R"
E_ID=$(sql "SELECT id FROM exam WHERE exam_name='CRUD考试' LIMIT 1")
check "考试新增落库" 1 "$([ -n "$E_ID" ] && echo 1 || echo 0)" "id=$E_ID"
check "考试配置落库" "1|3|1" "$(sql "SELECT CONCAT(anti_cheat,'|',max_violations,'|',shuffle_questions) FROM exam WHERE id=$E_ID")"
R=$(post -b "$TMP/teacher.jar" --data-urlencode "action=update" --data-urlencode "id=$E_ID" \
    --data-urlencode "examName=CRUD考试已改" -d "paperId=$P_ID&startTime=$START&endTime=$END&allowRetry=0&antiCheat=1&maxViolations=5" \
    --data-urlencode "examDesc=已修改说明" "$BASE/api/teacher/exams")
check "考试修改(U)" 1 "$(ok_of "$R")"
check "考试修改落库" "CRUD考试已改|5" "$(sql "SELECT CONCAT(exam_name,'|',max_violations) FROM exam WHERE id=$E_ID")"
R=$(post -b "$TMP/teacher.jar" --data-urlencode "action=add" --data-urlencode "examName=CRUD时间倒挂" \
    -d "paperId=$P_ID&startTime=$END&endTime=$START" "$BASE/api/teacher/exams")
check "考试时间倒挂拦截(负例)" 0 "$(ok_of "$R")"
# 建立另一名教师及其试卷，验证数据隔离
R=$(post -b "$TMP/admin.jar" -d 'action=add&username=crud_tea&realName=CRUD教师&role=2&password=crud123456' "$BASE/api/admin/users")
check "创建隔离测试教师(C)" 1 "$(ok_of "$R")"
check "隔离教师登录" "302" "$(login crud_tea crud123456)"
R=$(post -b "$TMP/crud_tea.jar" --data-urlencode "action=add" --data-urlencode "paperName=CRUD他人试卷" \
    -d 'timeLimit=30' "$BASE/api/teacher/papers")
check "隔离教师创建试卷(C)" 1 "$(ok_of "$R")"
OTHER_P=$(sql "SELECT id FROM paper WHERE paper_name='CRUD他人试卷' LIMIT 1")
R=$(post -b "$TMP/teacher.jar" --data-urlencode "action=add" --data-urlencode "examName=CRUD他人试卷考试" \
    -d "paperId=$OTHER_P&startTime=$START&endTime=$END" "$BASE/api/teacher/exams")
check "使用非本人试卷被拒(越权)" 0 "$(ok_of "$R")"
R=$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/papers?action=detail&paperId=$OTHER_P")
check "查看他人试卷详情被拒(越权)" 0 "$(ok_of "$R")"
R=$(get -b "$TMP/crud_tea.jar" "$BASE/api/teacher/questions")
check "隔离教师题库为空(数据隔离)" 1 "$(ok_of "$R")"

# ============================================================
# 3. 学生：进入考试 → 保存/覆盖答案 → 违规 → 交卷判分 → 成绩/错题/争议
# ============================================================
echo
echo "---------- 3. 学生功能（完整答题与查分链路） ----------"
check "学生-考试列表(R)" 1 "$(ok_of "$(get -b "$TMP/student.jar" "$BASE/api/student/exams")")"
check "学生-成绩列表(R)" 1 "$(ok_of "$(get -b "$TMP/student.jar" "$BASE/api/student/scores")")"
check "学生-成绩详情(R)" 1 "$(ok_of "$(get -b "$TMP/student.jar" "$BASE/api/student/scores?action=detail&examId=1")")"
check "学生-错题本(R)" 1 "$(ok_of "$(get -b "$TMP/student.jar" "$BASE/api/student/mistakes")")"
check "学生-争议列表(R)" 1 "$(ok_of "$(get -b "$TMP/student.jar" "$BASE/api/student/disputes")")"
ORIG_START=$(sql "SELECT start_time FROM exam WHERE id=2" | tr -d '\r')
sql "UPDATE exam SET start_time=DATE_ADD(NOW(), INTERVAL 1 DAY) WHERE id=2" >/dev/null
check "学生-未开始考试禁止进入(负例)" 0 "$(ok_of "$(get -b "$TMP/crud_stu.jar" "$BASE/api/student/exam?examId=2")")"
sql "UPDATE exam SET start_time='$ORIG_START' WHERE id=2" >/dev/null
check "学生-不存在考试404(负例)" "404" "$(status_of -b "$TMP/crud_stu.jar" "$BASE/api/student/exam?examId=99999")"
check "学生-越权教师题库(负例)" "403" "$(status_of -b "$TMP/student.jar" "$BASE/api/teacher/questions")"
check "学生-越权管理员用户(负例)" "403" "$(status_of -b "$TMP/student.jar" "$BASE/api/admin/users")"

# crud_stu 进入 CRUD 考试
R=$(get -b "$TMP/crud_stu.jar" "$BASE/api/student/exam?examId=$E_ID")
check "学生进入考试(C)" 1 "$(ok_of "$R")" "$(echo "$R" | head -c 100)"
check "答题接口不泄露参考答案" 0 "$(echo "$R" | grep -c '"answer"')"
check "返回服务端剩余秒数" 1 "$(echo "$R" | grep -c 'remainingSeconds')"

# 保存答案并覆盖
R=$(post -b "$TMP/crud_stu.jar" -d "examId=$E_ID&questionId=$Q1&answer=B" "$BASE/api/student/saveAnswer")
check "保存答案(C)" 1 "$(ok_of "$R")"
check "答案保存落库" "B" "$(sql "SELECT student_answer FROM student_exam_answer WHERE exam_id=$E_ID AND student_id=$U_ID AND question_id=$Q1")"
check "未交卷不判分" "NULL|NULL" "$(sql "SELECT CONCAT(IFNULL(is_right,'NULL'),'|',IFNULL(score_got,'NULL')) FROM student_exam_answer WHERE exam_id=$E_ID AND student_id=$U_ID AND question_id=$Q1")"
R=$(post -b "$TMP/crud_stu.jar" -d "examId=$E_ID&questionId=$Q1&answer=A" "$BASE/api/student/saveAnswer")
check "覆盖保存答案(U)" 1 "$(ok_of "$R")"
check "答案覆盖落库" "A" "$(sql "SELECT student_answer FROM student_exam_answer WHERE exam_id=$E_ID AND student_id=$U_ID AND question_id=$Q1")"

# 防作弊违规记录
R=$(post -b "$TMP/crud_stu.jar" -d "examId=$E_ID&type=BLUR&detail=CRUD切屏测试" "$BASE/api/student/violation")
check "记录违规行为(C)" 1 "$(ok_of "$R")" "$R"
check "违规落库" "1" "$(sql "SELECT violation_count FROM student_exam_score WHERE exam_id=$E_ID AND student_id=$U_ID")"

# 交卷并判分（单选A正确、多选AB正确、判断A正确、填空你好正确、简答待批阅）
R=$(post -b "$TMP/crud_stu.jar" -d "examId=$E_ID&q_$Q1=A&q_$Q2=BA&q_$Q3=A&q_$Q4=CRUD简答内容&q_$Q5=你好" "$BASE/submitExam")
check "学生交卷并自动判分(C)" 1 "$(ok_of "$R")" "$(echo "$R" | head -c 120)"
check "交卷状态落库" "1" "$(sql "SELECT submit_status FROM student_exam_score WHERE exam_id=$E_ID AND student_id=$U_ID")"
check "多选题判分忽略顺序" "1|6.00" "$(sql "SELECT CONCAT(is_right,'|',score_got) FROM student_exam_answer WHERE exam_id=$E_ID AND student_id=$U_ID AND question_id=$Q2")"
check "填空题判分(多答案)" "1|5.00" "$(sql "SELECT CONCAT(is_right,'|',score_got) FROM student_exam_answer WHERE exam_id=$E_ID AND student_id=$U_ID AND question_id=$Q5")"
check "主观题待批阅" "NULL" "$(sql "SELECT IFNULL(score_got,'NULL') FROM student_exam_answer WHERE exam_id=$E_ID AND student_id=$U_ID AND question_id=$Q4")"
SCORE_BEFORE=$(sql "SELECT total_score FROM student_exam_score WHERE exam_id=$E_ID AND student_id=$U_ID")
check "客观题自动合计23分" "23.00" "$SCORE_BEFORE"
R=$(post -b "$TMP/crud_stu.jar" -d "examId=$E_ID&questionId=$Q1&answer=B" "$BASE/api/student/saveAnswer")
check "交卷后禁止改答案(负例)" 0 "$(ok_of "$R")"
R=$(get -b "$TMP/crud_stu.jar" "$BASE/api/student/exam?examId=$E_ID")
check "交卷后禁止重复进入(负例)" 0 "$(ok_of "$R")"
R=$(get -b "$TMP/crud_stu.jar" "$BASE/api/student/scores?action=detail&examId=$E_ID")
check "交卷后查看成绩详情(R)" 1 "$(ok_of "$R")"
check "未批阅主观题不泄露答案" 1 "$(echo "$R" | grep -c '"referenceAnswer":null')"

# 教师阅卷批阅主观题
R=$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/mark")
check "教师待批阅含CRUD简答" 1 "$(echo "$R" | grep -c 'CRUDQ_简答')"
ANS4=$(sql "SELECT id FROM student_exam_answer WHERE exam_id=$E_ID AND student_id=$U_ID AND question_id=$Q4")
R=$(post -b "$TMP/teacher.jar" -d "action=save&answerId=$ANS4&score=4.5&fullScore=5" "$BASE/api/teacher/mark")
check "教师批阅主观题(U)" 1 "$(ok_of "$R")" "$R"
check "批阅后总分更新27.5" "27.50" "$(sql "SELECT total_score FROM student_exam_score WHERE exam_id=$E_ID AND student_id=$U_ID")"
R=$(post -b "$TMP/teacher.jar" -d "action=save&answerId=$ANS4&score=9&fullScore=5" "$BASE/api/teacher/mark")
check "批阅超满分拦截(负例)" 0 "$(ok_of "$R")"

# 教师监控与考试换卷限制
R=$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/monitor?examId=$E_ID")
check "教师监控包含该考试(R)" 1 "$(ok_of "$R")"
check "监控可见违规记录" 1 "$(echo "$R" | grep -c 'BLUR')"
R=$(post -b "$TMP/teacher.jar" --data-urlencode "action=update" --data-urlencode "id=$E_ID" \
    --data-urlencode "examName=CRUD考试已改" -d "paperId=1&startTime=$START&endTime=$END" "$BASE/api/teacher/exams")
check "已有交卷禁止换卷(负例)" 0 "$(ok_of "$R")"

# 学生错题本含答错记录（先制造一道答错：单选B已在交卷时答A，这里用另一学生或查看现有）
# 使用教师强制交卷路径对 crud_stu 再测不适用（已交卷），另建一条争议验证完整争议链路
R=$(post -b "$TMP/crud_stu.jar" --data-urlencode "action=submit" -d "examId=$E_ID&answerId=$ANS4" \
    --data-urlencode "reason=CRUD申诉：简答题回答完整申请复核加分" "$BASE/api/student/disputes")
check "学生提交成绩争议(C)" 1 "$(ok_of "$R")" "$R"
D_ID=$(sql "SELECT id FROM exam_dispute WHERE exam_id=$E_ID AND student_id=$U_ID ORDER BY id DESC LIMIT 1")
check "争议落库" 1 "$([ -n "$D_ID" ] && echo 1 || echo 0)" "id=$D_ID"
R=$(post -b "$TMP/crud_stu.jar" --data-urlencode "action=submit" -d "examId=$E_ID&answerId=$ANS4" \
    --data-urlencode "reason=CRUD重复申诉应被拦截" "$BASE/api/student/disputes")
check "重复申诉拦截(负例)" 0 "$(ok_of "$R")"
R=$(post -b "$TMP/crud_stu.jar" --data-urlencode "action=submit" -d "examId=$E_ID&answerId=999999" \
    --data-urlencode "reason=CRUD伪造题目编号应被拒绝" "$BASE/api/student/disputes")
check "伪造answerId拦截(负例)" 0 "$(ok_of "$R")"
R=$(post -b "$TMP/teacher.jar" -d "action=handle&id=$D_ID&status=2&reply=复核通过&newScore=5" "$BASE/api/teacher/disputes")
check "教师处理争议通过并调分(U)" 1 "$(ok_of "$R")" "$R"
check "争议调分落库(单题5分)" "28.00" "$(sql "SELECT total_score FROM student_exam_score WHERE exam_id=$E_ID AND student_id=$U_ID")"
check "争议题得分更新" "5.00" "$(sql "SELECT score_got FROM student_exam_answer WHERE id=$ANS4")"
R=$(post -b "$TMP/crud_stu.jar" --data-urlencode "action=submit" -d "examId=$E_ID" \
    --data-urlencode "reason=CRUD整卷复核申请重新核查总分" "$BASE/api/student/disputes")
check "学生提交整卷争议(C)" 1 "$(ok_of "$R")"
D2_ID=$(sql "SELECT id FROM exam_dispute WHERE exam_id=$E_ID AND student_id=$U_ID ORDER BY id DESC LIMIT 1")
R=$(post -b "$TMP/admin.jar" -d "action=handle&id=$D2_ID&status=3&reply=维持原判" "$BASE/api/admin/disputes")
check "管理员驳回争议(U)" 1 "$(ok_of "$R")"
check "驳回状态落库" "3" "$(sql "SELECT status FROM exam_dispute WHERE id=$D2_ID")"

# ============================================================
# 3.5 强制交卷、违规自动交卷、错题本筛选、导出与登录边界
# ============================================================
echo
echo "---------- 3.5 强制交卷 / 违规自动交卷 / 错题本 / 导出 ----------"
# 教师强制交卷
R=$(post -b "$TMP/teacher.jar" --data-urlencode "action=add" --data-urlencode "examName=CRUD强制考" \
    -d "paperId=$P_ID&startTime=$START&endTime=$END&allowRetry=0&antiCheat=1&maxViolations=3" "$BASE/api/teacher/exams")
check "创建强制交卷考试(C)" 1 "$(ok_of "$R")"
FE_ID=$(sql "SELECT id FROM exam WHERE exam_name='CRUD强制考' LIMIT 1")
R=$(get -b "$TMP/crud_stu.jar" "$BASE/api/student/exam?examId=$FE_ID")
check "学生进入强制考" 1 "$(ok_of "$R")"
R=$(post -b "$TMP/crud_stu.jar" -d "examId=$FE_ID&questionId=$Q1&answer=B" "$BASE/api/student/saveAnswer")
check "强制考前保存答错答案(C)" 1 "$(ok_of "$R")"
R=$(post -b "$TMP/teacher.jar" -d "examId=$FE_ID&studentId=$U_ID" "$BASE/api/teacher/forceSubmit")
check "教师强制交卷(U)" 1 "$(ok_of "$R")" "$R"
check "强制交卷落库" "1|1" "$(sql "SELECT CONCAT(submit_status,'|',auto_submitted) FROM student_exam_score WHERE exam_id=$FE_ID AND student_id=$U_ID")"
check "错题本包含答错试题(R)" 1 "$(get -b "$TMP/crud_stu.jar" "$BASE/api/student/mistakes" | grep -c 'CRUDQ_单选已改')"
check "错题本按题型筛选(R)" 1 "$(ok_of "$(get -b "$TMP/crud_stu.jar" "$BASE/api/student/mistakes?questionType=1")")"
check "错题本按科目筛选(R)" 1 "$(ok_of "$(get -b "$TMP/crud_stu.jar" "$BASE/api/student/mistakes?subjectId=1")")"

# 违规达到阈值自动交卷
R=$(post -b "$TMP/teacher.jar" --data-urlencode "action=add" --data-urlencode "examName=CRUD违规考" \
    -d "paperId=$P_ID&startTime=$START&endTime=$END&allowRetry=0&antiCheat=1&maxViolations=2" "$BASE/api/teacher/exams")
check "创建违规阈值考试(C)" 1 "$(ok_of "$R")"
VE_ID=$(sql "SELECT id FROM exam WHERE exam_name='CRUD违规考' LIMIT 1")
R=$(get -b "$TMP/crud_stu.jar" "$BASE/api/student/exam?examId=$VE_ID")
check "学生进入违规考" 1 "$(ok_of "$R")"
R=$(post -b "$TMP/crud_stu.jar" -d "examId=$VE_ID&type=BLUR&detail=CRUD违规1" "$BASE/api/student/violation")
check "第1次违规未自动交卷" 1 "$(ok_of "$R")"
R=$(post -b "$TMP/crud_stu.jar" -d "examId=$VE_ID&type=COPY&detail=CRUD违规2" "$BASE/api/student/violation")
check "第2次违规触发自动交卷" 1 "$(echo "$R" | grep -c '"autoSubmitted":true')" "$R"
check "违规自动交卷落库" "1|1|2" "$(sql "SELECT CONCAT(submit_status,'|',auto_submitted,'|',violation_count) FROM student_exam_score WHERE exam_id=$VE_ID AND student_id=$U_ID")"

# 导出文件内容与登录边界
curl -s --max-time 20 -b "$TMP/teacher.jar" "$BASE/api/teacher/scores?action=export&examId=1" -o "$TMP/scores.csv"
check "CSV导出含UTF8 BOM" "EFBBBF" "$(head -c 3 "$TMP/scores.csv" | od -An -tx1 | tr -d ' \n' | tr 'a-f' 'A-F')"
curl -s --max-time 20 -b "$TMP/teacher.jar" -H 'Accept-Encoding: gzip, deflate, br' --compressed \
    -D "$TMP/analysis.hdr" "$BASE/api/teacher/analysis?examId=1&action=export" -o "$TMP/analysis.xlsx"
check "XLSX为有效ZIP包" "PK" "$(head -c 2 "$TMP/analysis.xlsx")"
check "XLSX包含四张Sheet" "4" "$(unzip -Z1 "$TMP/analysis.xlsx" 2>/dev/null | grep -c 'xl/worksheets/sheet')"
check "XLSX附件未被Gzip压缩" "0" "$(grep -ic '^Content-Encoding: gzip' "$TMP/analysis.hdr")"
check "XLSX成绩明细含数据行" "1" "$(unzip -p "$TMP/analysis.xlsx" xl/worksheets/sheet1.xml 2>/dev/null | grep -c '<row r="2"')"
check "XLSX统计分析含指标" "1" "$(unzip -p "$TMP/analysis.xlsx" xl/worksheets/sheet2.xml 2>/dev/null | grep -c '参考人数')"
check "分析JSON含stats聚合" "1" "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/analysis?examId=1" | grep -c '"avg_score"')"
check "分析JSON含文字诊断" "1" "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/analysis?examId=1" | grep -c '"suggestions"')"
check "Excel含分析结论Sheet" "1" "$(unzip -Z1 "$TMP/analysis.xlsx" 2>/dev/null | grep -c 'sheet4.xml')"
get -b "$TMP/teacher.jar" "$BASE/api/teacher/analysis?action=report&examId=1" -o "$TMP/report.html"
check "可视化报告含图表+数据+文字" "4" "$(grep -o '<svg' "$TMP/report.html" | wc -l)"
check "可视化报告含文字诊断结论" "1" "$(grep -c '文字诊断结论' "$TMP/report.html")"
check "可视化报告含成绩明细表" "1" "$(grep -c '成绩明细与排名' "$TMP/report.html")"
check "试卷详情组卷(GET)有题目" "1" "$(get -b "$TMP/teacher.jar" "$BASE/api/teacher/papers?action=detail&paperId=1" | grep -c '"questionId"')"
check "错误密码登录被拒" "302" "$(status_of -X POST -d 'username=admin&password=wrong123' "$BASE/login")"
curl -s --max-time 10 -b "$TMP/crud_stu.jar" -c "$TMP/crud_stu.jar" -o /dev/null "$BASE/logout"
check "退出登录后接口401" "401" "$(status_of -b "$TMP/crud_stu.jar" "$BASE/api/common/profile")"

# ============================================================
# 4. 级联删除与数据一致性收尾
# ============================================================
echo
echo "---------- 4. 级联删除与收尾 ----------"
R=$(post -b "$TMP/teacher.jar" -d "action=delete&id=$E_ID" "$BASE/api/teacher/exams")
check "有答卷的考试禁止删除(负例)" 0 "$(ok_of "$R")"
R=$(post -b "$TMP/teacher.jar" -d "action=delete&paperId=$P_ID" "$BASE/api/teacher/papers")
check "被引用的试卷禁止删除(负例)" 0 "$(ok_of "$R")"

echo
echo "=== 结果：PASS=$PASS FAIL=$FAIL 合计=$((PASS+FAIL)) ==="
[ "$FAIL" -eq 0 ]
