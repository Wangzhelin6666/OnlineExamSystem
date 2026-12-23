# -*- coding: utf-8 -*-
"""生成课程设计报告所需 7 张设计图的 HTML（含内联 SVG）。
配合 screenshot_figures.sh 用 Edge 无头模式导出 PNG。
"""
import os

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'src')
os.makedirs(OUT, exist_ok=True)

BLUE, BLUE_L = '#2563eb', '#eff6ff'
GREEN, GREEN_L = '#059669', '#ecfdf5'
ORANGE, ORANGE_L = '#d97706', '#fffbeb'
PURPLE, PURPLE_L = '#7c3aed', '#f5f3ff'
GRAY, GRAY_L, LINE, TEXT = '#64748b', '#f8fafc', '#94a3b8', '#1e293b'


def esc(s):
    return (str(s).replace('&', '&amp;').replace('<', '&lt;').replace('>', '&gt;'))


def box(x, y, w, h, title, sub='', fill='#ffffff', stroke=LINE, ts=15, ss=11, radius=8):
    o = [f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{radius}" fill="{fill}" stroke="{stroke}" stroke-width="1.6"/>']
    if sub:
        o.append(f'<text x="{x+w/2}" y="{y+22}" text-anchor="middle" font-size="{ts}" font-weight="700" fill="{TEXT}">{esc(title)}</text>')
        lines = sub.split('|')
        for i, s in enumerate(lines):
            o.append(f'<text x="{x+w/2}" y="{y+42+i*17}" text-anchor="middle" font-size="{ss}" fill="{GRAY}">{esc(s)}</text>')
    else:
        o.append(f'<text x="{x+w/2}" y="{y+h/2+5}" text-anchor="middle" font-size="{ts}" font-weight="600" fill="{TEXT}">{esc(title)}</text>')
    return ''.join(o)


def txt(x, y, s, size=12, anchor='middle', fill=TEXT, bold=False, family=''):
    w = ' font-weight="700"' if bold else ''
    f = f' font-family="{family}"' if family else ''
    return f'<text x="{x}" y="{y}" text-anchor="{anchor}" font-size="{size}" fill="{fill}"{w}{f}>{esc(s)}</text>'


def arrow(x1, y1, x2, y2, color=GRAY, dash=False, label='', lx=None, ly=None, width=1.6):
    d = ' stroke-dasharray="5,4"' if dash else ''
    o = [f'<line x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}" stroke="{color}" stroke-width="{width}"{d} marker-end="url(#ar_{color[1:]})"/>']
    if label:
        o.append(txt(lx if lx is not None else (x1+x2)/2, ly if ly is not None else (y1+y2)/2-6, label, 11, fill=color))
    return ''.join(o)


def path_arrow(points, color=GRAY, dash=False, label='', lx=0, ly=0):
    d = ' stroke-dasharray="5,4"' if dash else ''
    p = ' '.join(f'{x},{y}' for x, y in points)
    o = [f'<polyline points="{p}" fill="none" stroke="{color}" stroke-width="1.6"{d} marker-end="url(#ar_{color[1:]})"/>']
    if label:
        o.append(txt(lx, ly, label, 11, fill=color))
    return ''.join(o)


def svg(w, h, body, title, subtitle=''):
    colors = [BLUE, GREEN, ORANGE, PURPLE, GRAY, LINE]
    defs = ''.join(
        f'<marker id="ar_{c[1:]}" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">'
        f'<path d="M 0 0 L 10 5 L 0 10 z" fill="{c}"/></marker>' for c in colors)
    head = (f'<text x="40" y="42" font-size="23" font-weight="700" fill="{TEXT}">{esc(title)}</text>'
            f'<text x="40" y="66" font-size="12" fill="{GRAY}">{esc(subtitle)}</text>'
            f'<line x1="40" y1="78" x2="{w-40}" y2="78" stroke="{LINE}" stroke-width="1.4"/>')
    return (f'<!DOCTYPE html><html><head><meta charset="utf-8"><style>'
            f'body{{margin:0;padding:0;background:#fff;font-family:"Microsoft YaHei","Segoe UI",sans-serif;}}'
            f'svg{{display:block;}}</style></head><body>'
            f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}">'
            f'<defs>{defs}</defs><rect width="{w}" height="{h}" fill="#ffffff"/>{head}{body}</svg></body></html>')


def save(name, content):
    with open(os.path.join(OUT, name + '.html'), 'w', encoding='utf-8') as f:
        f.write(content)


