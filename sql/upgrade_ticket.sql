USE show_ticket;

SET @ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'tb_show' AND column_name = 'start_time'
), 'DO 0', 'ALTER TABLE tb_show ADD COLUMN start_time DATETIME NULL COMMENT ''演出开始时间''');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'tb_show' AND column_name = 'finish_time'
), 'DO 0', 'ALTER TABLE tb_show ADD COLUMN finish_time DATETIME NULL COMMENT ''演出结束时间''');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 一人一张有效票的 DB 兜底：旧库若缺少生成列或条件唯一索引则补齐（幂等）。
-- 生成列 active_show_id 仅在订单有效（status 1/2/3）时等于 show_id，退款/取消后变 NULL 不占位。
SET @ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'tb_ticket_order' AND column_name = 'active_show_id'
), 'DO 0', 'ALTER TABLE tb_ticket_order ADD COLUMN active_show_id BIGINT UNSIGNED GENERATED ALWAYS AS (IF(status IN (1,2,3), show_id, NULL)) STORED');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'tb_ticket_order' AND index_name = 'uk_user_active_show'
), 'DO 0', 'ALTER TABLE tb_ticket_order ADD UNIQUE KEY uk_user_active_show (user_id, active_show_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS ticket (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    order_id BIGINT UNSIGNED NOT NULL,
    user_id BIGINT UNSIGNED NOT NULL,
    show_id BIGINT UNSIGNED NOT NULL,
    code CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status VARCHAR(10) NOT NULL,
    created_at DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ticket_order (order_id),
    UNIQUE KEY uk_ticket_code (code),
    KEY idx_ticket_user (user_id, created_at, id),
    KEY idx_ticket_show (show_id, status),
    CONSTRAINT ck_ticket_status CHECK (status IN ('UNUSED', 'USED', 'CANCELLED')),
    CONSTRAINT fk_ticket_order FOREIGN KEY (order_id) REFERENCES tb_ticket_order (id),
    CONSTRAINT fk_ticket_user FOREIGN KEY (user_id) REFERENCES tb_user (id),
    CONSTRAINT fk_ticket_show FOREIGN KEY (show_id) REFERENCES tb_show (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ticket_verify (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    ticket_id BIGINT UNSIGNED NOT NULL,
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    staff_id BIGINT UNSIGNED NOT NULL,
    created_at DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_verify_ticket (ticket_id),
    UNIQUE KEY uk_verify_request (request_id),
    KEY idx_verify_time (created_at, id),
    KEY idx_verify_staff (staff_id, created_at, id),
    CONSTRAINT fk_verify_ticket FOREIGN KEY (ticket_id) REFERENCES ticket (id),
    CONSTRAINT fk_verify_staff FOREIGN KEY (staff_id) REFERENCES tb_user (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 停写升级时为旧的已支付订单补发 UUID v4。已核销历史缺少核销人员，不生成核销事实。
INSERT INTO ticket (order_id, user_id, show_id, code, status, created_at)
SELECT o.id, o.user_id, o.show_id,
       LOWER(CONCAT(HEX(RANDOM_BYTES(4)), '-', HEX(RANDOM_BYTES(2)),
                    '-4', RIGHT(HEX(RANDOM_BYTES(2)), 3), '-',
                    ELT(1 + MOD(CONV(HEX(RANDOM_BYTES(1)), 16, 10), 4), '8', '9', 'a', 'b'),
                    RIGHT(HEX(RANDOM_BYTES(2)), 3), '-', HEX(RANDOM_BYTES(6)))),
       'UNUSED', COALESCE(o.pay_time, o.create_time)
FROM tb_ticket_order o LEFT JOIN ticket existing ON existing.order_id = o.id
WHERE o.status = 2 AND existing.id IS NULL;
