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
('IDENTITY', '考前身份核验', '姓名、学号、证件号后四位与实时人脸比对结果，仅用于入场核验', 180, '部分脱敏', '1,2', '本人同意在考试入场环节进行身份核验，核验数据仅用于考务管理。'),
('AUDIO_VIDEO', '考中多机位监考', '考位正面摄像头与屏幕录屏，不采集考场外无关区域', 90, '全脱敏', '1', '本人知悉考试过程将进行必要的音视频留痕，用于考后争议复核。'),
('AUDIT_LOG', '操作与答题轨迹', '服务端心跳、切屏告警、答题事件流与交卷记录', 365, '部分脱敏', '1,2', '系统记录考试操作轨迹以保障考试公平，人工复核后方可认定违规。'),
('ARCHIVE', '历史答卷归档', '已结束考试的成绩与答卷快照，转入低成本冷存储', 1095, '部分脱敏', '1,2', '历史答卷按教学档案周期留存，超期自动清理。');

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