# ============ 01 总体架构图 ============
b = []
layers = [
    (110, '① 表现层 Browser', BLUE_L, BLUE,
     ['HTML5 / CSS3 / 原生 JavaScript',
      'login.html · admin/* (5页) · teacher/* (6页) · student/* (4页)',
      'style.css · common.js(api/esc/toast/confirmBox) · examTimer.js']),
    (250, '② 控制层 Servlet / Filter', GREEN_L, GREEN,
     ['AuthFilter（会话 + 角色 + 账号实时状态）',
      'BaseServlet（统一 JSON 响应 / 参数解析） + 17 个业务 Servlet',
      '@WebServlet 注解注册 · 统一 {ok, code, msg, data} 响应结构']),
    (390, '③ 数据访问层 DAO / 工具层', ORANGE_L, ORANGE,
     ['UserDao · ClassInfoDao · QuestionDao · PaperDao · ExamDao · ScoreDao · NoticeDao · LogDao',
      'entity: 8 个 POJO    util: DBUtil / PasswordUtil / JsonUtil / LogUtil',
      'JDBC PreparedStatement 参数化 · 事务提交/回滚 · teacher_id 数据隔离']),
    (530, '④ 数据层 MySQL 5.7.44 / InnoDB', PURPLE_L, PURPLE,
     ['exam_system：class · user · question · paper · paper_question · exam',
      'student_exam_answer · student_exam_score · sys_log · notice（共 10 张表）',
      '外键 / 唯一约束 / 事务 / utf8mb4']),
]
for y, name, fill, color, lines in layers:
    b.append(f'<rect x="60" y="{y}" width="880" height="108" rx="8" fill="{fill}" stroke="{color}" stroke-width="1.6"/>')
    b.append(txt(85, y + 24, name, 14, 'start', color, True))
    for i, s in enumerate(lines):
        b.append(txt(85, y + 50 + i * 22, s, 12, 'start', TEXT if i else color, i == 0))
for y in (218, 358, 498):
    b.append(arrow(500, y + 8, 500, y + 26, BLUE))
b.append(txt(955, 170, 'HTTP', 12, 'end', GRAY, True))
b.append(txt(955, 310, 'JSON', 12, 'end', GRAY, True))
b.append(txt(955, 450, 'JDBC/SQL', 12, 'end', GRAY, True))
b.append(txt(500, 668, '请求链路：浏览器 → Tomcat → AuthFilter → Servlet → DAO → MySQL；响应统一 JSON，页面级越权 302，接口级 401/403', 12))
save('01_总体架构图', svg(1000, 700, ''.join(b), '图 1  系统总体架构图', 'B/S 四层架构：表现层、控制层、数据访问层、数据层；单向依赖，无第三方框架'))

# ============ 02 E-R 图 ============
b = []
ents = [
    (60, 110, 160, 76, 'class 班级', 'id(PK) · class_name', BLUE_L, BLUE),
    (60, 250, 160, 76, 'user 用户', 'id(PK) · username', BLUE_L, BLUE),
    (60, 400, 160, 76, 'notice 公告', 'id(PK) · title', GRAY_L, GRAY),
    (60, 530, 160, 76, 'sys_log 日志', 'id(PK) · operation', GRAY_L, GRAY),
    (320, 110, 180, 76, 'question 试题', 'id(PK) · question_type', GREEN_L, GREEN),
    (320, 250, 180, 76, 'paper 试卷', 'id(PK) · total_score', GREEN_L, GREEN),
    (320, 400, 180, 92, 'paper_question', 'paper_id(FK) · question_id(FK)', PURPLE_L, PURPLE),
    (320, 550, 180, 76, 'exam 考试', 'id(PK) · paper_id(FK)', ORANGE_L, ORANGE),
    (620, 130, 200, 92, 'student_exam_answer', 'exam_id · student_id · question_id', ORANGE_L, ORANGE),
    (620, 400, 200, 92, 'student_exam_score', 'exam_id · student_id · submit_status', ORANGE_L, ORANGE),
]
for x, y, w, h, t, s, f, c in ents:
    b.append(box(x, y, w, h, t, s, f, c, 13, 10))
