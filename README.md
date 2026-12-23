# 基于 Java 的在线考试系统（OnlineExamSystem）

B/S 架构课程设计项目：Java Servlet + JDBC + MySQL + HTML/CSS/JavaScript。
实现管理员、教师、学生三类角色的用户与班级管理、题库组卷、考试发布、在线答题、客观题自动判分、主观题批阅、成绩统计导出、公告与操作日志。

## 一、快速开始

| 项目 | 值 |
| --- | --- |
| 访问地址 | <http://localhost:8080/OnlineExamSystem/login.html> |
| 数据库 | MySQL 5.7.44，库名 `exam_system`，端口 3306 |
| Web 容器 | Apache Tomcat 9.0.111（Windows 服务 `Tomcat9`） |
| JDK | JDK 25（源码按 Java 8 语法编写，`javax.servlet` API 4.0.1） |
| 服务 | `Tomcat9`、`MySQL57_G`，均为自动启动 |

演示账号（密码均为 `123456`）：

| 账号 | 角色 | 说明 |
| --- | --- | --- |
| `admin` | 管理员 | 班级、用户、公告、日志管理 |
| `teacher` | 教师 | 题库、试卷、考试、阅卷、成绩统计 |
| `student` / `student2` | 学生 | 考试列表、在线答题、成绩查询 |

## 二、目录结构

```
OnlineExamSystem/
├── src/com/exam/
│   ├── entity/     8 个实体类（User、ClassInfo、Question、Paper、PaperQuestion、Exam、StudentAnswer、StudentScore）
│   ├── util/       DBUtil、PasswordUtil、JsonUtil、LogUtil、DBUti（兼容别名）
│   ├── dao/        8 个数据访问类（UserDao、ClassInfoDao、QuestionDao、PaperDao、ExamDao、ScoreDao、NoticeDao、LogDao）
│   ├── filter/     AuthFilter（登录状态 + 角色 + 账号实时状态校验）
│   └── servlet/    BaseServlet + 17 个业务 Servlet
├── webapp/
│   ├── login.html、css/style.css、js/common.js、js/examTimer.js
│   ├── admin/      5 个页面（首页、班级、用户、公告、日志）
│   ├── teacher/    6 个页面（首页、题库、试卷、考试、阅卷、成绩统计）
│   ├── student/    4 个页面（首页、考试列表、答题页、成绩页）
│   └── WEB-INF/    web.xml、classes/db.properties、lib/mysql-connector-java-8.0.30.jar
├── database/exam_system.sql   建库建表 + 演示数据脚本
├── lib/           javax.servlet-api-4.0.1.jar（仅编译期依赖）
├── dist/          OnlineExamSystem.war（可直接部署）
└── docs/          课程设计交付文档与设计图
```

分层约定：`servlet`（控制层）→ `dao`（数据访问层）→ `entity`（实体/数据传输），`util` 与 `filter` 为横切支撑；
前端页面通过 `js/common.js` 的 `api()` 统一以 JSON 与控制层交互，无 JSP、无第三方前端框架。

## 三、编译与部署

1. 导入数据库：`mysql -u root -p < database/exam_system.sql`
2. 修改 `webapp/WEB-INF/classes/db.properties` 中的 `db.url` / `db.username` / `db.password`
3. 编译：`javac -encoding UTF-8 -cp "lib/javax.servlet-api-4.0.1.jar;webapp/WEB-INF/lib/mysql-connector-java-8.0.30.jar" -d webapp/WEB-INF/classes $(find src -name "*.java")`
4. 打包：`jar cvf dist/OnlineExamSystem.war -C webapp .`（Windows 下路径分隔符用 `;`）
5. 部署：把 WAR 放入 Tomcat 的 `webapps/`，重启 Tomcat9

详细步骤见 [docs/03_部署文档.md](docs/03_部署文档.md)。

## 四、交付文档清单

| 文档 | 内容 |
| --- | --- |
| `docs/01_数据库设计说明.md` | E-R 模型、逻辑结构、10 张表字段与约束、编码约定 |
| `docs/02_系统架构与模块设计.md` | 四层架构、类图、模块划分、接口清单、关键算法流程 |
| `docs/03_部署文档.md` | 环境、编译、数据库导入、Tomcat 部署、常见故障 |
| `docs/04_测试用例与测试记录.md` | 正常/异常/边界用例、执行记录、结果分析与自评 |
| `docs/05_需求追踪矩阵.md` | 需求文档条款、评分表考核项 → 实现与文档落点 |
| `docs/06_项目分工与进度.md` | 选题论证、角色分工、协作规则、进度安排 |
| `docs/figures/` | 架构图、E-R 图、类图、业务流程图、数据流图、用例图、界面原型图 |
| `docs/report/` | 按课程设计报告模板生成的报告正文与图件 |

## 五、关键技术特性

- **安全**：加盐 SHA-256 密码摘要（`S1$盐$摘要`）；`AuthFilter` 拦截全部角色页面与 API，实时核对数据库账号状态；DAO 全量使用 `PreparedStatement`；前端统一 `esc()` HTML 转义。
- **考试公平**：题目接口严禁返回参考答案；截止时间由服务端 `start_answer_time + time_limit` 与 `exam.end_time` 取较早者计算，前端仅展示；`submit_status` + 唯一键防重复交卷。
- **可靠性**：交卷使用 JDBC 事务，同时写入答题明细与总成绩；答题过程定时自动保存答案。
- **数据隔离**：教师端题库、试卷、考试、阅卷、成绩按 `teacher_id` 过滤。

> 本系统仅供教学课程设计使用，不用于商用。
