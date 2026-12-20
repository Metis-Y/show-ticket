-- 仅在单独选定的压测库执行，业务库和普通演示库不创建 9100。
-- 需要已有 1 号场馆。遇错停止，不覆盖同 ID 场次。
SET @cn_now = UTC_TIMESTAMP() + INTERVAL 8 HOUR;
START TRANSACTION;
INSERT INTO tb_show (id, venue_id, title, pay_value, actual_value, type, status, start_time, finish_time)
VALUES (9100, 1, '压测专用·多票峰值', 0, 0, 1, 1, @cn_now + INTERVAL 11 DAY, @cn_now + INTERVAL 12 DAY);
INSERT INTO tb_show_stock (show_id, stock, begin_time, end_time)
VALUES (9100, 3000, @cn_now - INTERVAL 1 DAY, @cn_now + INTERVAL 10 DAY);
INSERT INTO refund_policy (show_id, refund_enabled, deadline_hours) VALUES (9100, 1, 2);
INSERT INTO refund_tier (policy_id, before_hours, refund_percent) VALUES (LAST_INSERT_ID(), 2, 100);
COMMIT;
