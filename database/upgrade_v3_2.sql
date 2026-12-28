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
