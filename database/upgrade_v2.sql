-- ============================================================
-- 在线考试系统 v2 增量升级脚本（兼容 MySQL 5.7 / 8.0）
-- 用途：在保留现有 exam_system 数据的前提下，新增科目管理、
--       防作弊监控、成绩争议、智能组卷、学情分析所需字段与索引。
-- 执行：mysql -u examuser -p123456 -D exam_system < upgrade_v2.sql
-- 说明：本脚本可重复执行（幂等）。
-- ============================================================

USE exam_system;

DROP PROCEDURE IF EXISTS `exam_add_col`;
DROP PROCEDURE IF EXISTS `exam_add_idx`;
DELIMITER $$
CREATE PROCEDURE `exam_add_col`(IN tbl VARCHAR(64), IN col VARCHAR(64), IN ddl VARCHAR(500))
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = tbl AND COLUMN_NAME = col) THEN
        SET @s = CONCAT('ALTER TABLE `', tbl, '` ADD COLUMN ', ddl);
        PREPARE stmt FROM @s; EXECUTE stmt; DEALLOCATE PREPARE stmt;
    END IF;
END$$
CREATE PROCEDURE `exam_add_idx`(IN tbl VARCHAR(64), IN idx VARCHAR(64), IN ddl VARCHAR(500))
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = tbl AND INDEX_NAME = idx) THEN
        SET @s = CONCAT('ALTER TABLE `', tbl, '` ADD ', ddl);
        PREPARE stmt FROM @s; EXECUTE stmt; DEALLOCATE PREPARE stmt;
    END IF;
END$$
DELIMITER ;

