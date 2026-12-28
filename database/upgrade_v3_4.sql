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
