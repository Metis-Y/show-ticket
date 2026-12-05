USE show_ticket;

CREATE TABLE IF NOT EXISTS `role` (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    code VARCHAR(32) NOT NULL,
    name VARCHAR(64) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_role_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS permission (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    code VARCHAR(64) NOT NULL,
    name VARCHAR(64) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_permission_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS user_role (
    user_id BIGINT UNSIGNED NOT NULL,
    role_id BIGINT UNSIGNED NOT NULL,
    PRIMARY KEY (user_id, role_id),
    KEY idx_user_role_role (role_id, user_id),
    CONSTRAINT fk_user_role_user FOREIGN KEY (user_id) REFERENCES tb_user (id) ON DELETE CASCADE,
    CONSTRAINT fk_user_role_role FOREIGN KEY (role_id) REFERENCES `role` (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS role_permission (
    role_id BIGINT UNSIGNED NOT NULL,
    permission_id BIGINT UNSIGNED NOT NULL,
    PRIMARY KEY (role_id, permission_id),
    KEY idx_role_permission_permission (permission_id, role_id),
    CONSTRAINT fk_role_permission_role FOREIGN KEY (role_id) REFERENCES `role` (id),
    CONSTRAINT fk_role_permission_permission FOREIGN KEY (permission_id) REFERENCES permission (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS operation_log (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id BIGINT UNSIGNED NOT NULL,
    module VARCHAR(64) NOT NULL,
    action VARCHAR(64) NOT NULL,
    target_id BIGINT NULL,
    success TINYINT(1) NOT NULL,
    reason VARCHAR(160) NULL,
    duration_ms BIGINT UNSIGNED NOT NULL,
    path VARCHAR(255) NULL,
    method VARCHAR(16) NULL,
    create_time DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_log_time (create_time, id),
    KEY idx_log_user_time (user_id, create_time, id),
    KEY idx_log_module_time (module, create_time, id),
    KEY idx_log_success_time (success, create_time, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

START TRANSACTION;
INSERT INTO `role` (code, name) VALUES
    ('USER', '普通用户'), ('STAFF', '验票员'), ('ADMIN', '超级管理员')
ON DUPLICATE KEY UPDATE id = id;

INSERT INTO permission (code, name) VALUES
    ('order:buy', '购票及支付'),
    ('order:read', '查询本人订单'),
    ('ticket:read', '查询本人电子票'),
    ('account:use', '普通用户账号功能'),
    ('social:use', '关注、评论及收藏'),
    ('review:upload', '上传评论图片'),
    ('ticket:verify', '核销票券'),
    ('ticket:verification:read', '查询核销记录'),
    ('audit:read', '查询操作审计')
ON DUPLICATE KEY UPDATE id = id;

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM `role` r JOIN permission p ON
    (r.code = 'USER' AND p.code IN (
        'order:buy', 'order:read', 'ticket:read', 'account:use', 'social:use', 'review:upload'))
    OR (r.code = 'STAFF' AND p.code IN ('ticket:verify', 'ticket:verification:read'))
    OR (r.code = 'ADMIN' AND p.code = 'audit:read')
ON DUPLICATE KEY UPDATE role_id = role_permission.role_id;

INSERT INTO user_role (user_id, role_id)
SELECT u.id, r.id FROM tb_user u JOIN `role` r ON r.code = 'USER'
LEFT JOIN user_role existing ON existing.user_id = u.id
WHERE existing.user_id IS NULL
ON DUPLICATE KEY UPDATE user_id = user_role.user_id;
COMMIT;