-- ---------- 1. 新增科目表 ----------
CREATE TABLE IF NOT EXISTS `subject` (
    `id`          INT PRIMARY KEY AUTO_INCREMENT COMMENT '科目编号',
    `subject_name` VARCHAR(80) NOT NULL UNIQUE COMMENT '科目名称',
    `code`        VARCHAR(30) DEFAULT NULL COMMENT '科目编码',
    `description` VARCHAR(300) DEFAULT NULL COMMENT '科目简介',
    `teacher_id`  INT DEFAULT NULL COMMENT '负责教师编号',
    `status`      TINYINT DEFAULT 1 COMMENT '状态：0停用，1启用',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    CONSTRAINT `fk_subject_teacher` FOREIGN KEY (`teacher_id`) REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='科目表';

-- ---------- 2. 新增考试违规（防作弊）记录表 ----------
CREATE TABLE IF NOT EXISTS `exam_violation` (
    `id`             INT PRIMARY KEY AUTO_INCREMENT COMMENT '违规编号',
    `exam_id`        INT NOT NULL COMMENT '考试编号',
    `student_id`     INT NOT NULL COMMENT '学生编号',
    `violation_type` VARCHAR(40) NOT NULL COMMENT '类型：BLUR切屏/COPY复制/PASTE粘贴/CTX右键/DEVTOOLS开发者工具/LEAVE离开页面',
    `detail`         VARCHAR(255) DEFAULT NULL COMMENT '违规详情',
    `create_time`    DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
    CONSTRAINT `fk_violation_exam` FOREIGN KEY (`exam_id`) REFERENCES `exam` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_violation_student` FOREIGN KEY (`student_id`) REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='考试防作弊违规记录表';

-- ---------- 3. 新增成绩争议申诉表 ----------
CREATE TABLE IF NOT EXISTS `exam_dispute` (
    `id`               INT PRIMARY KEY AUTO_INCREMENT COMMENT '争议编号',
    `exam_id`          INT NOT NULL COMMENT '考试编号',
    `student_id`       INT NOT NULL COMMENT '学生编号',
    `answer_id`        INT DEFAULT NULL COMMENT '关联答题记录编号',
    `reason`           TEXT NOT NULL COMMENT '申诉理由',
    `status`           TINYINT DEFAULT 0 COMMENT '0待受理，1处理中，2已通过，3已驳回',
    `teacher_reply`    TEXT DEFAULT NULL COMMENT '教师处理意见',
    `new_score`        DECIMAL(5,2) DEFAULT NULL COMMENT '调整后的得分（通过时生效）',
    `handle_teacher_id` INT DEFAULT NULL COMMENT '处理教师编号',
    `create_time`      DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '提交时间',
    `handle_time`      DATETIME DEFAULT NULL COMMENT '处理时间',
    CONSTRAINT `fk_dispute_exam` FOREIGN KEY (`exam_id`) REFERENCES `exam` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_dispute_student` FOREIGN KEY (`student_id`) REFERENCES `user` (`id`),
    CONSTRAINT `fk_dispute_answer` FOREIGN KEY (`answer_id`) REFERENCES `student_exam_answer` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='成绩争议申诉表';

-- ---------- 4. 扩展现有表字段 ----------
CALL exam_add_col('question', 'subject_id', 'subject_id INT DEFAULT NULL COMMENT ''所属科目编号''');
CALL exam_add_col('question', 'knowledge', 'knowledge VARCHAR(120) DEFAULT NULL COMMENT ''知识点（用于学情雷达与智能组卷）''');
CALL exam_add_col('question', 'analysis', 'analysis TEXT DEFAULT NULL COMMENT ''答案解析''');

CALL exam_add_col('paper', 'paper_code', 'paper_code VARCHAR(40) DEFAULT NULL UNIQUE COMMENT ''试卷唯一编码''');
CALL exam_add_col('paper', 'subject_id', 'subject_id INT DEFAULT NULL COMMENT ''所属科目编号''');
CALL exam_add_col('paper', 'difficulty', 'difficulty VARCHAR(20) DEFAULT ''混合'' COMMENT ''试卷难度描述''');
CALL exam_add_col('paper', 'question_count', 'question_count INT DEFAULT 0 COMMENT ''题目数量''');

CALL exam_add_col('exam', 'subject_id', 'subject_id INT DEFAULT NULL COMMENT ''所属科目编号''');
CALL exam_add_col('exam', 'anti_cheat', 'anti_cheat TINYINT DEFAULT 1 COMMENT ''是否启用防作弊：0否，1是''');
CALL exam_add_col('exam', 'max_violations', 'max_violations INT DEFAULT 3 COMMENT ''允许的最大违规次数，超过自动交卷''');
CALL exam_add_col('exam', 'shuffle_questions', 'shuffle_questions TINYINT DEFAULT 0 COMMENT ''是否随机打乱题序：0否，1是''');
CALL exam_add_col('exam', 'show_answer', 'show_answer TINYINT DEFAULT 1 COMMENT ''交卷后是否显示参考答案：0否，1是''');
CALL exam_add_col('exam', 'exam_desc', 'exam_desc VARCHAR(500) DEFAULT NULL COMMENT ''考试说明/考前须知''');

CALL exam_add_col('student_exam_score', 'violation_count', 'violation_count INT DEFAULT 0 COMMENT ''违规次数''');
CALL exam_add_col('student_exam_score', 'auto_submitted', 'auto_submitted TINYINT DEFAULT 0 COMMENT ''是否超时/违规自动交卷：0否，1是''');

-- ---------- 5. 性能优化索引 ----------
CALL exam_add_idx('question', 'idx_q_teacher_type', 'INDEX idx_q_teacher_type (teacher_id, question_type, difficulty)');
CALL exam_add_idx('question', 'idx_q_subject', 'INDEX idx_q_subject (subject_id, chapter)');
CALL exam_add_idx('exam', 'idx_exam_teacher_time', 'INDEX idx_exam_teacher_time (teacher_id, start_time, end_time)');
CALL exam_add_idx('student_exam_score', 'idx_ses_exam_submit', 'INDEX idx_ses_exam_submit (exam_id, submit_status, total_score)');
CALL exam_add_idx('student_exam_score', 'idx_ses_student', 'INDEX idx_ses_student (student_id, exam_id)');
CALL exam_add_idx('student_exam_answer', 'idx_sea_exam_right', 'INDEX idx_sea_exam_right (exam_id, is_right)');
CALL exam_add_idx('student_exam_answer', 'idx_sea_student_right', 'INDEX idx_sea_student_right (student_id, is_right)');
CALL exam_add_idx('sys_log', 'idx_log_time', 'INDEX idx_log_time (create_time)');
CALL exam_add_idx('exam_violation', 'idx_violation_exam', 'INDEX idx_violation_exam (exam_id, student_id)');
CALL exam_add_idx('exam_dispute', 'idx_dispute_status', 'INDEX idx_dispute_status (status, exam_id)');

DROP PROCEDURE IF EXISTS `exam_add_col`;
DROP PROCEDURE IF EXISTS `exam_add_idx`;

-- ---------- 6. 初始化科目与扩展演示数据 ----------
INSERT IGNORE INTO `subject` (`id`, `subject_name`, `code`, `description`, `teacher_id`) VALUES
(1, 'Java 程序设计', 'JAVA101', '面向对象程序设计、异常处理、集合与 Servlet 基础', 2),
(2, 'Web 前端开发', 'WEB102', 'HTML5、CSS3、JavaScript 与前后端交互', 2),
(3, '数据库原理', 'DB103', '关系模型、SQL 查询、事务与索引优化', 2),
(4, '计算机网络', 'NET104', 'HTTP/TCP/IP 协议体系与网络分层模型', 2);

-- 为已有题目补齐知识点、解析与科目
UPDATE `question` SET `subject_id`=1, `knowledge`='Java基础' WHERE `id` IN (1,2);
UPDATE `question` SET `subject_id`=2, `knowledge`='Web基础' WHERE `id` IN (3,6);
UPDATE `question` SET `subject_id`=4, `knowledge`='HTTP协议' WHERE `id`=4;
UPDATE `question` SET `subject_id`=3, `knowledge`='SQL查询' WHERE `id`=5;
UPDATE `question` SET `subject_id`=2, `knowledge`='表单提交' WHERE `id`=7;
UPDATE `question` SET `subject_id`=2, `knowledge`='JavaScript语法' WHERE `id`=8;
UPDATE `question` SET `analysis`='implements 用于实现接口，extends 用于继承类。' WHERE `id`=1;
UPDATE `question` SET `analysis`='int、boolean、double 是基本类型，String 是引用类型。' WHERE `id`=2;
UPDATE `question` SET `analysis`='Servlet 由 Web 容器（如 Tomcat）管理生命周期。' WHERE `id`=3;
UPDATE `question` SET `analysis`='HTTP 默认端口 80，HTTPS 默认端口 443。' WHERE `id`=4;
UPDATE `question` SET `analysis`='SELECT 用于数据查询。' WHERE `id`=5;
UPDATE `question` SET `analysis`='生命周期包括加载实例化、init、service、destroy 四个阶段。' WHERE `id`=6;

-- 追加多种题型，支持智能组卷、填空与编程题、错题分析
INSERT IGNORE INTO `question`
(`id`, `title`, `question_type`, `option_a`, `option_b`, `option_c`, `option_d`, `answer`, `score`, `difficulty`, `chapter`, `teacher_id`, `subject_id`, `knowledge`, `analysis`) VALUES
(9, '在 Java 中，用于声明常量的关键字是？', 1, 'final', 'static', 'const', 'void', 'A', 5.00, 1, 'Java基础', 2, 1, 'Java基础', 'final 修饰的变量不可重新赋值。'),
(10, '下列 JDBC 接口中，用于执行预编译 SQL 的是？', 1, 'Statement', 'PreparedStatement', 'CallableStatement', 'ResultSet', 'B', 5.00, 2, '数据库', 2, 3, 'JDBC编程', 'PreparedStatement 支持参数化查询并可防止 SQL 注入。'),
(11, 'MySQL 事务的四大特性（ACID）包括原子性、一致性、隔离性和____。', 5, NULL, NULL, NULL, NULL, '持久性', 5.00, 2, '数据库', 2, 3, '事务与ACID', 'ACID：Atomicity、Consistency、Isolation、Durability（持久性）。'),
(12, 'HTTP 状态码 404 表示请求的资源不存在。', 3, '正确', '错误', NULL, NULL, 'A', 5.00, 1, 'Web基础', 2, 4, 'HTTP协议', '404 Not Found 表示服务器找不到请求资源。'),
(13, '以下哪些属于 Servlet 生命周期方法？', 2, 'init()', 'service()', 'destroy()', 'main()', 'ABC', 10.00, 2, 'Web基础', 2, 1, 'Servlet生命周期', 'main() 不属于 Servlet 生命周期。'),
(14, '请编写 Java 方法，判断一个整数是否为偶数（返回 boolean）。', 6, NULL, NULL, NULL, NULL, 'public static boolean isEven(int n){return n%2==0;}', 15.00, 3, 'Java基础', 2, 1, '方法编写', '使用取模运算符 n % 2 == 0 判断偶数。'),
(15, 'TCP 建立连接需要进行____次握手。', 5, NULL, NULL, NULL, NULL, '三', 5.00, 2, '网络基础', 2, 4, 'TCP连接', 'TCP 三次握手建立连接，四次挥手释放连接。'),
(16, '以下哪个 HTML 标签用于创建下拉选择框？', 1, 'input', 'select', 'option', 'textarea', 'B', 5.00, 1, '前端基础', 2, 2, 'HTML表单', 'select 定义下拉列表，option 定义其中的选项。'),
(17, '简述什么是 SQL 注入，以及如何在 Java Web 中预防。', 4, NULL, NULL, NULL, NULL, '通过拼接用户输入改变SQL语义；使用PreparedStatement参数化查询、输入校验与最小权限。', 10.00, 2, '数据库', 2, 3, 'Web安全', '参数化查询使输入仅作为数据而非SQL代码执行。'),
(18, '在 CSS 中，用于设置元素弹性布局的属性值是____。', 5, NULL, NULL, NULL, NULL, 'flex', 5.00, 1, '前端基础', 2, 2, 'CSS布局', 'display:flex 启用弹性盒布局。'),
(19, '下列关于 HashMap 的说法正确的有？', 2, '允许 null 键和 null 值', '线程不安全', '保证插入顺序', '基于哈希表实现', 'ABD', 10.00, 3, 'Java基础', 2, 1, '集合框架', 'HashMap 不保证顺序，需要顺序可用 LinkedHashMap。'),
(20, '在 MySQL 中，____ 语句用于查看 SQL 的执行计划。', 5, NULL, NULL, NULL, NULL, 'EXPLAIN', 5.00, 2, '数据库', 2, 3, '性能优化', 'EXPLAIN 可查看索引命中、扫描行数与连接顺序。');

-- 补充更多学生，便于图表与监控演示（密码均为 123456）
INSERT IGNORE INTO `user` (`id`, `username`, `password`, `real_name`, `role`, `class_id`, `phone`, `status`) VALUES
(5, 'student3', 'S1$aabbccddeeff0011$39dc52b60b8975ffda1ce9bf90ab1e442f03b002d1491a1f14c263acfccaed4c', '赵同学', 3, 2, '13800000005', 1),
(6, 'student4', 'S1$1122334455667789$d56e11cc0b25fec01d7a4ceb9f7e0dd88e562e2bc93ac44f9a76b9e3705de374', '钱同学', 3, 2, '13800000006', 1),
(7, 'student5', 'S1$9988776655443322$5dd7d972a3c0db0066da539973d27a61fc444397e542151448717f40f0f4362e', '孙同学', 3, 3, '13800000007', 1),
(8, 'student6', 'S1$deadbeefcafebabe$d1d6b8478922366a05a4101ee2194f93ec3dab4324d12c4b7a48a6ff87b09dd3', '周同学', 3, 3, '13800000008', 1);

-- 试卷编码与科目归属
UPDATE `paper` SET `paper_code`='P-JAVA-001', `subject_id`=1, `difficulty`='中等' WHERE `id`=1;
UPDATE `paper` SET `paper_code`='P-WEB-002',  `subject_id`=2, `difficulty`='简单' WHERE `id`=2;
UPDATE `paper` SET `paper_code`='P-DB-003',   `subject_id`=3, `difficulty`='中等' WHERE `id`=3 AND `paper_code` IS NULL;
UPDATE `paper` SET `question_count`=(SELECT COUNT(*) FROM `paper_question` pq WHERE pq.paper_id=`paper`.`id`);

-- 考试防作弊与随机配置
UPDATE `exam` SET `subject_id`=1, `anti_cheat`=1, `max_violations`=3, `shuffle_questions`=0,
       `exam_desc`='请独立完成作答，切屏超过 3 次将自动交卷；答案自动保存，交卷后客观题即时判分。'
WHERE `id`=1;
UPDATE `exam` SET `subject_id`=2 WHERE `id` IN (2,3);
UPDATE `exam` SET `subject_id`=COALESCE(`subject_id`,1) WHERE `subject_id` IS NULL;

INSERT INTO `sys_log` (`user_id`, `username`, `operation`, `content`, `ip`, `create_time`)
VALUES (1, 'admin', '系统升级', '执行 v2 升级：新增科目、防作弊监控、成绩争议、智能组卷与性能索引', '127.0.0.1', NOW());

-- 班级名称唯一约束（防止重复建班；先清理可能的重复名称，再幂等创建索引）
DELETE c1 FROM `class` c1 JOIN `class` c2 ON c1.class_name=c2.class_name AND c1.id > c2.id;
UPDATE `user` u JOIN (SELECT MIN(id) AS keep_id, class_name FROM `class` GROUP BY class_name) k
       ON u.class_id IN (SELECT id FROM `class` WHERE class_name=k.class_name)
SET u.class_id = k.keep_id WHERE u.class_id <> k.keep_id;
DELETE c FROM `class` c LEFT JOIN (SELECT MIN(id) AS keep_id FROM `class` GROUP BY class_name) k
       ON c.id=k.keep_id WHERE k.keep_id IS NULL;
DROP PROCEDURE IF EXISTS sp_add_class_name_unique;
DELIMITER $$
CREATE PROCEDURE sp_add_class_name_unique()
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS
                   WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='class' AND INDEX_NAME='uk_class_name') THEN
        ALTER TABLE `class` ADD UNIQUE KEY `uk_class_name` (`class_name`);
    END IF;
END$$
DELIMITER ;
CALL sp_add_class_name_unique();
DROP PROCEDURE IF EXISTS sp_add_class_name_unique;
