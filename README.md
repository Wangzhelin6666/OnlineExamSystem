# 基于 Java 的在线考试系统（OnlineExamSystem v3.1 · 面向超大规模场景的架构设计与模拟）

B/S 架构课程设计项目：Java Servlet + JDBC + MySQL + 原生 HTML/CSS/JavaScript（零前端框架依赖）。
在 v2 全功能（三角色管理、六题型题库、智能组卷、考试监控、防作弊、自动判分、主观批阅、学情分析、错题本、成绩争议、图表+数据+文字可视化报告）基础上，按「超大型、跨校区/跨省、高利害考试」创新点升级：答题本地事件流与 Service Worker 断点续考、服务端可信留痕与风险分级、前后端错峰准入、持久化异步削峰队列、热点多级缓存、总部—区域—考点多级考务指挥、隐私合规、知识图谱/平行卷/CAT 模拟与全链路可观测演练。

> **定位声明**：课程设计定位为「面向超大型场景的架构设计与模拟」，不声称已完成十万级生产实测；详见 [docs/07_超大规模架构设计与模拟方案.md](docs/07_超大规模架构设计与模拟方案.md)。

## 一、快速开始

| 项目 | 值 |
| --- | --- |
| 访问地址 | <http://localhost:8080/OnlineExamSystem/login.html> |
| 数据库 | MySQL 5.7.44，库名 `exam_system`，端口 3306 |
| Web 容器 | Apache Tomcat 9.0.111（Windows 服务 `Tomcat9`） |
| JDK | JDK 25（源码按 Java 8 语法编写，`javax.servlet` API 4.0.1） |
| 服务 | `Tomcat9`、`MySQL57_G`，均为自动启动 |
| 数据库可视化 | 浏览器版 <http://localhost:8080/dbmanager/>；桌面版 `G:\HeidiSQL\start_heidisql.bat` |

演示账号（密码均为 `123456`）：

| 账号 | 角色 | 说明 |
| --- | --- | --- |
| `admin` | 管理员 | 班级、用户、科目、公告、日志、考试监控、异议处理 |
| `teacher` | 教师 | 题库、智能组卷、试卷、考试、考试监控、考试分析、阅卷、成绩统计、争议处理 |
| `student` / `student2` | 学生 | 考试列表、在线答题、错题本、成绩查询、成绩争议 |

## 二、目录结构

```
OnlineExamSystem/
├── src/com/exam/              70+ 个 Java 源文件，编译产出 86 个 class
│   ├── entity/     实体类（含 v3 答题序号、设备指纹、风险与考试安全字段）
│   ├── util/       DBUtil、ConnectionPool、ExamCache、AsyncTaskEngine、Observability、
│   │               RuntimeConfig、AdmissionService、ArchiveService、JsonParser、
│   │               PasswordUtil、JsonUtil、LogUtil、Trie、SmartPaperUtil、XlsxWriter 等
│   ├── service/    ExamSubmitService（统一交卷判分）、AnswerEventService（事件流幂等防乱序）
│   ├── dao/        9 个数据访问类（含 AnalyticsDao 聚合分析）
│   ├── filter/     AuthFilter、GzipFilter、CacheHeaderFilter（静态缓存与答题 no-store）
│   ├── listener/   ExamStartupListener（节点注册、异步 worker 启动、指标巡检）
│   └── servlet/    BaseServlet + 35 个业务 Servlet
├── webapp/
│   ├── login.html、sw.js（Service Worker 离线队列）、css/style.css
│   ├── js/common.js、examTimer.js、examOfflineStore.js（IndexedDB 事件流）、
│   │   charts.js、dashboard.js、monitor.js、monitorProctor.js、examProctor.js、dispute.js
│   ├── admin/      11 个页面（含指挥巡考中心、运维与演练中心、全链路审计与合规）
│   ├── teacher/    13 个页面（含考前资格与核验、知识图谱与智能评价）
│   ├── student/    7 个页面（答题页集成 IndexedDB + SW + 水印 + 心跳 + 断点续考）
│   ├── common/     notice.html（三角色通用系统公告阅读页，展示完整正文）
│   └── WEB-INF/    web.xml、classes/db.properties、lib/mysql-connector-java-8.0.30.jar
├── database/exam_system.sql   建库建表 + v2/v3/v3.1 增量 + 演示数据脚本（30 张表）
├── database/upgrade_v2.sql / upgrade_v3.sql / upgrade_v3_1.sql   幂等升级脚本
├── lib/           javax.servlet-api-4.0.1.jar（仅编译期依赖）
├── dist/          OnlineExamSystem.war（可直接部署）
├── tests/smoke_test.sh            72 项接口冒烟测试
├── tests/full_crud_test.sh        231 项三角色全功能 CRUD 端到端测试
├── tests/v3_architecture_test.sh  63 项超大规模架构能力测试
├── tests/v3_1_capture_test.sh     38 项屏幕共享与不定时抓拍端到端测试
├── tests/notice_visibility_test.sh  39 项系统公告三角色可见性测试
├── tests/exam_time_window_test.sh   15 项答题时间窗口与超时兜底测试
└── docs/          课程设计交付文档与设计图（含 07 超大规模架构设计与模拟方案）
```

