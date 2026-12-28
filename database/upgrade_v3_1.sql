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