links = [
    (140, 186, 140, 250, '1', 'N', '所属'),
    (140, 326, 140, 400, '1', 'N', '发布'),
    (140, 326, 140, 530, '1', 'N', '操作'),
    (140, 288, 320, 148, '1', 'N', '录入'),
    (140, 288, 320, 288, '1', 'N', '创建'),
    (410, 186, 410, 400, '1', 'N', '组卷 M:N'),
    (410, 326, 410, 400, '1', 'N', ''),
    (410, 326, 410, 550, '1', 'N', '选用'),
    (500, 588, 720, 492, '1', 'N', '产生成绩'),
    (500, 588, 720, 222, '1', 'N', '产生答题'),
    (220, 288, 720, 446, '1', 'N', '考生'),
]
for x1, y1, x2, y2, c1, c2, lb in links:
    b.append(arrow(x1, y1, x2, y2, LINE, True, lb))
b.append(txt(860, 300, '实线为实体联系', 11, 'start', GRAY))
b.append(txt(860, 322, '1:N / M:N 为基数', 11, 'start', GRAY))
b.append(txt(860, 344, 'PK 主键 / FK 外键', 11, 'start', GRAY))
b.append(txt(860, 380, 'quiz 数据模型', 13, 'start', TEXT, True))
b.append(txt(860, 402, '满足第三范式', 11, 'start', GRAY))
b.append(txt(860, 424, '派生总分有意冗余', 11, 'start', GRAY))
b.append(txt(500, 676, '实体 10 个；主键、外键、唯一键与编码约定详见《01_数据库设计说明》', 12))
save('02_ER图', svg(1000, 700, ''.join(b), '图 2  数据库 E-R 图', '实体、联系与基数（1:N / M:N），实体框内列出关键属性'))

# ============ 03 类图 ============
b = []
b.append(box(370, 100, 260, 96, '<<abstract>> BaseServlet', '+ currentUser(req): User|+ ok/fail(resp, …)|+ param / intParam …', BLUE_L, BLUE, 14, 11))
b.append(box(60, 260, 250, 100, '登录与权限类', 'LoginServlet · LogoutServlet|ProfileServlet · ChangePasswordServlet|AuthFilter（依赖 UserDao）', GREEN_L, GREEN, 14, 10))
b.append(box(370, 260, 260, 100, '业务 Servlet（17 个）', 'QuestionServlet · PaperServlet|ExamServlet · ExamPageServlet|SaveAnswerServlet · SubmitExamServlet|MarkServlet · ScoreQueryServlet …', GREEN_L, GREEN, 14, 10))
b.append(box(690, 260, 250, 100, '管理端 Servlet', 'UserManageServlet|ClassManageServlet|NoticeServlet · LogServlet', GREEN_L, GREEN, 14, 10))
b.append(box(60, 430, 400, 110, 'DAO 层（8 个）', 'UserDao · ClassInfoDao · QuestionDao · PaperDao|ExamDao · ScoreDao · NoticeDao · LogDao|+ 参数化 SQL / 事务 / teacher_id 隔离', ORANGE_L, ORANGE, 14, 10))
b.append(box(520, 430, 420, 110, 'entity（8 个 POJO） / util（5 个）', 'User · ClassInfo · Question · Paper · PaperQuestion|Exam · StudentAnswer · StudentScore|DBUtil · PasswordUtil · JsonUtil · LogUtil · DBUti', PURPLE_L, PURPLE, 14, 10))
b.append(arrow(500, 196, 500, 260, BLUE, label='继承 △', lx=530, ly=232))
b.append(arrow(310, 310, 370, 310, GRAY, dash=True))
b.append(arrow(630, 310, 690, 310, GRAY, dash=True))
b.append(path_arrow([(500, 360), (500, 395), (260, 395), (260, 430)], GRAY, True, '依赖', 380, 390))
b.append(path_arrow([(500, 360), (500, 395), (730, 395), (730, 430)], GRAY, True, '依赖', 740, 390))
b.append(arrow(460, 485, 520, 485, GRAY, dash=True, label='承载数据', lx=490, ly=475))
b.append(txt(500, 590, '分层依赖方向：servlet → dao → util / entity（单向、无循环）；AuthFilter 横切全部请求', 12))
b.append(txt(500, 620, 'DBUti 为早期代码命名兼容别名，委托 DBUtil 实现', 12, fill=GRAY))
save('03_类图', svg(1000, 660, ''.join(b), '图 3  系统类图（分层视图）', '控制层继承 BaseServlet，依赖 DAO 层；entity / util 为横切支撑'))

