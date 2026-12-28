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
