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

-- ---------- 13. 初始化业务数据 ----------
-- 组织架构（总部 / 考区 / 考点）不预置演示机构，由管理员在 /admin/org.html 中按真实考务需要自行配置。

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

-- ============================================================
-- v3.3 增量：隐私与审计中心升级（数据处理清单 + 证据访问审批 + 全链路审计事件流）
-- 定位：最小采集、明确目的、分级授权、人工复核、到期清理、全程可追溯
-- 原则：不做人脸识别、不做无差别全程录像、规则/AI 只标记不定罪、审计只追加
-- ============================================================

-- 1. 上层：数据处理清单（每类数据一行，区分策略开关与实际采集范围）
CREATE TABLE IF NOT EXISTS `exam_data_inventory` (
  `id` INT NOT NULL AUTO_INCREMENT COMMENT '清单编号',
  `data_key` VARCHAR(50) NOT NULL UNIQUE COMMENT '数据类别标识',
  `data_category` VARCHAR(80) NOT NULL COMMENT '数据类别：身份核验/屏幕采集/摄像头抓拍/答题轨迹/答卷归档等',
  `enable_condition` VARCHAR(160) NOT NULL COMMENT '开启条件：默认关闭/仅高利害考试/教师手动开启/考试必需',
  `policy_enabled` TINYINT NOT NULL DEFAULT 0 COMMENT '当前是否允许启用（0默认关闭，1按考试配置）',
  `purpose` VARCHAR(200) NOT NULL COMMENT '处理目的：身份核验/异常复核/成绩申诉',
  `collect_fields` VARCHAR(500) NOT NULL COMMENT '实际采集字段（明确到字段，不写模糊的"全程"）',
  `necessity` VARCHAR(500) NOT NULL COMMENT '必要性说明与更轻替代方案',
  `legal_basis` VARCHAR(200) NOT NULL COMMENT '法律或制度依据',
  `retention_base_days` INT NOT NULL DEFAULT 0 COMMENT '基础保存期限(天)，0=不落盘',
  `retention_dispute_rule` VARCHAR(200) NOT NULL COMMENT '争议冻结规则：存在申诉/调查时依法冻结，结束后重新计时',
  `storage_location` VARCHAR(160) NOT NULL COMMENT '存储位置与访问范围',
  `encryption` VARCHAR(160) DEFAULT NULL COMMENT '加密与第三方说明',
  `masking_rule` VARCHAR(240) NOT NULL COMMENT '脱敏规则：学号掩码、姓名只显示姓、IP末段隐藏、页面不展示原始视频',
  `access_roles` VARCHAR(300) NOT NULL COMMENT '主监考/复核教师/管理员分别能看什么',
  `approval_requirement` VARCHAR(240) NOT NULL COMMENT '审批要求：查看原始证据是否需要申请、谁审批',
  `consent_version` VARCHAR(30) NOT NULL COMMENT '告知文案版本',
  `consent_text` VARCHAR(600) NOT NULL COMMENT '考生考前看到的告知文案',
  `alternative_channel` VARCHAR(240) DEFAULT NULL COMMENT '替代核验或撤回同意后的替代通道',
  `status` VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：DRAFT草稿/PENDING待审批/ACTIVE生效/FROZEN已冻结/CLEARED已清理/DISABLED已停用',
  `version` VARCHAR(20) NOT NULL DEFAULT 'v1.0' COMMENT '策略版本',
  `change_reason` VARCHAR(300) DEFAULT NULL COMMENT '最近一次变更原因',
  `updated_by` VARCHAR(60) DEFAULT NULL COMMENT '最近更新人',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='数据处理清单（隐私策略中心）';

-- 2. 策略变更审批（修改采集范围、留存周期必须先填原因、走审批）
CREATE TABLE IF NOT EXISTS `exam_policy_change` (
  `id` INT NOT NULL AUTO_INCREMENT COMMENT '变更编号',
  `data_key` VARCHAR(50) NOT NULL COMMENT '数据类别标识',
  `change_type` VARCHAR(40) NOT NULL COMMENT '变更类型：RETENTION/SCOPE/MASKING/CONSENT/STATUS',
  `before_summary` VARCHAR(600) DEFAULT NULL COMMENT '变更前摘要',
  `after_summary` VARCHAR(600) NOT NULL COMMENT '变更后摘要',
  `reason` VARCHAR(500) NOT NULL COMMENT '变更原因（必填）',
  `applicant_id` INT DEFAULT NULL COMMENT '申请人编号',
  `applicant_name` VARCHAR(60) DEFAULT NULL COMMENT '申请人',
  `approver_id` INT DEFAULT NULL COMMENT '审批人编号',
  `approver_name` VARCHAR(60) DEFAULT NULL COMMENT '审批人',
  `status` VARCHAR(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING待审批/APPROVED已批准/REJECTED已驳回',
  `approve_comment` VARCHAR(500) DEFAULT NULL COMMENT '审批意见',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '申请时间',
  `approve_time` DATETIME DEFAULT NULL COMMENT '审批时间',
  PRIMARY KEY (`id`),
  KEY `idx_policy_change_key` (`data_key`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='隐私策略变更审批表';

-- 3. 考前告知与知情同意确认（版本、时间、是否勾选、是否撤回、替代通道）
CREATE TABLE IF NOT EXISTS `exam_consent_record` (
  `id` INT NOT NULL AUTO_INCREMENT COMMENT '确认编号',
  `exam_id` INT NOT NULL COMMENT '考试编号',
  `student_id` INT NOT NULL COMMENT '考生编号',
  `consent_version` VARCHAR(30) NOT NULL COMMENT '告知文案版本',
  `checked` TINYINT NOT NULL DEFAULT 0 COMMENT '是否勾选确认：1已确认，0未勾选',
  `confirm_time` DATETIME DEFAULT NULL COMMENT '确认时间',
  `withdraw_time` DATETIME DEFAULT NULL COMMENT '撤回时间',
  `withdraw_reason` VARCHAR(300) DEFAULT NULL COMMENT '撤回原因',
  `alternative_channel` VARCHAR(240) DEFAULT NULL COMMENT '替代核验方式',
  `ip_masked` VARCHAR(64) DEFAULT NULL COMMENT '脱敏IP',
  `device_fp_masked` VARCHAR(64) DEFAULT NULL COMMENT '脱敏设备指纹',
  `hash_value` VARCHAR(64) DEFAULT NULL COMMENT '确认凭据完整性摘要',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_consent_exam_stu_ver` (`exam_id`, `student_id`, `consent_version`),
  KEY `idx_consent_exam` (`exam_id`, `student_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='考前告知与知情同意确认记录表';

-- 4. 证据访问审批（申请—审批—限时访问—水印—留痕）
CREATE TABLE IF NOT EXISTS `exam_evidence_request` (
  `id` INT NOT NULL AUTO_INCREMENT COMMENT '申请编号',
  `exam_id` INT NOT NULL COMMENT '考试编号',
  `student_id` INT NOT NULL COMMENT '考生编号',
  `evidence_type` VARCHAR(40) NOT NULL COMMENT '证据类型：SCREEN_CAPTURE/CAMERA_CAPTURE/AUDIT_TRACE/ANSWER_SNAPSHOT',
  `evidence_ref_id` VARCHAR(80) DEFAULT NULL COMMENT '证据引用ID（不存大段画面）',
  `applicant_id` INT DEFAULT NULL COMMENT '申请人编号',
  `applicant_name` VARCHAR(60) DEFAULT NULL COMMENT '申请人',
  `approver_id` INT DEFAULT NULL COMMENT '审批人编号',
  `approver_name` VARCHAR(60) DEFAULT NULL COMMENT '审批人',
  `reason` VARCHAR(500) NOT NULL COMMENT '申请理由（关联异常编号/申诉编号）',
  `status` VARCHAR(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING待审批/APPROVED已批准/REJECTED已驳回/EXPIRED已过期',
  `valid_minutes` INT NOT NULL DEFAULT 30 COMMENT '限时访问时长(分钟)',
  `watermark` TINYINT NOT NULL DEFAULT 1 COMMENT '是否强制水印',
  `allow_download` TINYINT NOT NULL DEFAULT 0 COMMENT '是否允许下载（默认否）',
  `approve_comment` VARCHAR(500) DEFAULT NULL COMMENT '审批意见',
  `view_duration_sec` INT NOT NULL DEFAULT 0 COMMENT '实际查看时长(秒)',
  `download_count` INT NOT NULL DEFAULT 0 COMMENT '下载次数',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '申请时间',
  `approve_time` DATETIME DEFAULT NULL COMMENT '审批时间',
  `access_time` DATETIME DEFAULT NULL COMMENT '首次访问时间',
  PRIMARY KEY (`id`),
  KEY `idx_evidence_exam_stu` (`exam_id`, `student_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='敏感证据访问申请与审批留痕表';

-- 5. 下层：审计事件流（只追加 + 哈希链完整性校验，应用账号无 UPDATE/DELETE 权限）
CREATE TABLE IF NOT EXISTS `privacy_audit_chain` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '链上序号',
  `event_id` VARCHAR(64) NOT NULL COMMENT '事件ID（业务唯一）',
  `server_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '服务端可信时间',
  `exam_id` INT DEFAULT NULL COMMENT '考试编号',
  `student_id_masked` VARCHAR(40) DEFAULT NULL COMMENT '考生ID（脱敏展示）',
  `operator` VARCHAR(60) NOT NULL COMMENT '操作人',
  `role` VARCHAR(30) NOT NULL COMMENT '角色',
  `ip_masked` VARCHAR(64) DEFAULT NULL COMMENT '来源IP（脱敏）',
  `device_fp_masked` VARCHAR(64) DEFAULT NULL COMMENT '设备指纹（脱敏）',
  `action_type` VARCHAR(60) NOT NULL COMMENT '动作类型',
  `object_type` VARCHAR(40) NOT NULL COMMENT '对象类型',
  `object_id` VARCHAR(80) DEFAULT NULL COMMENT '对象ID',
  `before_summary` VARCHAR(300) DEFAULT NULL COMMENT '变更前后摘要-前',
  `after_summary` VARCHAR(300) DEFAULT NULL COMMENT '变更前后摘要-后',
  `result` VARCHAR(20) NOT NULL DEFAULT 'SUCCESS' COMMENT '结果：SUCCESS/DENIED/FAILED',
  `risk_level` TINYINT NOT NULL DEFAULT 0 COMMENT '风险等级：0信息/1低/2中/3高',
  `evidence_ref_id` VARCHAR(80) DEFAULT NULL COMMENT '关联证据ID（仅存引用与定位信息）',
  `prev_hash` CHAR(64) NOT NULL COMMENT '前一条事件哈希',
  `hash_value` CHAR(64) NOT NULL COMMENT '本条事件哈希链值',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_chain_event` (`event_id`),
  KEY `idx_chain_time` (`server_time`),
  KEY `idx_chain_exam` (`exam_id`, `student_id_masked`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='只追加全链路审计事件流（哈希链）';

-- 6. 到期清理与争议冻结任务留痕
CREATE TABLE IF NOT EXISTS `exam_retention_task` (
  `id` INT NOT NULL AUTO_INCREMENT COMMENT '任务编号',
  `data_key` VARCHAR(50) NOT NULL COMMENT '数据类别标识',
  `exam_id` INT DEFAULT NULL COMMENT '考试编号（空=全部）',
  `scope_desc` VARCHAR(300) NOT NULL COMMENT '清理范围说明',
  `plan_date` DATE DEFAULT NULL COMMENT '计划到期日',
  `rule_desc` VARCHAR(300) NOT NULL COMMENT '基础期限+争议冻结规则',
  `status` VARCHAR(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING待清理/FROZEN争议冻结/CLEARED已清理/ANONYMIZED已匿名化',
  `freeze_reason` VARCHAR(300) DEFAULT NULL COMMENT '冻结原因（申诉/调查）',
  `cleanup_note` VARCHAR(300) DEFAULT NULL COMMENT '清理留痕说明',
  `executed_by` VARCHAR(60) DEFAULT NULL COMMENT '执行人',
  `executed_time` DATETIME DEFAULT NULL COMMENT '执行时间',
  PRIMARY KEY (`id`),
  KEY `idx_retention_data` (`data_key`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='数据到期清理与争议冻结留痕表';

-- 7. 考生异常标记申诉（能看到被标记的类型、时间和说明，提交复核）
CREATE TABLE IF NOT EXISTS `exam_appeal` (
  `id` INT NOT NULL AUTO_INCREMENT COMMENT '申诉编号',
  `exam_id` INT NOT NULL COMMENT '考试编号',
  `student_id` INT NOT NULL COMMENT '考生编号',
  `mark_type` VARCHAR(60) DEFAULT NULL COMMENT '被标记类型（疑似异常）',
  `mark_time` DATETIME DEFAULT NULL COMMENT '被标记时间',
  `mark_desc` VARCHAR(300) DEFAULT NULL COMMENT '标记说明（疑似异常，非作弊认定）',
  `appeal_reason` VARCHAR(800) NOT NULL COMMENT '考生申诉理由',
  `status` VARCHAR(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING待受理/REVIEWING复核中/ACCEPTED已撤销预警/REJECTED维持预警',
  `reviewer_id` INT DEFAULT NULL COMMENT '复核教师编号',
  `reviewer_name` VARCHAR(60) DEFAULT NULL COMMENT '复核教师',
  `review_result` VARCHAR(800) DEFAULT NULL COMMENT '人工复核意见',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '提交时间',
  `handle_time` DATETIME DEFAULT NULL COMMENT '复核完成时间',
  PRIMARY KEY (`id`),
  KEY `idx_appeal_exam_stu` (`exam_id`, `student_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='考生异常标记申诉与人工复核表';

-- 8. 对齐旧合规策略表口径（继续供监控抓拍开关读取）
UPDATE `exam_compliance_policy`
SET `policy_name` = '实时屏幕共享与老师端抓拍',
    `capture_scope` = '仅高利害考试且考生主动授权；共享画面默认不自动落盘，仅内存实时预览；异常时由老师端人工抓拍留痕用于复核',
    `retention_days` = 90, `mask_level` = '学号掩码、姓名只显示姓、IP末段隐藏、页面不展示原始视频',
    `consent_text` = '本人知悉并同意：考试期间经本人授权的屏幕共享仅用于老师端实时监考，默认不自动录屏留存；仅在出现疑似异常时由老师端人工抓拍用于人工复核，可按规定申请查阅并申诉。'
WHERE `policy_key` = 'SCREEN_CAPTURE';

UPDATE `exam_compliance_policy`
SET `capture_scope` = '账号、姓名、学号、考点与批次、入场核验状态（服务端人工/规则核验，不做人脸识别）',
    `mask_level` = '学号掩码、姓名只显示姓、IP末段隐藏'
WHERE `policy_key` = 'IDENTITY';

UPDATE `exam_compliance_policy`
SET `capture_scope` = '服务端心跳、切屏告警、答题事件流与交卷记录（考试轨迹，仅用于异常复核与成绩申诉）',
    `mask_level` = '学号掩码、姓名只显示姓、IP末段隐藏'
WHERE `policy_key` = 'AUDIT_LOG';

UPDATE `exam_compliance_policy`
SET `capture_scope` = '成绩归档与原始答题快照分离：成绩按教学档案周期归档，原始答题快照仅在申诉/调查期间冻结',
    `mask_level` = '学号掩码、姓名只显示姓、下载需审批'
WHERE `policy_key` = 'ARCHIVE';

-- 9. 初始化数据处理清单（8 类数据，全部按系统真实实现填写）
INSERT IGNORE INTO `exam_data_inventory`
(`data_key`, `data_category`, `enable_condition`, `policy_enabled`, `purpose`, `collect_fields`,
 `necessity`, `legal_basis`, `retention_base_days`, `retention_dispute_rule`,
 `storage_location`, `encryption`, `masking_rule`, `access_roles`, `approval_requirement`,
 `consent_version`, `consent_text`, `alternative_channel`, `status`, `version`, `updated_by`) VALUES
('IDENTITY', '考前身份核验',
 '默认开启（考试必需；仅账号/学籍规则核验）', 1,
 '身份核验、考务管理',
 '账号(username)、姓名(real_name)、学号(student_no)、考点(site_id)、批次(batch_no)、入场核验状态(verify_status)、核验时间',
 '确认答题人身份与考生席位对应关系；已有更轻的账号+学籍+人工核验，系统不默认采集人脸。若考试确需人脸核验，须单独说明必要性、单独告知并提供人工证件核验替代方案。',
 '《学校考试管理规定》考生入场核验条款、考试纪律要求',
 180, '存在身份争议或成绩申诉时冻结对应核验记录，复核结束后重新计时',
 '业务库 exam_candidate / user，校内服务器，不向第三方提供',
 '数据库账号最小权限；传输走 HTTPS 8443',
 '学号掩码（只留后4位）、姓名只显示姓、IP末段隐藏',
 '主监考：本场入场状态；复核教师：争议考生核验记录；管理员：脱敏统计与审计留痕',
 '查看原始学籍信息需管理员审批并留痕',
 'CONSENT-v3.3',
 '考前将核对本人账号、姓名、学号与考点批次信息，仅用于入场身份核验与考务管理。系统不做人脸识别；如需额外核验将单独告知并提供人工证件核验替代方式。',
 '人工证件核验 / 考务现场登记',
 'ACTIVE', 'v3.3', 'admin'),

('LIVE_SHARE', '实时屏幕采集',
 '仅高利害考试 + 考生主动授权；默认关闭', 0,
 '异常复核（实时监考），不做无差别全程录像',
 '实时视频流或内存最新帧（WebRTC/内存帧降级）、授权状态(SHARING/IDLE)、授权与停止时间',
 '仅在考生授权后帮助主监考发现切屏、代考等疑似异常；采用实时流与 20 秒过期内存帧，默认不自动落盘，比全程录像保存 90 天的数据最小化程度更高。普通随堂测可关闭画面采集，仅记录切屏与心跳事件。',
 '《学校考试管理规定》考风考纪条款、考试授权监考要求',
 0, '实时画面不落盘；若异常触发老师端人工抓拍，则按抓拍条目的争议冻结规则处理',
 '内存 LiveFrameStore（20 秒自动过期）+ WebRTC 实时流，不写入业务库、不落盘',
 'WebRTC 传输；不提供录像文件下载接口',
 '页面不展示原始视频副本、仅在授权监考端实时查看；不落盘即无历史影像',
 '主监考：仅本场授权考生实时画面；复核教师：需审批后查看关联抓拍；管理员：仅查看授权状态统计',
 '实时观看需考生授权；查看历史抓拍按 TEACHER_CAPTURE 申请审批',
 'CONSENT-v3.3',
 '本场为高利害考试，可在考前单独授权实时屏幕共享给主监考用于异常复核。共享画面仅实时传输、默认不自动录屏保存；可随时停止共享，不停止答题。若拒绝授权，将采用人工巡考与考试轨迹核验方式。',
 '人工巡考 + 服务端考试轨迹核验',
 'ACTIVE', 'v3.3', 'admin'),

('TEACHER_CAPTURE', '老师端异常抓拍',
 '教师手动开启、仅在疑似异常时人工抓拍；默认关闭', 0,
 '异常复核、成绩申诉证据',
 '抓拍编号、考试ID、考生ID、来源(SCREEN/CAMERA/SNAPSHOT)、触发方式(TEACHER)、图片相对路径、字节数、服务端时间、来源IP与设备指纹摘要',
 '只在主监考发现疑似异常时人工截取单张画面作为复核证据，不做定时无差别抓拍；日志仅存引用ID与定位信息，不存大段画面。',
 '《学校考试管理规定》异常行为复核与申诉举证条款',
 90, '存在申诉、调查时依法冻结对应抓拍，复核结束后重新计时；到期自动删除或匿名化并留痕',
 '服务端 uploads/capture 目录（脱敏文件名）+ exam_monitor_capture 元数据，校内服务器',
 '图片文件按脱敏文件名保存；仅审批通过的限时链接访问，强制水印',
 '学号掩码、姓名只显示姓、IP末段隐藏、页面不展示原始视频（需审批进入限时查看）',
 '主监考：本场本人抓拍；复核教师：审批后限时查看关联证据；管理员：仅查看访问留痕，不直接浏览画面',
 '高敏画面走"申请—审批—限时访问—水印—留痕"，需主考或管理员审批，默认禁止下载',
 'CONSENT-v3.3',
 '考试期间如出现疑似异常，主监考可人工截取单张画面用于人工复核与申诉举证，不作为自动判定作弊的依据；考生可在考后查看被标记的类型、时间并申请复核。',
 '拒绝授权时采用人工巡考记录与考试轨迹复核',
 'ACTIVE', 'v3.3', 'admin'),

('CAMERA_FALLBACK', '摄像头/页面快照兜底',
 '默认关闭；仅浏览器不支持 getDisplayMedia 时按考试配置开启', 0,
 '浏览器兼容兜底与异常复核',
 '兼容兜底来源标记(CAMERA/SNAPSHOT)、单张图片元数据、服务端时间与IP摘要',
 '仅用于个别浏览器不支持屏幕共享时的最低限度兼容；普通随堂测无需开启，不采集考场外区域、不做多机位音视频录制。',
 '《学校考试管理规定》考试纪律要求',
 30, '与异常抓拍一致：争议期间冻结，结束后重新计时；到期自动清理',
 '服务端 uploads/capture 目录 + exam_monitor_capture 元数据，校内服务器',
 '同 TEACHER_CAPTURE',
 '学号掩码、姓名只显示姓、IP末段隐藏、页面不展示原始视频',
 '主监考：本场异常考生；复核教师：审批后访问；管理员：仅留痕',
 '同 TEACHER_CAPTURE，需申请审批',
 'CONSENT-v3.3',
 '仅当您的浏览器不支持屏幕共享且本场考试开启兼容模式时，才会使用摄像头或页面快照作为替代；该选项可单独撤回，撤回后改用人工巡考与轨迹核验。',
 '人工巡考 + 考试轨迹核验',
 'DISABLED', 'v3.3', 'admin'),

('ANSWER_TRACE', '答题轨迹与考试事件',
 '默认开启（考试必需）', 1,
 '断点续考、异常复核、成绩申诉',
 '服务端心跳(HEARTBEAT)、切屏告警(BLUR/LEAVE)、设备切换(DEVICE_SWITCH)、答题事件流(question_id/seq/answer/时间)、交卷状态',
 '保障答卷不丢失与答题顺序可恢复，辅助发现异常；风险评分仅作预警，最终违规认定由考务人员人工复核，不自动判定作弊。',
 '《学校考试管理规定》考试组织与答卷留痕条款',
 365, '成绩争议期间冻结相关答题事件，复核结束后重新计时；到期自动匿名化并留痕',
 '业务库 exam_answer_event / exam_audit_event / exam_violation，校内服务器',
 '数据库账号最小权限、HTTPS 8443 传输',
 '学号掩码、姓名只显示姓、IP末段隐藏、设备指纹截断展示',
 '主监考：本场考生事件；复核教师：争议考生事件；管理员：脱敏统计与审计留痕',
 '常规教学复核按角色授权；导出答题明细需管理员审批并留痕',
 'CONSENT-v3.3',
 '系统将记录答题过程、心跳、切屏与设备切换等事件，用于断点续考、异常预警与成绩申诉复核。风险提示仅作人工复核输入，不直接认定违规。',
 '考试必需项，无替代；不采集画面时仍可正常作答',
 'ACTIVE', 'v3.3', 'admin'),

('AUDIT_LOG', '全链路审计日志',
 '默认开启（合规必需，只追加不可删改）', 1,
 '全程可追溯、责任认定、合规审计',
 '事件ID、服务端可信时间、考试ID、考生ID掩码、操作人、角色、IP掩码、设备指纹掩码、动作类型、对象类型与ID、变更前后摘要、结果、风险等级、证据引用ID、哈希链值',
 '满足"谁在什么时候做了什么"的追溯要求；应用账号仅有追加权限，不提供普通修改、删除入口；日志只存证据引用ID与定位信息，不放大段人脸、视频或完整身份证号。',
 '《学校考试管理规定》考务留痕与数据安全管理条款',
 365, '涉及调查或申诉的审计链节点不得清理；调查结束后按档案周期执行只读归档',
 '独立审计表 privacy_audit_chain（课程设计同库独立权限；超大型部署独立审计库+WORM+异地备份+定期哈希校验）',
 'SHA-256 哈希链完整性校验；只追加；不提供修改/删除接口',
 '学号掩码、姓名只显示姓、IP末段隐藏、设备指纹截断展示',
 '主监考：本场操作留痕；复核教师：争议链路；管理员：完整性校验与只读归档',
 '仅管理员可发起完整性校验；不允许任何角色删除审计链',
 'CONSENT-v3.3',
 '为保障考试公平与可追溯，系统将记录考前、考中、考后及管理操作的关键审计事件，日志只追加并做完整性校验，展示时全部脱敏。',
 '考试必需项，无替代',
 'ACTIVE', 'v3.3', 'admin'),

('SCORE_ARCHIVE', '成绩归档',
 '默认开启（教学档案必需）', 1,
 '成绩归档、学号与分数查询',
 '成绩编号、考试ID、考生ID、客观题得分、主观题得分、总分、交卷状态、归档时间与存储层级',
 '成绩属于教学档案需要按周期留存；与原始答题快照分离，不把所有原始材料长期绑定在一起。',
 '《学校教学档案管理办法》、课程考核归档要求',
 1095, '成绩争议期间冻结对应成绩记录；复核结束后重新计时；到期按档案规定归档或匿名化',
 '业务库 student_exam_score + exam_archive（JSON 冷归档），校内服务器',
 '数据库账号最小权限、HTTPS 8443 传输',
 '学号掩码、姓名只显示姓、下载成绩单需审批',
 '主监考：本场成绩；复核教师：争议考生成绩；管理员：归档与统计',
 '批量导出成绩需管理员审批并留痕',
 'CONSENT-v3.3',
 '考试成绩按学校教学档案周期归档保存，用于成绩查询与复核；页面展示时对学号与姓名做脱敏。',
 '考试必需项，无替代',
 'ACTIVE', 'v3.3', 'admin'),

('RAW_SNAPSHOT', '原始答题快照',
 '仅成绩申诉或调查时冻结；默认不长期保存', 0,
 '成绩申诉复核',
 '答卷 JSON 快照、题目与作答原文、判分明细、争议编号、冻结原因与解冻时间',
 '只在出现成绩申诉或调查时冻结原始快照作为复核依据；申诉结束后解除冻结并重新计时清理，避免与成绩长期绑定。',
 '《学校考试管理规定》成绩复核与申诉处理条款',
 180, '存在申诉、调查时依法冻结，结束后重新计时；到期自动删除或匿名化并留痕',
 '业务库 exam_archive 与归档存储，校内服务器',
 '审批访问、HTTPS 8443 传输',
 '学号掩码、姓名只显示姓、下载需审批',
 '复核教师：审批后访问争议答卷；管理员：解冻与清理留痕；主监考：不可直接访问',
 '须提交申诉编号，经管理员审批后限时访问',
 'CONSENT-v3.3',
 '仅在您提出成绩申诉或考务调查时，才会冻结并复核原始答题快照；复核结束后按到期规则自动删除或匿名化。',
 '不冻结时按常规成绩归档处理',
 'ACTIVE', 'v3.3', 'admin');

-- 10. 初始化到期清理任务示例（均来自上述真实规则）
INSERT IGNORE INTO `exam_retention_task`
(`data_key`, `exam_id`, `scope_desc`, `plan_date`, `rule_desc`, `status`, `freeze_reason`, `cleanup_note`) VALUES
('TEACHER_CAPTURE', 6, '考试6 老师端异常抓拍（基础90天）', DATE_ADD(CURDATE(), INTERVAL 60 DAY),
 '基础90天；存在申诉/调查时依法冻结，结束后重新计时；到期自动删除/匿名化并留痕', 'PENDING', NULL, '等待到期执行'),
('CAMERA_FALLBACK', 6, '考试6 浏览器兼容兜底快照（默认关闭）', DATE_ADD(CURDATE(), INTERVAL 20 DAY),
 '基础30天；争议冻结，结束后重新计时', 'PENDING', NULL, '默认关闭，无数据时自动跳过'),
('RAW_SNAPSHOT', 6, '考试6 原始答题快照（默认不长期保存）', DATE_ADD(CURDATE(), INTERVAL 45 DAY),
 '基础180天；仅申诉/调查冻结，结束后重新计时', 'FROZEN', '存在成绩复核争议，冻结原始答题快照', '争议期间禁止清理'),
('SCORE_ARCHIVE', 6, '考试6 成绩归档（教学档案）', DATE_ADD(CURDATE(), INTERVAL 900 DAY),
 '基础1095天；成绩争议期间冻结，结束后重新计时', 'PENDING', NULL, '等待到期归档');

-- 11. 审计链初始化（写入升级事件本身，prev_hash 为创世值）
INSERT IGNORE INTO `privacy_audit_chain`
(`event_id`, `server_time`, `exam_id`, `student_id_masked`, `operator`, `role`, `ip_masked`,
 `device_fp_masked`, `action_type`, `object_type`, `object_id`, `before_summary`, `after_summary`,
 `result`, `risk_level`, `evidence_ref_id`, `prev_hash`, `hash_value`) VALUES
('BOOT-STRAP-v3.3', NOW(), NULL, NULL, 'admin', '管理员', '127.0.0.*', '-',
 'PRIVACY_CENTER_UPGRADE', 'POLICY', 'v3.3', '静态合规说明表',
 '数据处理清单+证据访问审批+全链路审计事件流；只追加哈希链、最小采集、人工复核',
 'SUCCESS', 0, NULL,
 '0000000000000000000000000000000000000000000000000000000000000000',
 '0000000000000000000000000000000000000000000000000000000000000000');

INSERT INTO `sys_log` (`user_id`, `username`, `operation`, `content`, `ip`, `create_time`)
VALUES (1, 'admin', '系统升级',
        '执行 v3.3 升级：隐私与审计中心改为数据处理清单+证据访问审批+全链路审计事件流，最小采集、人工复核、到期清理',
        '127.0.0.1', NOW());

-- ============================================================

-- ============================================================
-- v3.4 增量：组织架构去演示化，改为管理员自行配置
-- 说明：
-- 1. 不预置“1 个总部 / 2 个考区 / 3 个考点”等演示组织；
-- 2. 仅清理历史预置演示机构及其悬空引用，不删除管理员自行配置的组织；
-- 3. 总部、考区、考点由管理员在 /admin/org.html 中按真实考务需要维护，
--    指挥巡考中心 /admin/command.html 按当前配置动态展示。
-- ============================================================

-- 1. 清理演示考点关联的演示应急处置记录（保留管理员自行配置考点的处置记录）
DELETE FROM `exam_emergency_event`
WHERE `site_id` IN (SELECT id FROM `exam_site`
                    WHERE `site_code` IN ('SITE-NJ-01', 'SITE-HZ-02', 'SITE-BJ-03'));

-- 1.2 清理历史自动化脚本产生的演示应急处置留痕，避免指挥中心出现虚假“进行中/已处置”记录
DELETE FROM `exam_emergency_event` WHERE `reason` LIKE 'v3测试%' OR `reason` LIKE 'v3自动化测试%';

-- 2. 清理预置演示考点与考区（按编码精确匹配）
DELETE FROM `exam_site` WHERE `site_code` IN ('SITE-NJ-01', 'SITE-HZ-02', 'SITE-BJ-03');
DELETE FROM `exam_region` WHERE `code` IN ('HQ', 'EAST', 'NORTH');

-- 3. 清除已失效的考生考点分配，避免悬空引用
UPDATE `exam_candidate` SET `site_id` = NULL
WHERE `site_id` IS NOT NULL AND `site_id` NOT IN (SELECT id FROM `exam_site`);

-- 4. 组织配置字段约定（表结构已支持，无需新增表）
--    exam_region: level=1 总部（parent_id=NULL），level=2 考区（parent_id 指向总部）
--    exam_site:   region_id 指向已启用的考区（level=2）

INSERT INTO `sys_log` (`user_id`, `username`, `operation`, `content`, `ip`, `create_time`)
VALUES (1, 'admin', '系统升级',
        '执行 v3.4 升级：移除预置演示组织架构，总部/考区/考点改为管理员自行配置，指挥巡考按真实配置动态统计',
        '127.0.0.1', NOW());