# ============ 04 业务流程图 ============
b = []
lanes = [('系统管理员', BLUE_L, BLUE), ('教师', GREEN_L, GREEN), ('学生', ORANGE_L, ORANGE), ('系统', PURPLE_L, PURPLE)]
for i, (name, f, c) in enumerate(lanes):
    y = 100 + i * 138
    b.append(f'<rect x="40" y="{y}" width="920" height="128" rx="6" fill="{f}" fill-opacity="0.35" stroke="{c}" stroke-opacity="0.35"/>')
    b.append(txt(58, y + 26, name, 13, 'start', c, True))
# (泳道, x, y, 宽, 名称)
steps = [
    (0, 170, 156, 150, '维护班级信息'), (0, 360, 156, 150, '维护师生账号'),
    (1, 170, 294, 150, '录入试题/建题库'), (1, 360, 294, 150, '选题组卷'),
    (1, 550, 294, 150, '发布考试'), (1, 780, 294, 150, '批阅主观题'),
    (2, 550, 432, 140, '查看考试列表'), (2, 720, 432, 140, '进入考试答题'), (2, 840, 432, 110, '查询成绩'),
    (3, 170, 570, 180, '服务端计时/自动保存'), (3, 400, 570, 170, '客观题自动判分'), (3, 620, 570, 170, '成绩汇总/发布'),
]
for lane, x, y, w, label in steps:
    b.append(box(x, y, w, 54, label, '', '#ffffff', lanes[lane][2], 12))
# 主链路箭头
b.append(arrow(320, 183, 360, 183, BLUE))
b.append(path_arrow([(510, 210), (510, 255), (245, 255), (245, 294)], BLUE, label='账号就绪', lx=380, ly=248))
b.append(arrow(320, 321, 360, 321, GREEN))
b.append(arrow(510, 321, 550, 321, GREEN))
b.append(path_arrow([(625, 348), (625, 432)], GREEN, label='开放考试', lx=680, ly=395))
b.append(arrow(690, 459, 720, 459, ORANGE))
b.append(path_arrow([(790, 486), (790, 520), (260, 520), (260, 570)], ORANGE, label='交卷', lx=620, ly=512))
b.append(arrow(350, 597, 400, 597, PURPLE))
b.append(arrow(570, 597, 620, 597, PURPLE))
b.append(path_arrow([(705, 570), (705, 545), (855, 545), (855, 348)], PURPLE, dash=True, label='待批阅(主观题)', lx=790, ly=540))
b.append(path_arrow([(930, 321), (945, 321), (945, 655), (705, 655), (705, 624)], PURPLE, dash=True, label='批阅完成', lx=830, ly=648))
b.append(path_arrow([(705, 570), (705, 500), (895, 500), (895, 486)], PURPLE, label='成绩发布', lx=830, ly=492))
b.append(txt(500, 666, '泳道自上而下：基础数据维护 → 组卷发布 → 学生答题 → 系统判分与成绩发布；虚线为主观题批阅回路', 11, fill=GRAY))
save('04_业务流程图', svg(1000, 680, ''.join(b), '图 4  业务流程图', '管理员 / 教师 / 学生 / 系统 四泳道，覆盖从基础数据维护到成绩发布的完整主链路'))

# ============ 05 数据流图 ============
b = []
# 外部实体
for x, y, t in [(50, 120, '管理员'), (50, 300, '教师'), (50, 500, '学生')]:
    b.append(box(x, y, 110, 56, t, '', BLUE_L, BLUE, 14))
# 加工（圆角圆）
procs = [(260, 110, '1.0', '登录鉴权'), (260, 260, '2.0', '题库与组卷'), (260, 410, '3.0', '考试发布'),
         (260, 540, '4.0', '在线答题'), (560, 200, '5.0', '判分与成绩')]
for x, y, no, name in procs:
    b.append(f'<circle cx="{x+55}" cy="{y+28}" r="48" fill="{GREEN_L}" stroke="{GREEN}" stroke-width="1.8"/>')
    b.append(txt(x+55, y+24, no, 13, fill=GREEN, bold=True))
    b.append(txt(x+55, y+44, name, 12, fill=TEXT))
# 数据存储
stores = [(480, 100, 'D1 用户/班级'), (480, 300, 'D2 题库/试卷'), (480, 430, 'D3 考试安排'), (760, 400, 'D4 答卷/成绩')]
for x, y, t in stores:
    b.append(f'<rect x="{x}" y="{y}" width="180" height="56" fill="{ORANGE_L}" stroke="{ORANGE}" stroke-width="1.6"/>')
    b.append(f'<line x1="{x}" y1="{y+16}" x2="{x+180}" y2="{y+16}" stroke="{ORANGE}"/>')
    b.append(txt(x+90, y+38, t, 13, fill=TEXT, bold=True))