分层约定：`servlet`（控制层）→ `service`/`dao`（业务与数据访问层）→ `entity`（实体/数据传输），`util` 与 `filter` 为横切支撑；
前端通过 `js/common.js` 的 `api()` 统一以 JSON 与控制层交互，图表由零依赖 `js/charts.js`（SVG）绘制。

## 三、编译与部署

1. 导入数据库：`mysql -u root -p < database/exam_system.sql`；已有 v1 库执行 `mysql -u examuser -p exam_system < database/upgrade_v2.sql` 幂等升级。
2. 修改 `webapp/WEB-INF/classes/db.properties` 中的 `db.url` / `db.username` / `db.password`。
3. 编译：`javac -encoding UTF-8 -cp "lib/javax.servlet-api-4.0.1.jar;webapp/WEB-INF/lib/mysql-connector-java-8.0.30.jar" -d webapp/WEB-INF/classes $(find src -name "*.java")`（Windows 下 classpath 用 `;` 分隔）。
4. 打包：`jar cvf dist/OnlineExamSystem.war -C webapp .`
5. 部署：把 WAR 放入 Tomcat 的 `webapps/`，重启 Tomcat9。
6. 回归：`MYSQL_BIN="G:/mysqlchucun/MySQL57/bin/mysql.exe" bash tests/smoke_test.sh`（72 项接口冒烟）；完整功能验收：`bash tests/full_crud_test.sh`（231 项三角色 CRUD 端到端）；v3 架构能力验收：`bash tests/v3_architecture_test.sh`（63 项）；v3.1 屏幕共享与抓拍验收：`bash tests/v3_1_capture_test.sh`（38 项）；系统公告三角色可见性验收：`bash tests/notice_visibility_test.sh`（39 项）；答题时间窗口验收：`bash tests/exam_time_window_test.sh`（15 项，均自动清理测试数据）。

已有库升级顺序：`upgrade_v2.sql` → `upgrade_v3.sql` → `upgrade_v3_1.sql`（均幂等，可重复执行）。

详细步骤见 [docs/03_部署文档.md](docs/03_部署文档.md)。

## 四、v2 功能亮点（参考需求与界面增强）

| 模块 | 角色 | 功能说明 |
| --- | --- | --- |
| 可视化仪表盘 | 全部 | KPI 卡片、SVG 环形/柱状/折线/雷达图、近 7 天趋势、待办、最近考试、公告摘要与全文弹窗、连接池状态 |
| 系统公告 | 管理员发布；学生/教师/管理员均可查看 | 管理员发布/编辑/下线/查看全文；三角色侧栏「系统公告」页按标题或内容检索、左右分栏阅读完整正文；仪表盘点击公告直接弹出全文；下线公告仅管理员可见 |
| 六题型与题库增强 | 教师 | 单选/多选/判断/简答/填空/编程；知识点与解析、科目/难度/章节筛选、Trie 前缀联想检索、批量导入 |
| 智能组卷 | 教师 | 按题型配额、难度比例与知识点覆盖权重自动抽题，输出适配度评分并落库 |
| 考试监控 | 教师/管理员 | 实时在线人数、交卷进度、违规明细、15 秒自动刷新、教师强制交卷；屏幕共享实时预览、不定时截图抓拍、抓拍留痕复核 |
| 防作弊 | 学生 | 切屏/失焦/复制/粘贴/右键/开发者工具埋点，达阈值自动交卷并标记 `auto_submitted` |
| 考试深度分析 | 教师 | 成绩分布、逐题正确率、知识点掌握度、排名；三 Sheet `.xlsx` 导出（纯 JDK 实现） |
| 错题本 | 学生 | 按科目与题型筛选错题，查看正确率与解析 |
| 成绩争议 | 全部 | 学生提交申诉，教师/管理员受理并通过/驳回，支持事务内调整单题得分与总分重算 |
| 科目管理 | 管理员 | 科目编码、名称、状态维护，供题库/试卷/考试关联 |
| 统一交卷服务 | 系统 | 正常交卷、超时自动交卷、违规自动交卷、教师强制交卷共用 `ExamSubmitService` 事务判分；`ExamTimeService` 统一时间窗口（起算不早于准入时间，异常记录自动校正），超时/考试结束未交卷时按已保存答案兜底自动交卷并引导成绩页 |

