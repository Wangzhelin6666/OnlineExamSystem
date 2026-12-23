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
    `create_time` DATETIME     DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间'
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