# 数据流
b.append(arrow(160, 148, 260, 138, BLUE, label='账号/密码', lx=210, ly=132))
b.append(arrow(160, 328, 260, 288, BLUE, label='试题/组卷请求', lx=210, ly=300))
b.append(arrow(160, 528, 260, 568, BLUE, label='作答/交卷', lx=210, ly=540))
b.append(arrow(370, 138, 480, 128, GRAY, label='读取账号', lx=425, ly=120))
b.append(arrow(370, 288, 480, 328, GRAY, label='存取试题', lx=425, ly=300))
b.append(arrow(370, 438, 480, 458, GRAY, label='写入考试', lx=425, ly=440))
b.append(path_arrow([(370, 568), (420, 568), (420, 620), (850, 620), (850, 456)], GRAY, label='答卷明细', lx=620, ly=612))
b.append(path_arrow([(370, 248), (560, 248)], GRAY, label='试卷题目', lx=465, ly=240))
b.append(path_arrow([(370, 458), (420, 458), (420, 380), (560, 248)], GRAY))
b.append(path_arrow([(615, 228), (700, 228), (700, 400)], GRAY, label='判分结果', lx=680, ly=320))
b.append(arrow(660, 328, 760, 428, GRAY, label='批阅分数', lx=720, ly=370))
b.append(txt(500, 668, '外部实体（蓝） · 加工（绿） · 数据存储（橙） · 数据流（箭头+标签）', 12, fill=GRAY))
save('05_数据流图', svg(1000, 690, ''.join(b), '图 5  系统数据流图（DFD）', '0 层数据流：外部实体、5 个加工、4 个数据存储及带标签的数据流'))

# ============ 06 用例图 ============
b = []
b.append(f'<rect x="270" y="100" width="620" height="520" rx="10" fill="#ffffff" stroke="{LINE}" stroke-width="1.8" stroke-dasharray="6,4"/>')
b.append(txt(580, 128, '在线考试系统（系统边界）', 14, fill=GRAY, bold=True))
# 参与者
def actor(x, y, name, color):
    o = [f'<circle cx="{x}" cy="{y}" r="12" fill="none" stroke="{color}" stroke-width="2"/>',
         f'<line x1="{x}" y1="{y+12}" x2="{x}" y2="{y+42}" stroke="{color}" stroke-width="2"/>',
         f'<line x1="{x-18}" y1="{y+22}" x2="{x+18}" y2="{y+22}" stroke="{color}" stroke-width="2"/>',
         f'<line x1="{x}" y1="{y+42}" x2="{x-16}" y2="{y+64}" stroke="{color}" stroke-width="2"/>',
         f'<line x1="{x}" y1="{y+42}" x2="{x+16}" y2="{y+64}" stroke="{color}" stroke-width="2"/>',
         txt(x, y+84, name, 13, fill=color, bold=True)]
    return ''.join(o)
b.append(actor(120, 180, '系统管理员', BLUE))
b.append(actor(120, 400, '教师', GREEN))
b.append(actor(910, 400, '学生', ORANGE))
usecases = [
    (420, 170, 'UC01 登录 / 退出'), (600, 170, 'UC02 班级与用户管理'), (780, 170, 'UC09 公告与日志'),
    (420, 275, 'UC03 题库与组卷'), (600, 275, 'UC04 发布考试'), (780, 275, 'UC08 成绩查询统计'),
    (420, 380, 'UC07 主观题批阅'), (600, 380, 'UC06 客观题自动判分'), (780, 380, 'UC05 在线答题'),
    (600, 490, '答卷自动保存 / 超时交卷（include）'),
]
for x, y, t in usecases:
    b.append(f'<ellipse cx="{x}" cy="{y}" rx="82" ry="26" fill="{BLUE_L}" stroke="{BLUE}" stroke-width="1.5"/>')
    b.append(txt(x, y+4, t, 11, fill=TEXT))
# 连线
for a, u in [((138, 230), (360, 180)), ((138, 450), (360, 320)), ((138, 450), (520, 285)), ((138, 450), (520, 390)),
             ((892, 450), (720, 380)), ((892, 450), (720, 285)), ((138, 230), (540, 175)), ((138, 230), (720, 175))]:
    b.append(arrow(a[0], a[1], u[0], u[1], LINE))