## 四·五、v3 超大规模架构能力（面向超大型场景的架构设计与模拟）

| 方向 | 已落地能力 | 入口 / 文件 |
| --- | --- | --- |
| 答题不丢与断点续考 | IndexedDB 事件流 + Service Worker 离线重放 + 服务端幂等/防乱序 `seq` + 换设备恢复 | `sw.js`、`js/examOfflineStore.js`、`AnswerEventServlet`、`exam_answer_event` |
| 高并发与削峰 | 无状态节点心跳、存活探针、热点预热缓存、持久化异步队列、错峰批次准入 | `ExamStartupListener`、`HealthServlet`、`ExamCache`、`AsyncTaskEngine`、`exam_candidate` |
| 公平与安全 | 考前资格/人脸环境核验、服务端心跳与设备指纹、动态水印、题序与选项乱序、风险分级（人工终审）、隐私合规策略 | `AdmissionService`、`CandidateServlet`、`admin/audit.html`、`exam_audit_event` |
| 多级考务 | 总部—区域—考点、指挥巡考、离线应急包、延时/备用考场/答卷冻结 | `admin/command.html`、`CommandServlet` |
| 数据与智能评价 | 知识图谱、难度 P/区分度 D 质量回写、平行卷 A/B/C、CAT 模拟、辅助阅卷建议、数据中台报告 | `teacher/knowledgeGraph.html`、`KnowledgeGraphServlet`、`MarkServlet`、`/api/admin/dataHub/report` |
| 运维可观测 | 监控告警、模拟压测演练、灰度与考试隔离、历史答卷冷归档 | `admin/observability.html`、`ObservabilityServlet` |
| 屏幕共享与不定时抓拍（v3.1） | 教师/管理员下发共享请求、立即抓拍、随机区间（默认 45~150s）不定时抓拍；考生端 `getDisplayMedia` 主动授权、低帧率压缩上报、指令轮询与 ACK；画面预览/留痕复核/鉴权取图/合规审计 | `js/examProctor.js`、`js/monitorProctor.js`、`MonitorCaptureServlet`、`CaptureImageServlet`、`exam_monitor_signal`/`capture`/`share_state` |

## 五、交付文档清单

| 文档 | 内容 |
| --- | --- |
| `docs/01_数据库设计说明.md` | E-R 模型、逻辑结构、13 张表字段与约束、索引与编码约定 |
| `docs/02_系统架构与模块设计.md` | 分层架构、类图、模块划分、接口清单、关键算法与性能优化 |
| `docs/03_部署文档.md` | 环境、编译、数据库导入与 v2 升级、Tomcat 部署、常见故障 |
| `docs/04_测试用例与测试记录.md` | 正常/异常/边界用例、72 项冒烟 + 231 项全功能 CRUD 断言、执行记录与自评 |
| `docs/05_需求追踪矩阵.md` | 需求文档条款、评分表考核项 → 实现与文档落点 |
| `docs/06_项目分工与进度.md` | 选题论证、角色分工、协作规则、进度安排 |
| `docs/07_超大规模架构设计与模拟方案.md` | 超大型考试创新点逐项落地对照、核心链路、生产演进映射、压测思路与报告引用表述 |
| `docs/figures/` | 架构图、E-R 图、类图、业务流程图、数据流图、用例图、界面原型图 |
| `docs/report/` | 按课程设计报告模板生成的报告正文与图件 |

## 六、关键技术与性能特性

- **安全**：加盐 SHA-256 密码摘要（`S1$盐$摘要`）；`AuthFilter` 拦截全部角色页面与 API，实时核对数据库账号状态；DAO 全量 `PreparedStatement`；前端统一 `esc()` HTML 转义；教师 `teacher_id` 数据隔离。
- **考试公平**：题目接口严禁返回参考答案；截止时间由服务端 `start_answer_time + time_limit` 与 `exam.end_time` 取较早者计算；主观题未批阅前不泄露参考答案；`show_answer` 控制考后答案展示；题序按 `examId + studentId` 确定性打乱。
- **可靠性**：交卷使用 JDBC 事务，同时写入答题明细与总成绩；答题过程定时自动保存答案；草稿不进入教师阅卷队列。
- **性能优化**：
  - 轻量 `ConnectionPool`（最大 20、最小空闲 3、动态代理无侵入归还、借出复位归还标记避免泄漏）；
  - JDBC 服务端预编译与缓存（`useServerPrepStmts=true&cachePrepStmts=true&rewriteBatchedStatements=true`）；
  - `GzipFilter` 对 >1KB 的 API 响应启用 GZIP 压缩；
  - 13 张表复合索引覆盖高频查询；聚合 SQL 避免 N+1；批量导入事务化。

> 本系统仅供教学课程设计使用，不用于商用。
