USE show_ticket;

-- 候补功能已移除：删除孤立表（该表未在 show_ticket.sql 中定义）
DROP TABLE IF EXISTS tb_ticket_waitlist;

-- tb_ticket_order.source 随候补移除；旧库若手工加过则幂等删除
SET @ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'tb_ticket_order' AND column_name = 'source'
), 'ALTER TABLE tb_ticket_order DROP COLUMN source', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;