b.append(arrow(600, 352, 600, 464, GREEN, dash=True, label='<<include>>', lx=670, ly=410))
b.append(arrow(682, 490, 680, 300, ORANGE, dash=True, label='<<extend>>', lx=760, ly=540))
b.append(txt(500, 660, 'UC05 包含 UC06；UC07 扩展 UC06（含主观题时）；全部用例以 UC01 登录为前置', 12, fill=GRAY))
save('06_用例图', svg(1000, 680, ''.join(b), '图 6  系统用例图', '三类参与者、系统边界、9 个核心用例及 include / extend 关系'))

# ============ 07 界面原型图 ============
b = []
def mock(x, y, w, h, title, rows, accent):
    o = [f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="8" fill="#ffffff" stroke="{LINE}" stroke-width="1.6"/>',
         f'<rect x="{x}" y="{y}" width="{w}" height="34" rx="8" fill="{accent}"/>',
         f'<rect x="{x}" y="{y+26}" width="{w}" height="8" fill="{accent}"/>',
         txt(x+12, y+22, title, 12, 'start', '#ffffff', True)]
    yy = y + 50
    for kind, label in rows:
        if kind == 'head':
            o.append(f'<rect x="{x+12}" y="{yy}" width="{w-24}" height="18" fill="{GRAY_L}"/>')
            o.append(txt(x+20, yy+13, label, 10, 'start', GRAY))
        elif kind == 'btn':
            o.append(f'<rect x="{x+12}" y="{yy}" width="90" height="24" rx="4" fill="{accent}"/>')
            o.append(txt(x+57, yy+16, label, 10, 'start' if False else 'middle', '#ffffff'))
        elif kind == 'bar':
            o.append(f'<rect x="{x+12}" y="{yy}" width="{w-24}" height="16" rx="3" fill="{BLUE_L}"/>')
            o.append(txt(x+20, yy+12, label, 10, 'start', BLUE))
        elif kind == 'card':
            o.append(f'<rect x="{x+12}" y="{yy}" width="{w-24}" height="30" rx="4" fill="{GRAY_L}" stroke="{LINE}"/>')
            o.append(txt(x+20, yy+19, label, 10, 'start', TEXT))
        else:
            o.append(txt(x+20, yy+10, label, 10, 'start', GRAY))
        yy += 34 if kind in ('card', 'btn') else 24
    return ''.join(o)
b.append(mock(50, 105, 430, 240, '登录页 login.html', [('card','账号输入框'),('card','密码输入框'),('btn','登录'),('text','演示账号：admin / teacher / student'),('text','统一卡片式布局 + 错误提示')], BLUE))
b.append(mock(520, 105, 430, 240, '管理员首页 admin/home.html', [('bar','顶部导航：首页 | 班级 | 用户 | 公告 | 日志'),('card','统计卡片：班级 / 用户 / 试题数'),('card','公告列表（esc 转义渲染）'),('text','角色导航由 common.js 生成'),('text','Toast / confirmBox 统一反馈')], GREEN))
b.append(mock(50, 370, 430, 250, '教师题库 teacher/questionList.html', [('bar','题型 / 难度 / 章节 筛选栏'),('head','题干 | 题型 | 难度 | 分值 | 操作'),('text','Java 中用于实现接口的关键字是？'),('text','Servlet 生命周期 · 多选题 …'),('btn','新增试题')], ORANGE))
b.append(mock(520, 370, 430, 250, '学生答题页 student/examPage.html', [('bar','⏱ 剩余时间 28:35（醒目倒计时）'),('card','左栏：按题型分组答题卡 + 保存/交卷'),('card','右栏：单题卡片 + 上一题/下一题'),('text','自动保存状态提示 · 页面内确认弹窗'),('text','双栏布局，切题方便')], PURPLE))
b.append(txt(500, 660, '统一组件：导航栏 / 卡片 / 表格 / 表单 / 模态框 / Toast / 确认弹窗；所有列表输出经 esc() 转义', 12, fill=GRAY))
save('07_界面原型图', svg(1000, 680, ''.join(b), '图 7  主要界面原型图', '覆盖登录、管理员首页、教师题库、学生答题页四类主要页面，风格与导航统一'))

print('生成完成：', len([f for f in os.listdir(OUT) if f.endswith('.html') and f != 'test.html']), '个 HTML')
