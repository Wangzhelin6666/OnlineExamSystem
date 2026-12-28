-- ============================================================
-- 基于 Java 的在线考试系统 —— MySQL 数据库脚本
-- 兼容 MySQL 5.7 / 8.0，字符集 utf8mb4
-- 导入方式：mysql -u root -p < exam_system.sql  或在 Navicat 中执行本文件
-- 默认测试账号（密码均为 123456，数据库保存加盐 SHA-256 摘要）：
--   admin / teacher / student / student2
-- 数据库连接配置：webapp/WEB-INF/classes/db.properties
-- ============================================================

DROP DATABASE IF EXISTS exam_system;
CREATE DATABASE exam_system
    DEFAULT CHARACTER SET utf8mb4
    COLLATE utf8mb4_general_ci;
USE exam_system;

-- 1. 班级表
DROP TABLE IF EXISTS `class`;
CREATE TABLE `class` (
    `id`          INT PRIMARY KEY AUTO_INCREMENT COMMENT '班级编号',
    `class_name`  VARCHAR(50)  NOT NULL COMMENT '班级名称',
    `remark`      VARCHAR(200) DEFAULT NULL COMMENT '备注',
    `create_time` DATETIME     DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    UNIQUE KEY `uk_class_name` (`class_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='班级表';

-- 2. 用户表（1=管理员，2=教师，3=学生；0=禁用，1=正常）
DROP TABLE IF EXISTS `user`;
CREATE TABLE `user` (
    `id`          INT PRIMARY KEY AUTO_INCREMENT COMMENT '用户编号',
    `username`    VARCHAR(50)  NOT NULL UNIQUE COMMENT '登录账号',
    `password`    VARCHAR(100) NOT NULL COMMENT '密码（S1$盐$SHA256摘要，禁止明文）',
    `real_name`   VARCHAR(50)  DEFAULT NULL COMMENT '真实姓名',
    `role`        TINYINT      NOT NULL DEFAULT 3 COMMENT '角色：1管理员，2教师，3学生',
    `class_id`    INT          DEFAULT NULL COMMENT '所属班级编号（教师/管理员可为空）',
    `phone`       VARCHAR(20)  DEFAULT NULL COMMENT '联系电话',
    `create_time` DATETIME     DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `status`      TINYINT      DEFAULT 1 COMMENT '状态：0禁用，1正常',
    CONSTRAINT `fk_user_class` FOREIGN KEY (`class_id`) REFERENCES `class` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表';

-- 3. 试题表（1=单选，2=多选，3=判断，4=简答；难度 1简单 2中等 3困难）
DROP TABLE IF EXISTS `question`;
CREATE TABLE `question` (
    `id`            INT PRIMARY KEY AUTO_INCREMENT COMMENT '试题编号',
    `title`         TEXT         NOT NULL COMMENT '题干',
    `question_type` TINYINT      NOT NULL COMMENT '题型：1单选，2多选，3判断，4简答',
    `option_a`      VARCHAR(300) DEFAULT NULL COMMENT '选项A',
    `option_b`      VARCHAR(300) DEFAULT NULL COMMENT '选项B',
    `option_c`      VARCHAR(300) DEFAULT NULL COMMENT '选项C',
    `option_d`      VARCHAR(300) DEFAULT NULL COMMENT '选项D',
    `answer`        VARCHAR(500) DEFAULT NULL COMMENT '参考答案（客观题如 A / ACD；主观题为要点）',
    `score`         DECIMAL(5,2) NOT NULL DEFAULT 5.00 COMMENT '试题原始分值',
    `difficulty`    TINYINT      DEFAULT 1 COMMENT '难度：1简单，2中等，3困难',
    `chapter`       VARCHAR(100) DEFAULT NULL COMMENT '所属章节',
    `teacher_id`    INT          NOT NULL COMMENT '录入教师编号',
    `create_time`   DATETIME     DEFAULT CURRENT_TIMESTAMP COMMENT '录入时间',
    CONSTRAINT `fk_question_teacher` FOREIGN KEY (`teacher_id`) REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='试题表';

-- 4. 试卷表
DROP TABLE IF EXISTS `paper`;
CREATE TABLE `paper` (
    `id`          INT PRIMARY KEY AUTO_INCREMENT COMMENT '试卷编号',
    `paper_name`  VARCHAR(100) NOT NULL COMMENT '试卷名称',
    `total_score` DECIMAL(6,2) DEFAULT 0.00 COMMENT '试卷总分',
    `time_limit`  INT          DEFAULT 30 COMMENT '考试时长（分钟）',
    `remark`      TEXT         DEFAULT NULL COMMENT '试卷备注',
    `teacher_id`  INT          NOT NULL COMMENT '创建教师编号',
    `create_time` DATETIME     DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    CONSTRAINT `fk_paper_teacher` FOREIGN KEY (`teacher_id`) REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='试卷表';

-- 5. 试卷-试题关联表
DROP TABLE IF EXISTS `paper_question`;
CREATE TABLE `paper_question` (
    `id`          INT PRIMARY KEY AUTO_INCREMENT COMMENT '主键',
    `paper_id`    INT          NOT NULL COMMENT '试卷编号',
    `question_id` INT          NOT NULL COMMENT '试题编号',
    `sort`        INT          DEFAULT 0 COMMENT '题目显示顺序',
    `score`       DECIMAL(5,2) NOT NULL DEFAULT 5.00 COMMENT '该题在本试卷中的分值',
    UNIQUE KEY `uk_paper_question` (`paper_id`, `question_id`),
    CONSTRAINT `fk_pd_paper` FOREIGN KEY (`paper_id`) REFERENCES `paper` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_pd_question` FOREIGN KEY (`question_id`) REFERENCES `question` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='试卷试题关联表';

-- 6. 考试安排表
DROP TABLE IF EXISTS `exam`;
CREATE TABLE `exam` (
    `id`          INT PRIMARY KEY AUTO_INCREMENT COMMENT '考试编号',
    `paper_id`    INT          NOT NULL COMMENT '关联试卷编号',
    `exam_name`   VARCHAR(100) NOT NULL COMMENT '考试名称',
    `start_time`  DATETIME     NOT NULL COMMENT '考试开始时间',
    `end_time`    DATETIME     NOT NULL COMMENT '考试结束时间',
    `allow_retry` TINYINT      DEFAULT 0 COMMENT '是否允许重考：0否，1是',
    `teacher_id`  INT          NOT NULL COMMENT '发布教师编号',
    `status`      TINYINT      DEFAULT 1 COMMENT '考试状态：0未开始，1进行中，2已结束（运行时按时间计算）',
    `create_time` DATETIME     DEFAULT CURRENT_TIMESTAMP COMMENT '发布时间',
    CONSTRAINT `fk_exam_paper` FOREIGN KEY (`paper_id`) REFERENCES `paper` (`id`),
    CONSTRAINT `fk_exam_teacher` FOREIGN KEY (`teacher_id`) REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='考试安排表';

-- 7. 学生单题作答记录表
DROP TABLE IF EXISTS `student_exam_answer`;
CREATE TABLE `student_exam_answer` (
    `id`             INT PRIMARY KEY AUTO_INCREMENT COMMENT '答题记录编号',
    `exam_id`        INT          NOT NULL COMMENT '考试编号',
    `student_id`     INT          NOT NULL COMMENT '学生编号',
    `question_id`    INT          NOT NULL COMMENT '试题编号',
    `student_answer` TEXT         DEFAULT NULL COMMENT '学生作答内容',
    `is_right`       TINYINT      DEFAULT NULL COMMENT '客观题是否正确：0错误，1正确；主观题为NULL',
    `score_got`      DECIMAL(5,2) DEFAULT NULL COMMENT '该题实际得分；未批阅主观题为NULL',
    `submit_time`    DATETIME     DEFAULT NULL COMMENT '作答/保存时间',
    UNIQUE KEY `uk_answer` (`exam_id`, `student_id`, `question_id`),
    CONSTRAINT `fk_answer_exam` FOREIGN KEY (`exam_id`) REFERENCES `exam` (`id`),
    CONSTRAINT `fk_answer_student` FOREIGN KEY (`student_id`) REFERENCES `user` (`id`),
    CONSTRAINT `fk_answer_question` FOREIGN KEY (`question_id`) REFERENCES `question` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学生答题记录表';

-- 8. 学生考试总成绩表
DROP TABLE IF EXISTS `student_exam_score`;
CREATE TABLE `student_exam_score` (
    `id`                INT PRIMARY KEY AUTO_INCREMENT COMMENT '成绩编号',
    `exam_id`           INT          NOT NULL COMMENT '考试编号',
    `student_id`        INT          NOT NULL COMMENT '学生编号',
    `total_score`       DECIMAL(6,2) DEFAULT 0.00 COMMENT '考试总分（客观题自动判分 + 已批阅主观题得分）',
    `submit_status`     TINYINT      DEFAULT 0 COMMENT '提交状态：0未提交，1已提交',
    `submit_time`       DATETIME     DEFAULT NULL COMMENT '交卷时间',
    `start_answer_time` DATETIME     DEFAULT NULL COMMENT '首次进入答题时间（服务端计时依据）',
    UNIQUE KEY `uk_exam_student` (`exam_id`, `student_id`),
    CONSTRAINT `fk_score_exam` FOREIGN KEY (`exam_id`) REFERENCES `exam` (`id`),
    CONSTRAINT `fk_score_student` FOREIGN KEY (`student_id`) REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学生成绩总表';

-- 9. 系统操作日志表
DROP TABLE IF EXISTS `sys_log`;
CREATE TABLE `sys_log` (
    `id`          INT PRIMARY KEY AUTO_INCREMENT COMMENT '日志编号',
    `user_id`     INT          DEFAULT NULL COMMENT '操作人编号',
    `username`    VARCHAR(50)  DEFAULT NULL COMMENT '操作人账号',
    `operation`   VARCHAR(100) NOT NULL COMMENT '操作类型',
    `content`     VARCHAR(500) DEFAULT NULL COMMENT '操作详情',
    `ip`          VARCHAR(50)  DEFAULT NULL COMMENT '客户端IP',
    `create_time` DATETIME     DEFAULT CURRENT_TIMESTAMP COMMENT '操作时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统操作日志表';

-- 10. 通知公告表
DROP TABLE IF EXISTS `notice`;
CREATE TABLE `notice` (
    `id`          INT PRIMARY KEY AUTO_INCREMENT COMMENT '公告编号',
    `title`       VARCHAR(150) NOT NULL COMMENT '公告标题',
    `content`     TEXT         NOT NULL COMMENT '公告内容',
    `author_id`   INT          DEFAULT NULL COMMENT '发布人编号',
    `create_time` DATETIME     DEFAULT CURRENT_TIMESTAMP COMMENT '发布时间',
    `status`      TINYINT      DEFAULT 1 COMMENT '状态：0下线，1发布',
    CONSTRAINT `fk_notice_author` FOREIGN KEY (`author_id`) REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='通知公告表';

-- ============================================================
-- 初始化数据
-- ============================================================

INSERT INTO `class` (`id`, `class_name`, `remark`) VALUES
(1, '软件工程2301班', '2023级软件工程1班'),
(2, '软件工程2302班', '2023级软件工程2班'),
(3, '计算机科学与技术2301班', '2023级计科1班');

-- 初始账号密码均为 123456（加盐 SHA-256，算法见 PasswordUtil.java）
INSERT INTO `user` (`id`, `username`, `password`, `real_name`, `role`, `class_id`, `phone`, `status`) VALUES
(1, 'admin',    'S1$a1b2c3d4e5f60718$3be491dee54b0eb17e40281091f2c24ff835ee17083ef32794ab17985e9293e9', '系统管理员', 1, NULL, '13800000001', 1),
(2, 'teacher',  'S1$1122334455667788$127297e4b3b893ae4b60ad44b18e500d71154ea4b58bcf76a1e468099203f5d3', '张老师',     2, NULL, '13800000002', 1),
(3, 'student',  'S1$2233445566778899$6cab993f6a1a1de4aace5eae3c0bb9d0373e7f618d5f9b98fd881b5cf9cc9901', '李同学',     3, 1,    '13800000003', 1),
(4, 'student2', 'S1$33445566778899aa$ace73faaff0602ddb9a6ac80661b659e1eaa177ec139e459ac660fe6d5e463ca', '王同学',     3, 1,    '13800000004', 1);

INSERT INTO `question` (`id`, `title`, `question_type`, `option_a`, `option_b`, `option_c`, `option_d`, `answer`, `score`, `difficulty`, `chapter`, `teacher_id`) VALUES
(1, 'Java 中用于实现接口的关键字是？', 1, 'class', 'extends', 'implements', 'interface', 'C', 5.00, 1, 'Java基础', 2),
(2, '下列属于 Java 基本数据类型的有？', 2, 'int', 'String', 'boolean', 'double', 'ACD', 10.00, 2, 'Java基础', 2),
(3, 'Servlet 运行在 Tomcat 容器中。', 3, '正确', '错误', NULL, NULL, 'A', 5.00, 1, 'Web基础', 2),
(4, 'HTTP 协议默认端口号是？', 1, '80', '443', '3306', '8080', 'A', 5.00, 1, 'Web基础', 2),
(5, 'MySQL 中用于查询数据的语句是？', 1, 'INSERT', 'SELECT', 'UPDATE', 'DELETE', 'B', 5.00, 1, '数据库', 2),
(6, '简述 Servlet 的生命周期。', 4, NULL, NULL, NULL, NULL, '加载并实例化、初始化init()、处理请求service()、销毁destroy()', 10.00, 2, 'Web基础', 2),
(7, '在 HTML 中，用于提交表单的按钮 type 属性值为？', 1, 'button', 'submit', 'reset', 'text', 'B', 5.00, 1, '前端基础', 2),
(8, 'JavaScript 中声明常量的关键字是？', 1, 'var', 'let', 'const', 'static', 'C', 5.00, 1, '前端基础', 2);

INSERT INTO `paper` (`id`, `paper_name`, `total_score`, `time_limit`, `remark`, `teacher_id`) VALUES
(1, 'Java 基础小测', 40.00, 30, '考查 Java 基础与 Web 基础，含一道简答题', 2),
(2, 'Web 前端与数据库综合测试', 30.00, 25, '考查前端、HTTP 与 MySQL 基础知识', 2);

INSERT INTO `paper_question` (`paper_id`, `question_id`, `sort`, `score`) VALUES
(1, 1, 1, 5.00),
(1, 2, 2, 10.00),
(1, 3, 3, 5.00),
(1, 5, 4, 5.00),
(1, 6, 5, 15.00),
(2, 4, 1, 5.00),
(2, 7, 2, 5.00),
(2, 8, 3, 5.00),
(2, 3, 4, 5.00),
(2, 5, 5, 5.00);

-- 说明：paper 1 总分 = 5+10+5+5+15 = 40；paper 2 总分 = 5*5 = 25，下面更新为准确值
UPDATE `paper` SET `total_score` = 40.00 WHERE `id` = 1;
UPDATE `paper` SET `total_score` = 25.00, `paper_name` = 'Web 前端与数据库综合测试' WHERE `id` = 2;

-- 考试安排：1=进行中（可立即体验），2=未开始，3=已结束
INSERT INTO `exam` (`id`, `paper_id`, `exam_name`, `start_time`, `end_time`, `allow_retry`, `teacher_id`, `status`) VALUES
(1, 1, 'Java 基础随堂测验', DATE_SUB(NOW(), INTERVAL 1 HOUR), DATE_ADD(NOW(), INTERVAL 7 DAY), 0, 2, 1),
(2, 2, 'Web 综合测验（待开始）', DATE_ADD(NOW(), INTERVAL 2 DAY), DATE_ADD(NOW(), INTERVAL 10 DAY), 1, 2, 0),
(3, 2, '上学期期末模拟（已结束）', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY), 0, 2, 2);

INSERT INTO `notice` (`title`, `content`, `author_id`, `status`) VALUES
('在线考试系统使用须知', '请在考试规定时间内进入答题，客观题提交后自动判分，简答题由教师批阅后公布总成绩。答题过程中系统会自动保存答案。', 1, 1),
('Java 基础随堂测验已开放', 'Java 基础随堂测验现已开放，请同学们注意考试时长为 30 分钟，截止前及时交卷。', 2, 1);

INSERT INTO `sys_log` (`user_id`, `username`, `operation`, `content`, `ip`, `create_time`) VALUES
(1, 'admin', '系统初始化', '初始化班级、账号、题库、试卷与考试数据', '127.0.0.1', NOW());


-- ============================================================
-- v2 增量升级（科目 / 防作弊 / 争议 / 智能组卷 / 索引与扩展题型）
-- 与 upgrade_v2.sql 保持一致，全新安装时自动执行
-- ============================================================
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

-- ============================================================
-- v3 超大规模架构增量升级（与 upgrade_v3.sql 完全一致，全新安装自动执行）
-- ============================================================
-- ============================================================
-- 在线考试系统 v3 增量升级脚本（面向超大规模考试场景的架构模拟）
-- 兼容 MySQL 5.7 / 8.0，可重复执行（幂等），不影响已有业务数据
-- 执行：mysql -u examuser -p123456 -D exam_system < upgrade_v3.sql
-- 覆盖：多级考务、错峰准入、答题事件流与断点续考、服务端可信留痕、
--       异步削峰队列、多级缓存、读写分离/归档、知识图谱、隐私合规、
--       可观测性、灰度与考试隔离。
-- ============================================================

USE exam_system;

DROP PROCEDURE IF EXISTS `exam_v3_add_col`;
DROP PROCEDURE IF EXISTS `exam_v3_add_idx`;
DELIMITER $$
CREATE PROCEDURE `exam_v3_add_col`(IN tbl VARCHAR(64), IN col VARCHAR(64), IN ddl VARCHAR(500))
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = tbl AND COLUMN_NAME = col) THEN
        SET @s = CONCAT('ALTER TABLE `', tbl, '` ADD COLUMN ', ddl);
        PREPARE stmt FROM @s; EXECUTE stmt; DEALLOCATE PREPARE stmt;
    END IF;
END$$
CREATE PROCEDURE `exam_v3_add_idx`(IN tbl VARCHAR(64), IN idx VARCHAR(64), IN ddl VARCHAR(500))
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = tbl AND INDEX_NAME = idx) THEN
        SET @s = CONCAT('ALTER TABLE `', tbl, '` ADD ', ddl);
        PREPARE stmt FROM @s; EXECUTE stmt; DEALLOCATE PREPARE stmt;
    END IF;
END$$
DELIMITER ;

-- ---------- 1. 总部—区域—考点多级考务架构 ----------
CREATE TABLE IF NOT EXISTS `exam_region` (
    `id`          INT PRIMARY KEY AUTO_INCREMENT COMMENT '区域编号',
    `code`        VARCHAR(40) NOT NULL UNIQUE COMMENT '区域编码',
    `name`        VARCHAR(100) NOT NULL COMMENT '区域名称',
    `parent_id`   INT DEFAULT NULL COMMENT '上级区域编号（总部为 NULL）',
    `level`       TINYINT NOT NULL DEFAULT 2 COMMENT '层级：1总部，2区域，3考点',
    `province`    VARCHAR(50) DEFAULT NULL COMMENT '省份/直辖市',
    `manager`     VARCHAR(50) DEFAULT NULL COMMENT '负责人',
    `phone`       VARCHAR(30) DEFAULT NULL COMMENT '联系电话',
    `status`      TINYINT DEFAULT 1 COMMENT '状态：0停用，1启用',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='总部-区域考务组织架构表';

CREATE TABLE IF NOT EXISTS `exam_site` (
    `id`             INT PRIMARY KEY AUTO_INCREMENT COMMENT '考点编号',
    `region_id`      INT DEFAULT NULL COMMENT '所属区域编号',
    `site_code`      VARCHAR(40) NOT NULL UNIQUE COMMENT '考点编码',
    `site_name`      VARCHAR(100) NOT NULL COMMENT '考点名称',
    `province`       VARCHAR(50) DEFAULT NULL COMMENT '省份',
    `city`           VARCHAR(50) DEFAULT NULL COMMENT '城市',
    `address`        VARCHAR(200) DEFAULT NULL COMMENT '考点地址',
    `capacity`       INT DEFAULT 500 COMMENT '机位容量',
    `bandwidth_mbps` INT DEFAULT 100 COMMENT '出口带宽(Mbps)',
    `offline_enabled` TINYINT DEFAULT 1 COMMENT '是否支持断网应急本地缓存',
    `status`         TINYINT DEFAULT 1 COMMENT '状态：0停用，1正常，2应急',
    `last_heartbeat` DATETIME DEFAULT NULL COMMENT '最近心跳时间',
    `create_time`    DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    CONSTRAINT `fk_site_region` FOREIGN KEY (`region_id`) REFERENCES `exam_region` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='考点信息表';

-- ---------- 2. 考前资格校验 / 分批错峰 / 身份环境核验 ----------
CREATE TABLE IF NOT EXISTS `exam_candidate` (
    `id`             INT PRIMARY KEY AUTO_INCREMENT COMMENT '资格记录编号',
    `exam_id`        INT NOT NULL COMMENT '考试编号',
    `student_id`     INT NOT NULL COMMENT '考生编号',
    `site_id`        INT DEFAULT NULL COMMENT '分配考点编号',
    `batch_no`       INT DEFAULT 1 COMMENT '错峰批次序号',
    `admit_offset_sec` INT DEFAULT 0 COMMENT '相对开考时间的错峰准入延迟(秒)',
    `eligible`       TINYINT DEFAULT 1 COMMENT '是否具备考试资格：0否，1是',
    `verify_status`  TINYINT DEFAULT 0 COMMENT '核验状态：0未核验，1实名通过，2人脸通过，3环境通过，4人工复核通过',
    `verify_method`  VARCHAR(40) DEFAULT NULL COMMENT '核验方式',
    `verify_time`    DATETIME DEFAULT NULL COMMENT '核验时间',
    `verify_by`      INT DEFAULT NULL COMMENT '核验操作员编号',
    `checkin_time`   DATETIME DEFAULT NULL COMMENT '签到入场时间',
    `create_time`    DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    UNIQUE KEY `uk_candidate` (`exam_id`, `student_id`),
    KEY `idx_candidate_site` (`exam_id`, `site_id`, `batch_no`),
    CONSTRAINT `fk_candidate_exam` FOREIGN KEY (`exam_id`) REFERENCES `exam` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_candidate_student` FOREIGN KEY (`student_id`) REFERENCES `user` (`id`),
    CONSTRAINT `fk_candidate_site` FOREIGN KEY (`site_id`) REFERENCES `exam_site` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='考生资格、错峰批次与考前核验表';

-- ---------- 3. 答题事件流（本地持久化 + 幂等上报 + 防乱序覆盖） ----------
CREATE TABLE IF NOT EXISTS `exam_answer_event` (
    `id`              BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '事件编号',
    `exam_id`         INT NOT NULL COMMENT '考试编号',
    `student_id`      INT NOT NULL COMMENT '考生编号',
    `question_id`     INT NOT NULL COMMENT '试题编号',
    `client_event_id` VARCHAR(64) NOT NULL COMMENT '客户端全局唯一事件ID（幂等键）',
    `seq`             BIGINT NOT NULL DEFAULT 0 COMMENT '客户端单调递增序号（防旧请求覆盖新答案）',
    `answer`          TEXT DEFAULT NULL COMMENT '作答内容',
    `client_ts`       BIGINT DEFAULT 0 COMMENT '客户端事件时间戳(ms)',
    `device_id`       VARCHAR(64) DEFAULT NULL COMMENT '设备标识',
    `server_time`     DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '服务端接收时间',
    UNIQUE KEY `uk_event_idem` (`exam_id`, `student_id`, `client_event_id`),
    KEY `idx_event_order` (`exam_id`, `student_id`, `seq`),
    CONSTRAINT `fk_event_exam` FOREIGN KEY (`exam_id`) REFERENCES `exam` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_event_student` FOREIGN KEY (`student_id`) REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='答题修改事件流（断点续考与冲突消解）';

-- ---------- 4. 服务端可信留痕（心跳、设备指纹、风险分级） ----------
CREATE TABLE IF NOT EXISTS `exam_audit_event` (
    `id`          BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '审计事件编号',
    `exam_id`     INT NOT NULL COMMENT '考试编号',
    `student_id`  INT NOT NULL COMMENT '考生编号',
    `event_type`  VARCHAR(40) NOT NULL COMMENT '事件类型：HEARTBEAT/HEARTBEAT_LOSS/DEVICE_SWITCH/VIOLATION/SUBMIT/RESUME/ADMIT/VERIFY',
    `source`      VARCHAR(16) DEFAULT 'SERVER' COMMENT '事件来源：SERVER服务端/TRUSTED服务端交叉校验/CLIENT客户端上报',
    `risk_level`  TINYINT DEFAULT 0 COMMENT '风险等级：0信息，1低，2中，3高',
    `action`      VARCHAR(30) DEFAULT 'LOG' COMMENT '处置动作：LOG/REMIND/MANUAL_REVIEW/FORCE_SUBMIT',
    `device_fp`   VARCHAR(64) DEFAULT NULL COMMENT '设备指纹摘要',
    `ip`          VARCHAR(64) DEFAULT NULL COMMENT '服务端可信IP',
    `detail`      VARCHAR(500) DEFAULT NULL COMMENT '事件详情',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
    KEY `idx_audit_exam_student` (`exam_id`, `student_id`, `create_time`),
    KEY `idx_audit_risk` (`exam_id`, `risk_level`, `create_time`),
    CONSTRAINT `fk_audit_exam` FOREIGN KEY (`exam_id`) REFERENCES `exam` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_audit_student` FOREIGN KEY (`student_id`) REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='考试全链路服务端可信留痕表';

-- ---------- 5. 异步削峰任务队列（考前预热 / 考后判分通知 / 归档） ----------
CREATE TABLE IF NOT EXISTS `exam_async_task` (
    `id`              BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '任务编号',
    `task_type`       VARCHAR(40) NOT NULL COMMENT '任务类型：PAPER_WARMUP/GRADE_NOTIFY/SCORE_SYNC/ARCHIVE/ELIGIBILITY_BUILD',
    `exam_id`         INT DEFAULT NULL COMMENT '考试编号',
    `student_id`      INT DEFAULT NULL COMMENT '考生编号',
    `payload`         TEXT DEFAULT NULL COMMENT '任务参数JSON',
    `status`          TINYINT DEFAULT 0 COMMENT '状态：0待处理，1处理中，2已完成，3失败',
    `retry_count`     INT DEFAULT 0 COMMENT '已重试次数',
    `max_retry`       INT DEFAULT 3 COMMENT '最大重试次数',
    `idempotency_key` VARCHAR(120) DEFAULT NULL COMMENT '幂等键（防重复入队）',
    `last_error`      TEXT DEFAULT NULL COMMENT '最近失败原因',
    `create_time`     DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '入队时间',
    `start_time`      DATETIME DEFAULT NULL COMMENT '开始处理时间',
    `finish_time`     DATETIME DEFAULT NULL COMMENT '完成时间',
    UNIQUE KEY `uk_task_idem` (`idempotency_key`),
    KEY `idx_task_status` (`status`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='异步削峰任务队列（持久化、幂等、可重试）';

-- ---------- 6. 题库工程与知识图谱 ----------
CREATE TABLE IF NOT EXISTS `exam_knowledge_edge` (
    `id`             INT PRIMARY KEY AUTO_INCREMENT COMMENT '关系编号',
    `from_knowledge` VARCHAR(120) NOT NULL COMMENT '起点知识点',
    `to_knowledge`   VARCHAR(120) NOT NULL COMMENT '终点知识点',
    `relation`       VARCHAR(30) DEFAULT '前置' COMMENT '关系类型：前置/包含/关联',
    `weight`         DECIMAL(4,2) DEFAULT 1.00 COMMENT '关系权重',
    UNIQUE KEY `uk_knowledge_edge` (`from_knowledge`, `to_knowledge`, `relation`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识点图谱关系表';

-- ---------- 7. 隐私与合规策略 ----------
CREATE TABLE IF NOT EXISTS `exam_compliance_policy` (
    `id`            INT PRIMARY KEY AUTO_INCREMENT COMMENT '策略编号',
    `policy_key`    VARCHAR(50) NOT NULL UNIQUE COMMENT '策略标识',
    `policy_name`   VARCHAR(100) NOT NULL COMMENT '策略名称',
    `capture_scope` VARCHAR(500) DEFAULT NULL COMMENT '采集范围说明',
    `retention_days` INT DEFAULT 180 COMMENT '留存周期(天)，0表示不留存',
    `mask_level`    VARCHAR(30) DEFAULT '脱敏' COMMENT '脱敏级别：不脱敏/部分脱敏/全脱敏',
    `access_role`   VARCHAR(60) DEFAULT '1,2' COMMENT '可访问角色编号列表',
    `consent_text`  VARCHAR(500) DEFAULT NULL COMMENT '考生知情同意文本',
    `enabled`       TINYINT DEFAULT 1 COMMENT '是否启用',
    `update_time`   DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='音视频与考试数据隐私合规策略表';

-- ---------- 8. 应急处置与灰度隔离 ----------
CREATE TABLE IF NOT EXISTS `exam_emergency_event` (
    `id`          INT PRIMARY KEY AUTO_INCREMENT COMMENT '应急事件编号',
    `exam_id`     INT DEFAULT NULL COMMENT '考试编号',
    `site_id`     INT DEFAULT NULL COMMENT '考点编号',
    `event_type`  VARCHAR(40) NOT NULL COMMENT '场景：NET_DOWN/POWER_DOWN/DEVICE_FAIL/SERVER_FAIL/LEAK_SUSPECT',
    `action_text` VARCHAR(300) DEFAULT NULL COMMENT '处置动作：启用备用考场/延时/补考/答卷冻结/切换离线包',
    `reason`      TEXT DEFAULT NULL COMMENT '处置说明',
    `operator_id` INT DEFAULT NULL COMMENT '指挥操作员编号',
    `status`      TINYINT DEFAULT 1 COMMENT '状态：0已关闭，1处置中',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
    KEY `idx_emergency_exam` (`exam_id`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='跨区域考试应急处置记录表';

CREATE TABLE IF NOT EXISTS `exam_runtime_config` (
    `config_key`   VARCHAR(60) PRIMARY KEY COMMENT '配置项键',
    `config_value` VARCHAR(200) NOT NULL COMMENT '配置项值',
    `description`  VARCHAR(300) DEFAULT NULL COMMENT '配置说明',
    `update_by`    INT DEFAULT NULL COMMENT '修改人编号',
    `update_time`  DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='运行时灰度/降级/考试隔离配置表';

-- ---------- 9. 无状态应用节点注册表 ----------
CREATE TABLE IF NOT EXISTS `exam_cluster_node` (
    `node_id`         VARCHAR(64) PRIMARY KEY COMMENT '应用节点唯一标识',
    `node_role`       VARCHAR(30) DEFAULT 'APP' COMMENT '节点角色：APP/WORKER/GATEWAY',
    `host`            VARCHAR(100) DEFAULT NULL COMMENT '主机名称',
    `port`            INT DEFAULT NULL COMMENT '服务端口',
    `version`         VARCHAR(40) DEFAULT 'v3.0' COMMENT '发布版本',
    `status`          TINYINT DEFAULT 1 COMMENT '状态：0下线，1在线，2灰度，3隔离',
    `active_sessions` INT DEFAULT 0 COMMENT '当前活动会话估算',
    `last_heartbeat`  DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '最近心跳时间',
    `start_time`      DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '启动时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='无状态应用节点注册与心跳表';

-- ---------- 10. 全链路压测演练与归档 ----------
CREATE TABLE IF NOT EXISTS `exam_loadtest_record` (
    `id`          INT PRIMARY KEY AUTO_INCREMENT COMMENT '压测记录编号',
    `scenario`    VARCHAR(60) NOT NULL COMMENT '演练场景：OPEN_BURST/SUBMIT_BURST/OFFLINE_RESUME',
    `users`       INT NOT NULL COMMENT '模拟并发用户数',
    `duration_ms` BIGINT DEFAULT 0 COMMENT '持续时长(ms)',
    `requests`    INT DEFAULT 0 COMMENT '总请求数',
    `successes`   INT DEFAULT 0 COMMENT '成功请求数',
    `errors`      INT DEFAULT 0 COMMENT '失败请求数',
    `tps`         DOUBLE DEFAULT 0 COMMENT '吞吐量(请求/秒)',
    `p50_ms`      INT DEFAULT 0 COMMENT 'P50 延迟(ms)',
    `p95_ms`      INT DEFAULT 0 COMMENT 'P95 延迟(ms)',
    `p99_ms`      INT DEFAULT 0 COMMENT 'P99 延迟(ms)',
    `operator_id` INT DEFAULT NULL COMMENT '执行人编号',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '执行时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='全链路模拟压测演练记录表';

CREATE TABLE IF NOT EXISTS `exam_archive` (
    `id`            INT PRIMARY KEY AUTO_INCREMENT COMMENT '归档编号',
    `exam_id`       INT NOT NULL UNIQUE COMMENT '考试编号',
    `exam_name`     VARCHAR(100) DEFAULT NULL COMMENT '考试名称',
    `student_count` INT DEFAULT 0 COMMENT '归档考生数',
    `answer_count`  INT DEFAULT 0 COMMENT '归档答题明细数',
    `archive_size`  BIGINT DEFAULT 0 COMMENT '归档数据大小(字节)',
    `storage_tier`  VARCHAR(30) DEFAULT 'COLD_JSON' COMMENT '存储层级：COLD_JSON/OBJECT_STORAGE',
    `payload`       LONGTEXT DEFAULT NULL COMMENT '归档快照(JSON)，历史答卷冷存储',
    `create_time`   DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '归档时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='历史答卷分层归档表';

CREATE TABLE IF NOT EXISTS `exam_alert` (
    `id`          INT PRIMARY KEY AUTO_INCREMENT COMMENT '告警编号',
    `metric`      VARCHAR(50) NOT NULL COMMENT '指标名：POOL_WAIT/SLOW_SQL/QUEUE_BACKLOG/ERROR_RATE',
    `level`       VARCHAR(20) DEFAULT 'WARN' COMMENT '级别：INFO/WARN/CRITICAL',
    `message`     VARCHAR(300) DEFAULT NULL COMMENT '告警内容',
    `status`      TINYINT DEFAULT 0 COMMENT '状态：0未处理，1已处理',
    `auto_degrade` TINYINT DEFAULT 0 COMMENT '是否触发自动降级',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '触发时间',
    `resolve_time` DATETIME DEFAULT NULL COMMENT '恢复时间',
    KEY `idx_alert_status` (`status`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='统一监控告警记录表';

-- ---------- 11. 现有表扩展字段 ----------
CALL exam_v3_add_col('exam', 'stagger_seconds', 'stagger_seconds INT DEFAULT 0 COMMENT ''错峰准入步进(秒)，0表示同时开考''');
CALL exam_v3_add_col('exam', 'watermark', 'watermark TINYINT DEFAULT 1 COMMENT ''是否开启动态水印：0否，1是''');
CALL exam_v3_add_col('exam', 'shuffle_options', 'shuffle_options TINYINT DEFAULT 0 COMMENT ''是否选项乱序：0否，1是''');
CALL exam_v3_add_col('exam', 'max_same_paper', 'max_same_paper INT DEFAULT 0 COMMENT ''同一时间允许同卷人数上限，0不限''');
CALL exam_v3_add_col('exam', 'risk_mode', 'risk_mode TINYINT DEFAULT 1 COMMENT ''风险分级预警模式：0关闭，1开启（最终由人工复核）''');
CALL exam_v3_add_col('exam', 'async_grade', 'async_grade TINYINT DEFAULT 0 COMMENT ''是否异步判分削峰：0同步判分，1队列异步判分''');
CALL exam_v3_add_col('exam', 'site_id', 'site_id INT DEFAULT NULL COMMENT ''主考点编号''');

CALL exam_v3_add_col('student_exam_answer', 'answer_seq', 'answer_seq BIGINT DEFAULT 0 COMMENT ''客户端事件序号（防乱序覆盖）''');
CALL exam_v3_add_col('student_exam_answer', 'device_id', 'device_id VARCHAR(64) DEFAULT NULL COMMENT ''最后一次作答设备标识''');

CALL exam_v3_add_col('student_exam_score', 'device_id', 'device_id VARCHAR(64) DEFAULT NULL COMMENT ''最近作答设备标识''');
CALL exam_v3_add_col('student_exam_score', 'first_device_fp', 'first_device_fp VARCHAR(64) DEFAULT NULL COMMENT ''首登设备指纹（换设备交叉校验）''');
CALL exam_v3_add_col('student_exam_score', 'risk_score', 'risk_score INT DEFAULT 0 COMMENT ''服务端风险评分''');
CALL exam_v3_add_col('student_exam_score', 'risk_level', 'risk_level TINYINT DEFAULT 0 COMMENT ''风险等级：0正常，1低，2中，3高''');

CALL exam_v3_add_col('question', 'cognitive_level', 'cognitive_level VARCHAR(20) DEFAULT ''理解'' COMMENT ''认知层级：记忆/理解/应用/分析/评价''');
CALL exam_v3_add_col('question', 'estimated_difficulty', 'estimated_difficulty DECIMAL(4,2) DEFAULT NULL COMMENT ''统计难度系数P（答对率）''');
CALL exam_v3_add_col('question', 'discrimination', 'discrimination DECIMAL(4,2) DEFAULT NULL COMMENT ''区分度D（高低分组得分差）''');
CALL exam_v3_add_col('question', 'quality_score', 'quality_score DECIMAL(4,2) DEFAULT NULL COMMENT ''题目质量综合评分''');

-- ---------- 12. 新增索引 ----------
CALL exam_v3_add_idx('exam_answer_event', 'idx_event_exam_seq', 'INDEX idx_event_exam_seq (exam_id, student_id, seq)');
CALL exam_v3_add_idx('exam_audit_event', 'idx_audit_time', 'INDEX idx_audit_time (exam_id, create_time)');
CALL exam_v3_add_idx('exam_async_task', 'idx_task_type_status', 'INDEX idx_task_type_status (task_type, status)');
CALL exam_v3_add_idx('exam_candidate', 'idx_candidate_exam', 'INDEX idx_candidate_exam (exam_id, eligible, verify_status)');
CALL exam_v3_add_idx('exam_cluster_node', 'idx_node_heartbeat', 'INDEX idx_node_heartbeat (status, last_heartbeat)');

DROP PROCEDURE IF EXISTS `exam_v3_add_col`;
DROP PROCEDURE IF EXISTS `exam_v3_add_idx`;

-- ---------- 13. 初始化演示数据 ----------
INSERT IGNORE INTO `exam_region` (`id`, `code`, `name`, `parent_id`, `level`, `province`, `manager`) VALUES
(1, 'HQ',   '考试总部指挥中心', NULL, 1, '全国', '总考务办'),
(2, 'EAST', '华东考区', 1, 2, '江苏/浙江/上海', '华东考务组'),
(3, 'NORTH','华北考区', 1, 2, '北京/天津/河北', '华北考务组');

INSERT IGNORE INTO `exam_site` (`id`, `region_id`, `site_code`, `site_name`, `province`, `city`, `address`, `capacity`, `bandwidth_mbps`, `offline_enabled`, `status`) VALUES
(1, 2, 'SITE-NJ-01', '南京第一考点', '江苏', '南京', '江宁区考场 A 栋', 800, 200, 1, 1),
(2, 2, 'SITE-HZ-02', '杭州第二考点', '浙江', '杭州', '西湖区考场 B 栋', 600, 150, 1, 1),
(3, 3, 'SITE-BJ-03', '北京第三考点', '北京', '北京', '海淀区考场 C 栋', 1000, 300, 1, 1);

INSERT IGNORE INTO `exam_knowledge_edge` (`from_knowledge`, `to_knowledge`, `relation`, `weight`) VALUES
('Java基础', 'Servlet生命周期', '前置', 1.00),
('Java基础', '集合框架', '包含', 0.90),
('Java基础', '方法编写', '包含', 0.80),
('Web基础', 'HTTP协议', '关联', 0.85),
('Web基础', 'Servlet生命周期', '前置', 0.95),
('Web基础', 'HTML表单', '包含', 0.80),
('前端基础', 'HTML表单', '包含', 0.90),
('前端基础', 'CSS布局', '包含', 0.80),
('前端基础', 'JavaScript语法', '包含', 0.90),
('数据库', 'SQL查询', '包含', 0.95),
('数据库', 'JDBC编程', '前置', 0.85),
('数据库', '事务与ACID', '包含', 0.90),
('数据库', 'Web安全', '关联', 0.75),
('数据库', '性能优化', '关联', 0.70),
('网络基础', 'TCP连接', '包含', 1.00),
('HTTP协议', 'TCP连接', '前置', 0.90);

INSERT IGNORE INTO `exam_compliance_policy` (`policy_key`, `policy_name`, `capture_scope`, `retention_days`, `mask_level`, `access_role`, `consent_text`) VALUES
('IDENTITY', '考前身份核验', '姓名、学号、考点与批次、入场核验状态（服务端人工/规则核验，不做人脸识别）', 180, '部分脱敏', '1,2', '本人同意在考试入场环节核对姓名、学号与考点信息，核验数据仅用于考务管理。'),
('AUDIO_VIDEO', '考中画面采集（屏幕共享与老师抓拍）', '考生授权的实时屏幕共享（仅内存实时预览，不自动落盘）与老师端按需抓拍；摄像头/页面快照仅作浏览器兼容兜底，不采集考场外区域、不做多机位音视频录制', 90, '部分脱敏', '1,2', '本人知悉并同意：考试期间经本人授权的屏幕画面仅用于老师端实时监考，老师端可按需自行抓拍留痕，用于考后争议人工复核。'),
('AUDIT_LOG', '操作与答题轨迹', '服务端心跳、切屏告警、答题事件流与交卷记录；页面展示时对 IP 与设备指纹做脱敏', 365, '部分脱敏', '1,2', '系统记录考试操作轨迹以保障考试公平，风险评分仅作预警，人工复核后方可认定违规。'),
('ARCHIVE', '历史答卷归档', '已结束考试的成绩与答卷快照（JSON 冷归档，保留在线业务表）', 1095, '部分脱敏', '1,2', '历史答卷按教学档案周期留存，超期数据由管理员按周期人工归档或清理。');

INSERT IGNORE INTO `exam_runtime_config` (`config_key`, `config_value`, `description`) VALUES
('exam_freeze', '0', '考试期间冻结高风险变更（1开启；禁止高风险删除与结构变更）'),
('gray_release', '0', '灰度发布开关（1开启；新版本仅对灰度节点生效）'),
('gray_node_ratio', '20', '灰度节点比例(%)'),
('auto_degrade', '1', '异常自动降级开关（队列积压或错误率超阈值时降级非核心功能）'),
('read_write_split', '0', '读写分离开关（1启用只读连接路由，需配置只读实例）'),
('cache_enabled', '1', '热点试卷/考生信息多级缓存开关'),
('async_queue_enabled', '1', '异步削峰任务队列开关'),
('slow_sql_ms', '300', '慢 SQL 告警阈值(毫秒)');

-- 为已存在的考试补齐错峰批次与考点资格（已有资格记录不覆盖）
INSERT IGNORE INTO `exam_candidate` (`exam_id`, `student_id`, `site_id`, `batch_no`, `admit_offset_sec`, `eligible`, `verify_status`, `verify_method`)
SELECT e.id, u.id,
       CASE (u.id % 3) WHEN 0 THEN 3 WHEN 1 THEN 1 ELSE 2 END,
       (u.id % 4) + 1,
       ((u.id % 4) * COALESCE(e.stagger_seconds, 0)),
       1, 1, 'AUTO_REALNAME'
FROM exam e JOIN user u ON u.role = 3 AND u.status = 1
WHERE e.end_time > DATE_SUB(NOW(), INTERVAL 30 DAY);

UPDATE `exam` SET `site_id` = 1 WHERE `id` = 1 AND `site_id` IS NULL;
UPDATE `exam` SET `stagger_seconds` = 0, `watermark` = 1, `shuffle_options` = 0, `risk_mode` = 1 WHERE `id` = 1;

INSERT INTO `sys_log` (`user_id`, `username`, `operation`, `content`, `ip`, `create_time`)
VALUES (1, 'admin', '系统升级', '执行 v3 升级：超大规模架构模拟（多级考务、断点续考、事件流留痕、异步削峰、知识图谱与可观测性）', '127.0.0.1', NOW());

-- ============================================================
-- v3.1 考试监控屏幕共享与不定时抓拍增量（与 upgrade_v3_1.sql 一致）
-- ============================================================
-- ============================================================
-- OnlineExamSystem v3.1 增量升级：考试监控屏幕共享与不定时抓拍
-- 幂等执行：可重复运行，不覆盖已有业务数据
-- 合规边界：屏幕采集须考生主动授权（浏览器 getDisplayMedia），
--          抓拍仅用于考务复核，风险标记不直接认定作弊。
-- ============================================================

CREATE TABLE IF NOT EXISTS `exam_monitor_signal` (
  `id` INT NOT NULL AUTO_INCREMENT COMMENT '指令编号',
  `exam_id` INT NOT NULL COMMENT '考试编号',
  `student_id` INT NOT NULL COMMENT '考生编号（0=全体考生）',
  `cmd` VARCHAR(32) NOT NULL COMMENT 'REQUEST_SHARE/CAPTURE_NOW/START_RANDOM/STOP_RANDOM/STOP_SHARE',
  `params_json` VARCHAR(512) DEFAULT NULL COMMENT '指令参数（随机区间等）',
  `status` TINYINT NOT NULL DEFAULT 0 COMMENT '0待处理 1已执行 2已拒绝/未授权 3已过期',
  `created_by` INT DEFAULT NULL COMMENT '下发人编号',
  `created_at` DATETIME NOT NULL COMMENT '下发时间',
  `handled_at` DATETIME DEFAULT NULL COMMENT '学生端响应时间',
  `result_msg` VARCHAR(255) DEFAULT NULL COMMENT '执行结果说明',
  PRIMARY KEY (`id`),
  KEY `idx_signal_poll` (`exam_id`, `student_id`, `status`, `id`),
  KEY `idx_signal_exam_time` (`exam_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='监考屏幕共享与抓拍指令表';

CREATE TABLE IF NOT EXISTS `exam_monitor_capture` (
  `id` INT NOT NULL AUTO_INCREMENT COMMENT '抓拍编号',
  `exam_id` INT NOT NULL COMMENT '考试编号',
  `student_id` INT NOT NULL COMMENT '考生编号',
  `source` VARCHAR(16) NOT NULL DEFAULT 'SCREEN' COMMENT '采集来源：SCREEN/CAMERA/SNAPSHOT（页面快照）',
  `trigger_type` VARCHAR(16) NOT NULL DEFAULT 'RANDOM' COMMENT '触发方式：RANDOM/TEACHER/SHARE/MANUAL',
  `signal_id` INT DEFAULT NULL COMMENT '关联指令编号',
  `image_path` VARCHAR(255) NOT NULL COMMENT '服务端相对存储路径（脱敏文件名）',
  `image_size` INT NOT NULL DEFAULT 0 COMMENT '图片字节数',
  `device_id` VARCHAR(64) DEFAULT NULL COMMENT '客户端设备标识',
  `device_fp` VARCHAR(128) DEFAULT NULL COMMENT '服务端设备指纹',
  `ip` VARCHAR(64) DEFAULT NULL COMMENT '来源IP',
  `client_ts` BIGINT DEFAULT NULL COMMENT '客户端采集时间戳',
  `created_at` DATETIME NOT NULL COMMENT '服务端入库时间',
  PRIMARY KEY (`id`),
  KEY `idx_cap_exam_student` (`exam_id`, `student_id`, `id`),
  KEY `idx_cap_exam_time` (`exam_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='监考屏幕抓拍留痕表';

CREATE TABLE IF NOT EXISTS `exam_monitor_share_state` (
  `exam_id` INT NOT NULL COMMENT '考试编号',
  `student_id` INT NOT NULL COMMENT '考生编号',
  `status` VARCHAR(16) NOT NULL DEFAULT 'IDLE' COMMENT 'IDLE/REQUESTED/SHARING/DECLINED/STOPPED',
  `random_enabled` TINYINT NOT NULL DEFAULT 0 COMMENT '是否开启不定时抓拍',
  `random_min_sec` INT NOT NULL DEFAULT 45 COMMENT '不定时抓拍最小间隔(秒)',
  `random_max_sec` INT NOT NULL DEFAULT 150 COMMENT '不定时抓拍最大间隔(秒)',
  `last_capture_id` INT DEFAULT NULL COMMENT '最近一次抓拍编号',
  `last_capture_at` DATETIME DEFAULT NULL COMMENT '最近一次抓拍时间',
  `capture_count` INT NOT NULL DEFAULT 0 COMMENT '累计抓拍次数',
  `updated_at` DATETIME NOT NULL COMMENT '状态更新时间',
  PRIMARY KEY (`exam_id`, `student_id`),
  KEY `idx_share_exam` (`exam_id`, `updated_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='考生屏幕共享与抓拍状态表';

INSERT IGNORE INTO `exam_compliance_policy`
(`policy_key`, `policy_name`, `capture_scope`, `retention_days`, `mask_level`, `access_role`, `consent_text`, `enabled`)
VALUES
('SCREEN_CAPTURE', '屏幕共享与不定时抓拍',
 '仅在考生主动授权后采集考试屏幕画面，按低帧率压缩上传，不采集桌面外区域；不定时抓拍用于考后人工复核',
 90, '部分脱敏', '1,2',
 '本人知悉并同意：考试期间经本人授权的屏幕共享与不定时抓拍画面仅用于考务复核，按留存周期加密保存，是否违规由人工判定。',
 1);

INSERT IGNORE INTO `exam_runtime_config` (`config_key`, `config_value`, `description`) VALUES
('monitor_capture_enabled', '1', '屏幕共享与不定时抓拍总开关（1启用）'),
('monitor_capture_min_sec', '45', '不定时抓拍最小随机间隔(秒)'),
('monitor_capture_max_sec', '150', '不定时抓拍最大随机间隔(秒)'),
('monitor_capture_max_kb', '900', '单张抓拍图片最大体积(KB)'),
('monitor_share_frame_sec', '3', '屏幕共享帧上报间隔(秒)');

INSERT INTO `sys_log` (`user_id`, `username`, `operation`, `content`, `ip`, `create_time`)
VALUES (1, 'admin', '系统升级', '执行 v3.1 升级：考试监控新增屏幕共享与不定时截图抓拍（考生授权+合规留痕）', '127.0.0.1', NOW());

-- ============================================================
-- v3.2 增量：实时屏幕共享与老师端抓拍
-- 共享画面走 WebRTC 实时流（内存帧降级），不写抓拍表；抓拍由老师端自行截取留痕
-- ============================================================

CREATE TABLE IF NOT EXISTS `exam_rtc_signal` (
  `id` INT NOT NULL AUTO_INCREMENT COMMENT '信令编号',
  `exam_id` INT NOT NULL COMMENT '考试编号',
  `from_user` INT NOT NULL COMMENT '发送人编号',
  `to_user` INT NOT NULL COMMENT '接收人编号',
  `type` VARCHAR(16) NOT NULL COMMENT 'OFFER/ANSWER/ICE/BYE',
  `payload` TEXT NOT NULL COMMENT 'SDP 或 ICE 候选 JSON',
  `created_at` DATETIME NOT NULL COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_rtc_pull` (`exam_id`, `to_user`, `id`),
  KEY `idx_rtc_exam_time` (`exam_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='实时屏幕共享 WebRTC 信令表';

UPDATE `exam_compliance_policy`
SET `policy_name` = '实时屏幕共享与老师端抓拍',
    `capture_scope` = '实时屏幕共享须考生主动授权；共享画面仅作实时预览不自动留痕，老师端按需自行抓拍复核',
    `consent_text` = '本人知悉并同意：考试期间经本人授权的屏幕共享画面仅用于老师端实时监考，老师端可按需自行抓拍留痕。'
WHERE `policy_key` = 'SCREEN_CAPTURE';

UPDATE `exam_runtime_config`
SET `config_value` = '1', `description` = '实时共享降级帧间隔(秒)，仅在 WebRTC 不可用时用于实时预览'
WHERE `config_key` = 'monitor_share_frame_sec';

INSERT IGNORE INTO `exam_runtime_config` (`config_key`, `config_value`, `description`) VALUES
('monitor_live_mode', '1', '实时共享模式：1=WebRTC 实时流+内存帧降级，0=仅内存实时帧');

INSERT INTO `sys_log` (`user_id`, `username`, `operation`, `content`, `ip`, `create_time`)
VALUES (1, 'admin', '系统升级', '执行 v3.2 升级：屏幕共享改为实时流（WebRTC+内存帧降级），抓拍改由老师端从实时画面自行截取', '127.0.0.1', NOW());

-- 合规策略对齐系统真实采集范围：无多机位音视频、无人脸识别，画面仅来自授权实时共享与老师端抓拍
UPDATE `exam_compliance_policy`
SET `policy_name` = '考前身份核验',
    `capture_scope` = '姓名、学号、考点与批次、入场核验状态（服务端人工/规则核验，不做人脸识别）',
    `retention_days` = 180, `mask_level` = '部分脱敏', `access_role` = '1,2',
    `consent_text` = '本人同意在考试入场环节核对姓名、学号与考点信息，核验数据仅用于考务管理。'
WHERE `policy_key` = 'IDENTITY';

UPDATE `exam_compliance_policy`
SET `policy_name` = '考中画面采集（屏幕共享与老师抓拍）',
    `capture_scope` = '考生授权的实时屏幕共享（仅内存实时预览，不自动落盘）与老师端按需抓拍；摄像头/页面快照仅作浏览器兼容兜底，不采集考场外区域、不做多机位音视频录制',
    `retention_days` = 90, `mask_level` = '部分脱敏', `access_role` = '1,2',
    `consent_text` = '本人知悉并同意：考试期间经本人授权的屏幕画面仅用于老师端实时监考，老师端可按需自行抓拍留痕，用于考后争议人工复核。'
WHERE `policy_key` = 'AUDIO_VIDEO';

UPDATE `exam_compliance_policy`
SET `capture_scope` = '服务端心跳、切屏告警、答题事件流与交卷记录；页面展示时对 IP 与设备指纹做脱敏',
    `consent_text` = '系统记录考试操作轨迹以保障考试公平，风险评分仅作预警，人工复核后方可认定违规。'
WHERE `policy_key` = 'AUDIT_LOG';

UPDATE `exam_compliance_policy`
SET `capture_scope` = '已结束考试的成绩与答卷快照（JSON 冷归档，保留在线业务表）',
    `consent_text` = '历史答卷按教学档案周期留存，超期数据由管理员按周期人工归档或清理。'
WHERE `policy_key` = 'ARCHIVE';

UPDATE `exam_compliance_policy`
SET `capture_scope` = '实时屏幕共享须考生主动授权；共享画面仅作实时预览不自动留痕，老师端按需自行抓拍复核（trigger_type=TEACHER）',
    `access_role` = '1,2'
WHERE `policy_key` = 'SCREEN_CAPTURE';
