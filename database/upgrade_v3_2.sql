-- ============================================================
-- OnlineExamSystem v3.2 增量升级：实时屏幕共享与老师端抓拍
-- 幂等执行：可重复运行，不覆盖已有业务数据
-- 变更要点：
--   1. 学生端授权后建立实时共享（WebRTC 优先 + 内存实时帧降级），
--      共享过程不再由学生端生成抓拍留痕；
--   2. 抓拍由老师端在实时画面中自行截取并留痕；
--   3. 新增 WebRTC 信令表 exam_rtc_signal 用于点对点实时协商。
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
