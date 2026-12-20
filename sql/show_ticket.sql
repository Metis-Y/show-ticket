-- =====================================================
-- 演出抢票平台 show_ticket
-- 表结构与实体一一对应，使用 utf8mb4
-- =====================================================
CREATE DATABASE IF NOT EXISTS show_ticket DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE show_ticket;

DROP TABLE IF EXISTS agent_turn;
DROP TABLE IF EXISTS agent_context;
CREATE TABLE IF NOT EXISTS agent_context (
    user_id BIGINT NOT NULL PRIMARY KEY,
    summary MEDIUMTEXT NOT NULL COMMENT '已有对话的自然语言摘要',
    summary_turn_id BIGINT NOT NULL DEFAULT 0 COMMENT '已摘要的最后一轮 ID',
    venue_id BIGINT DEFAULT NULL,
    venue_name VARCHAR(255) DEFAULT NULL,
    token_count INT NOT NULL DEFAULT 0 COMMENT '保留的对话内容所占 Token 估值',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='票务助手单用户上下文';

CREATE TABLE IF NOT EXISTS agent_turn (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    question TEXT NOT NULL,
    answer MEDIUMTEXT NOT NULL,
    mode VARCHAR(12) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_agent_turn_user (user_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='票务助手已完成的问答';

DROP TABLE IF EXISTS refund_material;
DROP TABLE IF EXISTS refund_case;
DROP TABLE IF EXISTS refund_draft;
DROP TABLE IF EXISTS refund_fee_tier;
DROP TABLE IF EXISTS refund_tier;
DROP TABLE IF EXISTS refund_policy;
DROP TABLE IF EXISTS ticket_verify;
DROP TABLE IF EXISTS ticket;
DROP TABLE IF EXISTS tb_stock_release_outbox;
DROP TABLE IF EXISTS tb_ticket_waitlist;
DROP TABLE IF EXISTS tb_follow;
DROP TABLE IF EXISTS tb_review_comments;
DROP TABLE IF EXISTS tb_review;
DROP TABLE IF EXISTS tb_ticket_order;
DROP TABLE IF EXISTS tb_show_stock;
DROP TABLE IF EXISTS tb_show;
DROP TABLE IF EXISTS tb_show_type;
DROP TABLE IF EXISTS tb_venue;
DROP TABLE IF EXISTS user_role;
DROP TABLE IF EXISTS role_permission;
DROP TABLE IF EXISTS operation_log;
DROP TABLE IF EXISTS `role`;
DROP TABLE IF EXISTS permission;
DROP TABLE IF EXISTS tb_user_info;
DROP TABLE IF EXISTS tb_user;

-- ---------------------------
-- 用户
-- ---------------------------
CREATE TABLE tb_user (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    phone       VARCHAR(11)     NOT NULL COMMENT '手机号',
    password    VARCHAR(128)             DEFAULT '' COMMENT '密码',
    nick_name   VARCHAR(32)     NOT NULL COMMENT '昵称',
    icon        VARCHAR(255)             DEFAULT '' COMMENT '头像',
    create_time TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_phone (phone)
) COMMENT '用户';

CREATE TABLE tb_user_info (
    user_id     BIGINT UNSIGNED NOT NULL COMMENT '主键，用户id',
    city        VARCHAR(64)              DEFAULT '' COMMENT '城市',
    introduce   VARCHAR(128)             DEFAULT '' COMMENT '个人介绍',
    fans        INT UNSIGNED             DEFAULT 0 COMMENT '粉丝数',
    followee    INT UNSIGNED             DEFAULT 0 COMMENT '关注数',
    gender      TINYINT(1)               DEFAULT 0 COMMENT '性别 0男 1女',
    birthday    DATE                              COMMENT '生日',
    credits     INT UNSIGNED             DEFAULT 0 COMMENT '积分',
    level       TINYINT(1)               DEFAULT 0 COMMENT '等级',
    create_time TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id)
) COMMENT '用户详情';

-- ---------------------------
-- 场馆 / 演出分类 / 演出 / 票档
-- ---------------------------
CREATE TABLE tb_venue (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    name        VARCHAR(64)     NOT NULL COMMENT '场馆名称',
    type_id     BIGINT UNSIGNED NOT NULL COMMENT '演出分类id',
    images      VARCHAR(1024)            DEFAULT '' COMMENT '场馆图片，多张逗号分隔',
    city        VARCHAR(64) NOT NULL DEFAULT '' COMMENT '所在城市',
    area        VARCHAR(64)              DEFAULT '' COMMENT '所在商圈',
    address     VARCHAR(255)             DEFAULT '' COMMENT '详细地址',
    x           DOUBLE                   DEFAULT NULL COMMENT '经度',
    y           DOUBLE                   DEFAULT NULL COMMENT '纬度',
    avg_price   BIGINT UNSIGNED          DEFAULT 0 COMMENT '平均票价（分）',
    sold        INT UNSIGNED             DEFAULT 0 COMMENT '累计售票数',
    comments    INT UNSIGNED             DEFAULT 0 COMMENT '评论数',
    score       INT UNSIGNED             DEFAULT 40 COMMENT '评分，1~50',
    open_hours  VARCHAR(32)              DEFAULT '' COMMENT '开放时间',
    create_time TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_type_id (type_id)
) COMMENT '场馆';

CREATE TABLE tb_show_type (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    name        VARCHAR(32)     NOT NULL COMMENT '分类名称',
    icon        VARCHAR(255)             DEFAULT '' COMMENT '图标',
    sort        INT                      DEFAULT 0 COMMENT '排序',
    create_time TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
) COMMENT '演出分类';

CREATE TABLE tb_show (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    venue_id     BIGINT UNSIGNED NOT NULL COMMENT '场馆id',
    title        VARCHAR(128)    NOT NULL COMMENT '演出标题',
    sub_title    VARCHAR(255)             DEFAULT '' COMMENT '副标题',
    description  TEXT COMMENT '演出简介',
    tags         VARCHAR(255) COMMENT '风格标签',
    rules        VARCHAR(1024)            DEFAULT '' COMMENT '购票须知',
    pay_value    BIGINT UNSIGNED          DEFAULT 0 COMMENT '票价（分）',
    actual_value BIGINT UNSIGNED          DEFAULT 0 COMMENT '原价（分）',
    type         TINYINT UNSIGNED         DEFAULT 0 COMMENT '演出类型，关联 tb_show_type.id',
    status       TINYINT UNSIGNED         DEFAULT 1 COMMENT '状态 1上架 0下架',
    start_time   DATETIME                DEFAULT NULL COMMENT '演出开始时间',
    finish_time  DATETIME                DEFAULT NULL COMMENT '演出结束时间',
    create_time  TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time  TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_venue_id (venue_id)
) COMMENT '演出';

CREATE TABLE tb_show_stock (
    show_id     BIGINT UNSIGNED NOT NULL COMMENT '演出id',
    stock       INT                      DEFAULT 0 COMMENT '剩余票数',
    create_time TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    begin_time  DATETIME                 DEFAULT NULL COMMENT '开售时间',
    end_time    DATETIME                 DEFAULT NULL COMMENT '停售时间',
    update_time TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (show_id)
) COMMENT '演出票档';

-- ---------------------------
-- 订单
-- ---------------------------
CREATE TABLE tb_ticket_order (
    id          BIGINT UNSIGNED NOT NULL COMMENT '订单id（Redis 全局唯一ID）',
    user_id     BIGINT UNSIGNED NOT NULL COMMENT '下单用户id',
    show_id     BIGINT UNSIGNED NOT NULL COMMENT '演出id',
    pay_type    TINYINT UNSIGNED         DEFAULT NULL COMMENT '支付方式 1余额 2支付宝 3微信',
    status      TINYINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '1未支付 2已支付 3已使用 4已取消 5退款中 6已退款',
    create_time DATETIME        NOT NULL COMMENT '下单时间',
    pay_amount  BIGINT                   DEFAULT NULL COMMENT '实付金额（分）',
    refund_amount BIGINT                 DEFAULT NULL COMMENT '实退金额（分）',
    pay_time    DATETIME                 DEFAULT NULL COMMENT '支付时间',
    use_time    DATETIME                 DEFAULT NULL COMMENT '入场时间',
    refund_time DATETIME                 DEFAULT NULL COMMENT '退款时间',
    update_time DATETIME                 DEFAULT NULL COMMENT '更新时间',
    -- 一人一票的 DB 兜底：只对「有效票」（未支付/已支付/已使用）唯一；
    -- 已取消/退款中/已退款时该列自动变 NULL，不占位，所以取消后仍可重新购买。
    -- active_show_id 是生成列，随 status 自动计算，应用层无需读写。
    active_show_id BIGINT UNSIGNED
        GENERATED ALWAYS AS (IF(status IN (1,2,3), show_id, NULL)) STORED,
    PRIMARY KEY (id),
    KEY idx_user_id (user_id),
    KEY idx_show_id (show_id),
    KEY idx_status_create (status, create_time),
    UNIQUE KEY uk_user_active_show (user_id, active_show_id)
) COMMENT '购票订单';

-- ---------------------------
-- 一场一条政策，禁退时没有截止时间和阶梯
-- ---------------------------
CREATE TABLE refund_policy (
    id             BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
    show_id        BIGINT UNSIGNED NOT NULL,
    refund_enabled TINYINT NOT NULL COMMENT '1 支持普通退票，0 禁退',
    deadline_hours INT NULL COMMENT '开演前多少小时截止，0 为开演即截止',
    special_rules  VARCHAR(1024) NULL COMMENT '人工复核条款',
    create_time    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_policy_show (show_id),
    CONSTRAINT fk_policy_show FOREIGN KEY (show_id) REFERENCES tb_show(id) ON DELETE CASCADE,
    CONSTRAINT ck_policy_deadline CHECK (
        (refund_enabled = 0 AND deadline_hours IS NULL)
        OR (refund_enabled = 1 AND deadline_hours IS NOT NULL AND deadline_hours >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '场次退票规则';

CREATE TABLE refund_tier (
    id             BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
    policy_id      BIGINT UNSIGNED NOT NULL,
    before_hours   INT NOT NULL COMMENT '距开演至少多少小时',
    refund_percent DECIMAL(5,2) NOT NULL COMMENT '退款百分比，80 表示退实付的 80%',
    UNIQUE KEY uk_tier_policy_hours (policy_id, before_hours),
    CONSTRAINT fk_tier_policy FOREIGN KEY (policy_id) REFERENCES refund_policy(id) ON DELETE CASCADE,
    CONSTRAINT ck_tier_hours CHECK (before_hours >= 0),
    CONSTRAINT ck_tier_percent CHECK (refund_percent > 0 AND refund_percent <= 100)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '退款比例阶梯';

-- ---------------------------
-- 电子票 / 核销
-- ---------------------------
CREATE TABLE ticket (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    order_id   BIGINT UNSIGNED NOT NULL,
    user_id    BIGINT UNSIGNED NOT NULL,
    show_id    BIGINT UNSIGNED NOT NULL,
    code       CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status     VARCHAR(10) NOT NULL,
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '电子票';

-- 特殊退款申请
CREATE TABLE IF NOT EXISTS refund_draft (
    id                 BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
    user_id            BIGINT UNSIGNED NOT NULL,
    ticket_id          BIGINT UNSIGNED NOT NULL,
    reason             TEXT NOT NULL COMMENT '用户申请理由',
    special_rules      VARCHAR(1024) NOT NULL COMMENT '申请时的特殊条款原文',
    summary            TEXT NULL COMMENT '申请摘要',
    status             VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT '草稿、待确认、已提交、已取消',
    confirmation_hash  CHAR(64) NULL COMMENT '确认凭据摘要',
    confirm_expires_at DATETIME NULL,
    create_time        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY idx_draft_user_ticket (user_id, ticket_id),
    CONSTRAINT fk_draft_ticket FOREIGN KEY (ticket_id) REFERENCES ticket (id),
    CONSTRAINT ck_draft_status CHECK (status IN ('DRAFT', 'READY', 'SUBMITTED', 'CANCELLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '特殊退款申请草稿';

CREATE TABLE IF NOT EXISTS refund_case (
    id        BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
    draft_id  BIGINT UNSIGNED NOT NULL COMMENT '已确认的草稿，保留申请理由、条款和摘要',
    user_id   BIGINT UNSIGNED NOT NULL,
    ticket_id BIGINT UNSIGNED NOT NULL,
    status    VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT '提交后待审核',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    pending_ticket_id BIGINT UNSIGNED
        GENERATED ALWAYS AS (IF(status = 'PENDING', ticket_id, NULL)) STORED,
    UNIQUE KEY uk_case_draft (draft_id),
    UNIQUE KEY uk_case_pending_ticket (pending_ticket_id),
    KEY idx_case_user (user_id, id),
    CONSTRAINT fk_case_draft FOREIGN KEY (draft_id) REFERENCES refund_draft (id),
    CONSTRAINT fk_case_ticket FOREIGN KEY (ticket_id) REFERENCES ticket (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '特殊退款工单';

CREATE TABLE IF NOT EXISTS refund_material (
    id          BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
    user_id     BIGINT UNSIGNED NOT NULL,
    draft_id    BIGINT UNSIGNED NOT NULL,
    case_id     BIGINT UNSIGNED NULL COMMENT '确认建单后绑定',
    file_path   VARCHAR(512) NOT NULL COMMENT '私有目录下的图片相对路径',
    file_size   BIGINT UNSIGNED NOT NULL COMMENT '字节数',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_material_draft FOREIGN KEY (draft_id) REFERENCES refund_draft (id),
    CONSTRAINT fk_material_case FOREIGN KEY (case_id) REFERENCES refund_case (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '特殊退款图片材料，一张图片一条记录';

CREATE TABLE ticket_verify (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    ticket_id  BIGINT UNSIGNED NOT NULL,
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    staff_id   BIGINT UNSIGNED NOT NULL,
    created_at DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_verify_ticket (ticket_id),
    UNIQUE KEY uk_verify_request (request_id),
    KEY idx_verify_time (created_at, id),
    KEY idx_verify_staff (staff_id, created_at, id),
    CONSTRAINT fk_verify_ticket FOREIGN KEY (ticket_id) REFERENCES ticket (id),
    CONSTRAINT fk_verify_staff FOREIGN KEY (staff_id) REFERENCES tb_user (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '核销记录';

-- ---------------------------
-- 库存回补 Outbox（超时关单 / 退票共用）
-- 业务事务内写入任务，提交后同步回补 Redis；失败由定时任务按 next_attempt_at 重试。
-- ---------------------------
CREATE TABLE tb_stock_release_outbox (
    order_id        BIGINT UNSIGNED NOT NULL COMMENT '订单id',
    show_id         BIGINT UNSIGNED NOT NULL COMMENT '演出id',
    user_id         BIGINT UNSIGNED NOT NULL COMMENT '用户id',
    created_at      TIMESTAMP(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '入队时间，同时作为 24 小时重试上限',
    next_attempt_at TIMESTAMP(3)    NOT NULL COMMENT '下次重试时间',
    completed_at    TIMESTAMP(3)             DEFAULT NULL COMMENT '完成时间，NULL 表示待处理',
    PRIMARY KEY (order_id),
    KEY idx_stock_release_due (completed_at, next_attempt_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '超时关单/退票的 Redis 库存回补任务';

-- ---------------------------
-- 剧评 / 评论 / 关注
-- ---------------------------
CREATE TABLE tb_review (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    venue_id    BIGINT UNSIGNED NOT NULL COMMENT '场馆id',
    user_id     BIGINT UNSIGNED NOT NULL COMMENT '作者id',
    title       VARCHAR(255)             DEFAULT '' COMMENT '标题',
    images      VARCHAR(2048)            DEFAULT '' COMMENT '图片，多张逗号分隔',
    content     VARCHAR(2048)            DEFAULT '' COMMENT '正文',
    liked       INT UNSIGNED             DEFAULT 0 COMMENT '点赞数',
    comments    INT UNSIGNED             DEFAULT 0 COMMENT '评论数',
    create_time TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_venue_id (venue_id),
    KEY idx_user_id (user_id)
) COMMENT '观演剧评';

CREATE TABLE tb_review_comments (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    user_id     BIGINT UNSIGNED NOT NULL COMMENT '评论用户id',
    review_id   BIGINT UNSIGNED NOT NULL COMMENT '剧评id',
    parent_id   BIGINT UNSIGNED          DEFAULT 0 COMMENT '一级评论id',
    answer_id   BIGINT UNSIGNED          DEFAULT 0 COMMENT '回复的评论id',
    content     VARCHAR(512)    NOT NULL COMMENT '内容',
    liked       INT UNSIGNED             DEFAULT 0 COMMENT '点赞数',
    status      TINYINT(1)               DEFAULT 0 COMMENT '0正常 1被举报 2禁止查看',
    create_time TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_review_id (review_id)
) COMMENT '剧评评论';

CREATE TABLE tb_follow (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    user_id        BIGINT UNSIGNED NOT NULL COMMENT '关注者id',
    follow_user_id BIGINT UNSIGNED NOT NULL COMMENT '被关注者id',
    create_time    TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_follow (user_id, follow_user_id)
) COMMENT '关注关系';

-- ---------------------------
-- RBAC 权限 / 操作审计
-- ---------------------------
CREATE TABLE `role` (
    id   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    code VARCHAR(32) NOT NULL,
    name VARCHAR(64) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_role_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '角色';

CREATE TABLE permission (
    id   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    code VARCHAR(64) NOT NULL,
    name VARCHAR(64) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_permission_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '权限';

CREATE TABLE user_role (
    user_id BIGINT UNSIGNED NOT NULL,
    role_id BIGINT UNSIGNED NOT NULL,
    PRIMARY KEY (user_id, role_id),
    KEY idx_user_role_role (role_id, user_id),
    CONSTRAINT fk_user_role_user FOREIGN KEY (user_id) REFERENCES tb_user (id) ON DELETE CASCADE,
    CONSTRAINT fk_user_role_role FOREIGN KEY (role_id) REFERENCES `role` (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '用户角色';

CREATE TABLE role_permission (
    role_id       BIGINT UNSIGNED NOT NULL,
    permission_id BIGINT UNSIGNED NOT NULL,
    PRIMARY KEY (role_id, permission_id),
    KEY idx_role_permission_permission (permission_id, role_id),
    CONSTRAINT fk_role_permission_role FOREIGN KEY (role_id) REFERENCES `role` (id),
    CONSTRAINT fk_role_permission_permission FOREIGN KEY (permission_id) REFERENCES permission (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '角色权限';

CREATE TABLE operation_log (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id     BIGINT UNSIGNED NOT NULL,
    module      VARCHAR(64) NOT NULL,
    action      VARCHAR(64) NOT NULL,
    target_id   BIGINT NULL,
    success     TINYINT(1) NOT NULL,
    reason      VARCHAR(160) NULL,
    duration_ms BIGINT UNSIGNED NOT NULL,
    path        VARCHAR(255) NULL,
    method      VARCHAR(16) NULL,
    create_time DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_log_time (create_time, id),
    KEY idx_log_user_time (user_id, create_time, id),
    KEY idx_log_module_time (module, create_time, id),
    KEY idx_log_success_time (success, create_time, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '操作审计';

-- =====================================================
-- 种子数据
-- =====================================================
INSERT INTO tb_user (id, phone, nick_name, icon) VALUES
(1, '13800000001', '阿云', '/imgs/icons/1.jpg'),
(2, '13800000002', '小满', '/imgs/icons/2.jpg'),
(3, '13800000003', '老陈', '/imgs/icons/3.jpg'),
(4, '13800000004', '木木', '/imgs/icons/4.jpg'),
(5, '13800000005', '大鱼', '/imgs/icons/5.jpg'),
(6, '13800000006', '阿KEN', '/imgs/icons/6.jpg');

-- RBAC 种子：默认只给种子账号 USER 角色，STAFF / ADMIN 由授权人员按账号 ID 手工绑定。
INSERT INTO `role` (code, name) VALUES
('USER', '普通用户'), ('STAFF', '验票员'), ('ADMIN', '超级管理员');

INSERT INTO permission (code, name) VALUES
('order:buy', '购票及支付'),
('order:read', '查询本人订单'),
('ticket:read', '查询本人电子票'),
('account:use', '普通用户账号功能'),
('social:use', '关注、评论及收藏'),
('review:upload', '上传评论图片'),
('ticket:verify', '核销票券'),
('ticket:verification:read', '查询核销记录'),
('audit:read', '查询操作审计');

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM `role` r JOIN permission p ON
    (r.code = 'USER' AND p.code IN (
        'order:buy', 'order:read', 'ticket:read', 'account:use', 'social:use', 'review:upload'))
    OR (r.code = 'STAFF' AND p.code IN ('ticket:verify', 'ticket:verification:read'))
    OR (r.code = 'ADMIN' AND p.code = 'audit:read');

INSERT INTO user_role (user_id, role_id)
SELECT u.id, r.id FROM tb_user u JOIN `role` r ON r.code = 'USER';

INSERT INTO tb_user_info (user_id, city, introduce, fans, followee, gender, credits, level) VALUES
(1, '上海', '一年看 50 场演出的非职业观众', 4, 0, 0, 1200, 1),
(2, '上海', '音乐剧入坑三年', 0, 1, 1, 600, 1),
(3, '上海', '话剧、舞剧都看', 0, 1, 0, 300, 0),
(4, '苏州', '周末特种兵，专程来沪看演出', 0, 1, 1, 150, 0),
(5, '上海', '音乐节选手', 1, 1, 0, 800, 1),
(6, '杭州', '看展散步爱好者', 0, 0, 1, 100, 0);

-- 小现场的 150 场演出和展览为演示数据。压测场次只在独立测试库按需创建。
INSERT INTO tb_show_type (id, name, icon, sort) VALUES
(1, '演唱会', '/imgs/types/concert.png', 1),
(2, '话剧歌剧', '/imgs/types/drama.png', 2),
(3, '音乐节', '/imgs/types/festival.png', 3),
(4, '展览', '/imgs/types/exhibition.png', 4);

INSERT INTO tb_venue (id, name, type_id, images, city, area, address, x, y, avg_price, sold, comments, score, open_hours) VALUES
(1, '梅赛德斯-奔驰文化中心', 1, '/imgs/venues/1.jpg', '上海', '世博园区', '浦东新区世博大道1200号', 121.487e0, 31.187e0, 62000, 128000, 8600, 48, '10:00-22:00'),
(2, '上海体育场', 1, '/imgs/venues/2.jpg', '上海', '徐家汇', '徐汇区天钥桥路666号', 121.437e0, 31.183e0, 58000, 215000, 12000, 47, '09:00-23:00'),
(3, '上海大剧院', 2, '/imgs/venues/3.jpg', '上海', '人民广场', '黄浦区人民大道300号', 121.473e0, 31.232e0, 38000, 96000, 5200, 49, '10:00-21:30'),
(4, '上海文化广场', 2, '/imgs/venues/4.jpg', '上海', '陕西南路', '黄浦区复兴中路597号', 121.466e0, 31.221e0, 42000, 88000, 6100, 48, '10:00-22:00'),
(5, '上海东方艺术中心', 2, '/imgs/venues/5.jpg', '上海', '浦东花木', '浦东新区丁香路425号', 121.535e0, 31.226e0, 35000, 72000, 4300, 47, '10:00-21:00'),
(6, '森兰绿地', 3, '/imgs/venues/6.jpg', '上海', '外高桥', '浦东新区洲海路森兰绿地', 121.607e0, 31.315e0, 38000, 156000, 9800, 45, '12:00-23:00'),
(7, '世博公园', 3, '/imgs/venues/7.jpg', '上海', '世博园区', '浦东新区世博大道', 121.49e0, 31.186e0, 32000, 132000, 7600, 46, '12:00-22:30'),
(8, '上海博物馆东馆', 4, '/imgs/venues/8.jpg', '上海', '浦东花木', '浦东新区世纪大道1952号', 121.556e0, 31.226e0, 12800, 240000, 15000, 49, '09:00-17:00'),
(9, '西岸美术馆', 4, '/imgs/venues/9.jpg', '上海', '徐汇滨江', '徐汇区龙腾大道2600号', 121.464e0, 31.18e0, 15000, 92000, 4800, 47, '10:00-18:00'),
(12, '上海交响音乐厅', 2, '/imgs/venues/12.jpg', '上海', '复兴中路', '徐汇区复兴中路1380号', 121.457e0, 31.213e0, 46000, 64000, 3900, 48, '10:00-21:30'),
(15, '上海当代艺术博物馆', 4, '/imgs/venues/15.jpg', '上海', '世博园区', '黄浦区苗江路678号', 121.487e0, 31.193e0, 10000, 180000, 9200, 48, '11:00-19:00'),
(16, '余德耀美术馆', 4, '/imgs/venues/16.jpg', '上海', '徐汇滨江', '徐汇区丰谷路35号', 121.464e0, 31.183e0, 12000, 76000, 3600, 47, '10:00-18:00'),
(17, '1862 时尚艺术中心', 2, '/imgs/venues/17.jpg', '上海', '陆家嘴', '浦东新区滨江大道1777号', 121.512e0, 31.244e0, 36000, 54000, 2800, 47, '10:00-21:30'),
(18, '上海国际舞蹈中心', 2, '/imgs/venues/18.jpg', '上海', '虹桥', '长宁区虹桥路1650号', 121.404e0, 31.198e0, 32000, 68000, 3100, 48, '10:00-21:30'),
(19, 'MAO Livehouse 上海', 3, '/imgs/venues/19.jpg', '上海', '静安', '静安区南京西路1801号', 121.475e0, 31.205e0, 22000, 96000, 5400, 45, '18:00-24:00'),
(20, '上海保利大剧院', 2, '/imgs/venues/20.jpg', '上海', '嘉定', '嘉定区白银路159号', 121.287e0, 31.351e0, 30000, 48000, 2200, 46, '10:00-21:30');

SET @cn_now = UTC_TIMESTAMP() + INTERVAL 8 HOUR;
SET @base_day = DATE(@cn_now);

INSERT INTO tb_show (id, venue_id, title, sub_title, description, tags, rules, pay_value, actual_value, type, status, start_time, finish_time) VALUES
(1, 1, '李荣浩「纵横四海」巡回演唱会·上海站', '全场次', '城市巡演的流行专场，旋律从吉他弹唱铺开，后半场由完整乐队接力。', '流行,华语,吉他,现场乐队', '一人一票，凭身份证入场', 48000, 68000, 1, 1, TIMESTAMP(@base_day + INTERVAL 21 DAY, '19:30:00'), TIMESTAMP(@base_day + INTERVAL 21 DAY, '19:30:00') + INTERVAL 2 HOUR),
(2, 2, '五月天「回到那一天」25周年巡回演唱会', '内场', '适合和朋友一起合唱的摇滚现场，内场可以近距离感受鼓点和吉他交织的节奏。', '摇滚,华语,青春,合唱', '一人一票，实名制入场', 68000, 88000, 1, 1, TIMESTAMP(@base_day + INTERVAL 14 DAY, '19:00:00'), TIMESTAMP(@base_day + INTERVAL 14 DAY, '19:00:00') + INTERVAL 3 HOUR),
(3, 3, '莎士比亚经典话剧《哈姆雷特》', '一楼池座', '丹麦王子在父亲离世后追查真相，复仇与犹疑贯穿全剧。演出约三小时，含中场休息。', '话剧,莎士比亚,经典,悲剧', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 28000, 38000, 2, 1, TIMESTAMP(@base_day + INTERVAL 7 DAY, '19:30:00'), TIMESTAMP(@base_day + INTERVAL 7 DAY, '19:30:00') + INTERVAL 3 HOUR),
(4, 4, '百老汇音乐剧《剧院魅影》中文版', '一楼', '巴黎歌剧院的排练与幕后谜团交替展开。中文版演绎以独唱、重唱和舞台机关推动故事。', '音乐剧,中文,戏剧,悬疑', '一人一票，凭票入场', 58000, 88000, 2, 1, TIMESTAMP(@base_day + INTERVAL 9 DAY, '19:15:00'), TIMESTAMP(@base_day + INTERVAL 9 DAY, '19:15:00') + INTERVAL 2 HOUR),
(5, 5, '上海交响乐团 2026 新年音乐会', '池座', '岁末的管弦乐之夜，圆舞曲与节庆序曲交替登场，适合第一次走进交响音乐厅的听众。', '古典,交响乐,新年,圆舞曲', '一人一票，建议正装入场', 88000, 128000, 2, 1, TIMESTAMP(@base_day + INTERVAL 19 DAY, '19:30:00'), TIMESTAMP(@base_day + INTERVAL 19 DAY, '19:30:00') + INTERVAL 2 HOUR),
(6, 6, '2026 上海草莓音乐节 单日票', '单日票', '从午后到夜晚的户外音乐节，独立摇滚、民谣和电子音乐轮番登场，适合结伴观看。', '户外,音乐节,独立摇滚,民谣', '禁止携带瓶装水及自拍杆；儿童需购买全票', 38000, 48000, 3, 1, TIMESTAMP(@base_day + INTERVAL 8 DAY, '13:00:00'), TIMESTAMP(@base_day + INTERVAL 8 DAY, '13:00:00') + INTERVAL 8 HOUR),
(7, 7, '简单生活节·城市限定', '单日票', '在公园草地上聆听民谣和独立流行，从轻柔的午后弹唱听到夜间乐队演出。', '户外,音乐节,独立流行,轻松', '实名制购票，刷身份证入场', 32000, 42000, 3, 1, TIMESTAMP(@base_day + INTERVAL 1 DAY, '15:00:00'), TIMESTAMP(@base_day + INTERVAL 1 DAY, '15:00:00') + INTERVAL 6 HOUR),
(8, 8, '古埃及文明大展·上海', '全展期通票', '循着尼罗河流域的日常器物、文字和信仰了解古埃及文明，适合留出两到三小时慢慢参观。', '历史,博物馆,古埃及,亲子', '一人一票，展馆内禁止饮食', 12800, 16800, 4, 1, TIMESTAMP(@base_day + INTERVAL 3 DAY, '10:00:00'), TIMESTAMP(@base_day + INTERVAL 3 DAY, '10:00:00') + INTERVAL 7 HOUR),
(13, 15, '上海当代艺术双年展', '全展期通票', '在工业建筑改造的展厅里看影像、绘画与大型装置，沿不同艺术家的视角探索城市生活。', '当代艺术,双年展,影像,装置', '一人一票，展馆内禁止饮食', 10000, 12000, 4, 1, TIMESTAMP(@base_day + INTERVAL 6 DAY, '11:00:00'), TIMESTAMP(@base_day + INTERVAL 6 DAY, '11:00:00') + INTERVAL 7 HOUR),
(14, 16, '装置艺术特展「流动的边界」', '全展期通票', '光线、镜面和半透明材料构成可穿行的空间。移动观看时，作品的轮廓和倒影也随之变化。', '装置艺术,光影,空间,沉浸式', '一人一票，部分展区禁止拍照', 12000, 15000, 4, 1, TIMESTAMP(@base_day + INTERVAL 12 DAY, '10:00:00'), TIMESTAMP(@base_day + INTERVAL 12 DAY, '10:00:00') + INTERVAL 7 HOUR),
(15, 17, '沉浸式话剧《不眠之夜》', '沉浸式体验', '观众佩戴面具，在不同房间之间自由选择跟随的人物，从舞蹈与场景细节中拼出故事。', '沉浸式,戏剧,悬疑,舞蹈', '演出中需佩戴面具，禁止摄影', 52000, 68000, 2, 1, TIMESTAMP(@base_day + INTERVAL 8 DAY, '19:30:00'), TIMESTAMP(@base_day + INTERVAL 8 DAY, '19:30:00') + INTERVAL 2 HOUR),
(16, 18, '古典芭蕾舞剧《天鹅湖》', '一楼', '柴科夫斯基的旋律串起湖畔与宫廷两重场景，群舞与双人舞展现古典芭蕾的线条和节奏。', '芭蕾,古典,舞剧,柴科夫斯基', '1.2 米以下儿童谢绝入场', 42000, 58000, 2, 1, TIMESTAMP(@base_day + INTERVAL 15 DAY, '19:15:00'), TIMESTAMP(@base_day + INTERVAL 15 DAY, '19:15:00') + INTERVAL 2 HOUR),
(17, 19, '独立乐队联合专场', '站席', '小型现场的独立乐队联合专场，站席靠近舞台，能听清吉他、贝斯和鼓之间的呼应。', '独立乐队,摇滚,站席,Livehouse', '全场站席，禁止携带外饮', 22000, 28000, 3, 1, TIMESTAMP(@base_day + INTERVAL 7 DAY, '20:30:00'), TIMESTAMP(@base_day + INTERVAL 7 DAY, '20:30:00') + INTERVAL 2 HOUR),
(18, 20, '交响音乐会《四季》', '池座', '以四季更替为线索，从春天的轻快节奏到冬日的急促弦乐，在管弦乐的层次里听见自然。', '古典,交响乐,弦乐,自然', '一人一票，建议正装入场', 38000, 48000, 2, 1, TIMESTAMP(@base_day + INTERVAL 13 DAY, '19:30:00'), TIMESTAMP(@base_day + INTERVAL 13 DAY, '19:30:00') + INTERVAL 2 HOUR),
(19, 1, '林俊杰 JJ20 世界巡回演唱会·上海站', '内场', '华语流行巡演，抒情慢歌与节奏蓝调穿插编排，钢琴段落让人声与和声更清晰。', '华语,流行,钢琴,节奏蓝调', '一人一票，实名制入场', 88000, 128000, 1, 1, TIMESTAMP(@base_day + INTERVAL 22 DAY, '19:30:00'), TIMESTAMP(@base_day + INTERVAL 22 DAY, '19:30:00') + INTERVAL 2 HOUR),
(20, 2, '陈奕迅 FEAR AND DREAMS 巡回演唱会', '内场', '粤语与国语作品交替登场，以乐队编曲、舞台调度和影像串联一场关于梦境的演出。', '粤语,华语,流行,现场乐队', '一人一票，实名制入场', 98000, 138000, 1, 1, TIMESTAMP(@base_day + INTERVAL 20 DAY, '19:00:00'), TIMESTAMP(@base_day + INTERVAL 20 DAY, '19:00:00') + INTERVAL 3 HOUR),
(21, 3, '话剧《雷雨》80 周年纪念版', '池座', '雷雨将至，两个家庭的往事在一日之内逐渐揭开。适合想看中文经典和群像表演的观众。', '话剧,曹禺,中文,家庭悲剧', '1.2 米以下儿童谢绝入场', 28000, 38000, 2, 1, TIMESTAMP(@base_day + INTERVAL 15 DAY, '14:00:00'), TIMESTAMP(@base_day + INTERVAL 15 DAY, '14:00:00') + INTERVAL 3 HOUR),
(22, 4, '音乐剧《猫》中文版', '一楼', '一群性格各异的猫在月夜聚会，轮流唱出自己的故事。中文版以群舞、独唱与合唱塑造角色。', '音乐剧,中文,群舞,经典', '一人一票', 58000, 88000, 2, 1, TIMESTAMP(@base_day + INTERVAL 16 DAY, '19:15:00'), TIMESTAMP(@base_day + INTERVAL 16 DAY, '19:15:00') + INTERVAL 2 HOUR);

-- 8 号已停售，19 号明日开售，22 号售罄。其他场次沿用原库存。
INSERT INTO tb_show_stock (show_id, stock, begin_time, end_time)
SELECT id, CASE id
           WHEN 1 THEN 100
           WHEN 2 THEN 100
           WHEN 3 THEN 200
           WHEN 4 THEN 300
           WHEN 5 THEN 400
           WHEN 6 THEN 500
           WHEN 7 THEN 300
           WHEN 8 THEN 800
           WHEN 13 THEN 1000
           WHEN 14 THEN 600
           WHEN 15 THEN 120
           WHEN 16 THEN 200
           WHEN 17 THEN 150
           WHEN 18 THEN 300
           WHEN 19 THEN 80
           WHEN 20 THEN 60
           WHEN 21 THEN 180
           WHEN 22 THEN 0
       END,
       IF(id = 19, TIMESTAMP(@base_day + INTERVAL 1 DAY, '10:00:00'), @cn_now - INTERVAL 1 DAY),
       CASE WHEN id = 8 THEN @cn_now - INTERVAL 1 HOUR
            WHEN id = 1 THEN TIMESTAMP(@base_day + INTERVAL 19 DAY, '23:59:59')
            ELSE start_time END
FROM tb_show;

INSERT INTO refund_policy (id, show_id, refund_enabled, deadline_hours, special_rules) VALUES
(1, 1, 0, NULL, NULL),
(2, 2, 0, NULL, '因住院无法到场可凭证明申请复核'),
(3, 3, 1, 2, '因突发疾病无法到场可申请复核'),
(4, 4, 0, NULL, NULL),
(5, 5, 1, 1, NULL),
(6, 6, 1, 24, NULL),
(7, 7, 1, 24, NULL),
(8, 8, 1, 0, NULL),
(9, 13, 1, 0, NULL),
(10, 14, 1, 0, NULL),
(11, 15, 1, 2, NULL),
(12, 16, 1, 2, NULL),
(13, 17, 1, 2, NULL),
(14, 18, 1, 2, NULL),
(15, 19, 1, 2, NULL),
(16, 20, 1, 2, NULL),
(17, 21, 1, 2, NULL),
(18, 22, 0, NULL, NULL);

INSERT INTO refund_tier (policy_id, before_hours, refund_percent) VALUES
(3, 72, 100.00),
(3, 24, 80.00),
(3, 2, 50.00),
(5, 1, 80.00),
(6, 72, 100.00),
(6, 24, 75.00),
(7, 24, 100.00),
(8, 0, 100.00),
(9, 0, 100.00),
(10, 0, 100.00),
(11, 48, 100.00),
(11, 2, 80.00),
(12, 2, 100.00),
(13, 2, 100.00),
(14, 24, 100.00),
(14, 2, 80.00),
(15, 2, 100.00),
(16, 2, 100.00),
(17, 72, 100.00),
(17, 24, 80.00),
(17, 2, 50.00);


-- =====================================================
-- 追加演示数据：多城市与扩充场次，演出总数 150 场
-- =====================================================
INSERT IGNORE INTO tb_venue
    (id, name, type_id, images, city, area, address, x, y, avg_price, sold, comments, score, open_hours)
VALUES
    (21, '国家体育场（鸟巢）', 1, '/imgs/venues/21.jpg', '北京', '朝阳区', '北京市朝阳区国家体育场南路1号', NULL, NULL, 68000, 128000, 8600, 48, '09:00-18:00'),
    (22, '深圳湾体育中心',     1, '/imgs/venues/22.jpg', '深圳', '南山区', '深圳市南山区滨海大道3001号', NULL, NULL, 52000, 96000, 5400, 47, '10:00-22:00'),
    (23, '广州大剧院',         2, '/imgs/venues/23.jpg', '广州', '天河区', '广州市天河区珠江西路1号', NULL, NULL, 38000, 72000, 4100, 48, '10:00-21:30'),
    (24, '苏州文化艺术中心',   2, '/imgs/venues/24.jpg', '苏州', '工业园区', '苏州市工业园区观枫街1号', NULL, NULL, 26000, 58000, 3200, 46, '09:30-21:30'),
    (25, '南京保利大剧院',     2, '/imgs/venues/25.jpg', '南京', '建邺区', '南京市建邺区邺城路6号', NULL, NULL, 32000, 66000, 3800, 47, '10:00-21:00');

INSERT IGNORE INTO tb_show
    (id, venue_id, title, sub_title, description, tags, rules, pay_value, actual_value, type, status, start_time, finish_time)
VALUES
    (2001, 21, '华语金曲盛典·北京站', '国家体育场冬季巡演',
     '集结华语流行金曲与现场乐队，在鸟巢呈现一场跨越年代的合唱之夜。', '流行,金曲,现场乐队',
     '一人一票，凭身份证入场', 68000, 88000, 1, 1, '2027-01-09 19:30:00', '2027-01-09 22:00:00'),
    (2002, 22, '深圳湾·城市音乐现场', '海风与电子的周末',
     '深圳湾畔的户外音乐现场，集合独立乐队与电子音乐人。', '独立,电子,户外',
     '一人一票，实名制入场', 38000, 48000, 1, 1, '2027-01-16 20:00:00', '2027-01-16 22:00:00'),
    (2003, 23, '话剧《雷雨》广州站', '曹禺经典作品',
     '以当代舞台语言重述曹禺经典，呈现周鲁两家跨越三十年的纠葛。', '话剧,经典,家族',
     '1.2 米以下儿童谢绝入场；演出中禁止摄影', 28000, 38000, 2, 1, '2027-01-23 19:30:00', '2027-01-23 22:00:00'),
    (2004, 24, '昆曲《牡丹亭》精选·苏州站', '游园惊梦',
     '在昆曲故乡演绎《牡丹亭》经典折子，水磨腔与园林意境相映。', '昆曲,传统,戏曲',
     '一人一票，凭票入场；演出中请保持安静', 18000, 22000, 2, 1, '2027-01-30 19:30:00', '2027-01-30 21:30:00'),
    (2005, 25, '音乐剧《猫》中文版·南京站', 'Memory 经典重现',
     '韦伯经典音乐剧中文版巡演，杰里科猫族的狂欢之夜。', '音乐剧,经典,家庭',
     '一人一票，建议正装入场', 32000, 42000, 2, 1, '2027-02-06 19:30:00', '2027-02-06 22:00:00');

INSERT IGNORE INTO tb_show_stock (show_id, stock, begin_time, end_time)
VALUES
    (2001, 800, NOW() - INTERVAL 1 DAY, '2027-01-09 19:30:00'),
    (2002, 600, NOW() - INTERVAL 1 DAY, '2027-01-16 20:00:00'),
    (2003, 400, NOW() - INTERVAL 1 DAY, '2027-01-23 19:30:00'),
    (2004, 300, NOW() - INTERVAL 1 DAY, '2027-01-30 19:30:00'),
    (2005, 450, NOW() - INTERVAL 1 DAY, '2027-02-06 19:30:00');

INSERT IGNORE INTO refund_policy (id, show_id, refund_enabled, deadline_hours, special_rules)
VALUES
    (201, 2001, 1, 2, NULL),
    (202, 2002, 1, 2, NULL),
    (203, 2003, 1, 2, NULL),
    (204, 2004, 1, 2, NULL),
    (205, 2005, 1, 2, NULL);

INSERT IGNORE INTO refund_tier (policy_id, before_hours, refund_percent)
VALUES
    (201, 72, 100.00), (201, 24, 80.00), (201, 2, 50.00),
    (202, 72, 100.00), (202, 24, 80.00), (202, 2, 50.00),
    (203, 72, 100.00), (203, 24, 80.00), (203, 2, 50.00),
    (204, 72, 100.00), (204, 24, 80.00), (204, 2, 50.00),
    (205, 72, 100.00), (205, 24, 80.00), (205, 2, 50.00);

-- 26-28 号场馆
INSERT IGNORE INTO tb_venue
    (id, name, type_id, images, city, area, address, x, y, avg_price, sold, comments, score, open_hours)
VALUES
    (26, '成都城市音乐厅', 2, '/imgs/venues/26.jpg', '成都', '武侯区', '成都市武侯区一环路南一段24号', NULL, NULL, 30000, 52000, 2800, 47, '09:30-21:30'),
    (27, '杭州大剧院',     2, '/imgs/venues/27.jpg', '杭州', '上城区', '杭州市上城区之江路916号',     NULL, NULL, 32000, 60000, 3100, 48, '10:00-21:30'),
    (28, '武汉琴台大剧院', 2, '/imgs/venues/28.jpg', '武汉', '汉阳区', '武汉市汉阳区知音大道7号',     NULL, NULL, 30000, 56000, 2900, 47, '10:00-21:00');

-- 21-25 的第二场 + 26-28 的首场
INSERT IGNORE INTO tb_show
    (id, venue_id, title, sub_title, description, tags, rules, pay_value, actual_value, type, status, start_time, finish_time)
VALUES
    (2006, 21, '摇滚新春音乐节·北京站', '鸟巢冬季摇滚夜',
     '集结多支摇滚乐队与现场嘉宾，在鸟巢呈现一场热力十足的冬季音乐节。', '摇滚,音乐节,现场',
     '一人一票，实名制入场', 58000, 78000, 3, 1, '2027-02-13 19:30:00', '2027-02-13 22:30:00'),
    (2007, 22, '湾区电子音乐节', '海风与电子的周末',
     '深圳湾畔的户外电子音乐现场，集合电子音乐人与视觉团队。', '电子,音乐节,户外',
     '一人一票，户外场地请注意天气', 42000, 52000, 3, 1, '2027-02-20 20:00:00', '2027-02-20 23:00:00'),
    (2008, 23, '舞剧《只此青绿》·广州站', '千里江山图',
     '以舞蹈重现《千里江山图》的东方美学，在广州大剧院上演。', '舞剧,国风,经典',
     '1.2 米以下儿童谢绝入场；演出中禁止摄影', 38000, 48000, 2, 1, '2027-02-27 19:30:00', '2027-02-27 21:30:00'),
    (2009, 24, '评弹专场《姑苏韵》', '吴侬软语里的江南',
     '苏州评弹经典曲目专场，以水磨腔调讲述江南故事。', '评弹,传统,曲艺',
     '一人一票，演出中请保持安静', 16000, 20000, 2, 1, '2027-03-06 19:30:00', '2027-03-06 21:00:00'),
    (2010, 25, '交响音乐会《金陵之春》', '春之声·南京',
     '南京保利大剧院春季交响音乐会，演绎经典与现代曲目。', '交响,音乐会,经典',
     '一人一票，建议正装入场', 26000, 34000, 2, 1, '2027-03-13 19:30:00', '2027-03-13 21:30:00'),
    (2011, 26, '交响音乐会《蓉城之夜》', '成都城市音乐厅开幕季',
     '成都城市音乐厅交响乐团演出，呈现一场兼具古典与当代的交响之夜。', '交响,音乐会',
     '一人一票，演出中请保持安静', 28000, 36000, 2, 1, '2027-03-20 19:30:00', '2027-03-20 21:30:00'),
    (2012, 27, '越剧《梁山伯与祝英台》', '江南经典爱情故事',
     '浙江越剧名家联袂出演，在杭州大剧院重现梁祝经典。', '越剧,传统,爱情',
     '一人一票，凭票入场', 22000, 28000, 2, 1, '2027-03-27 19:30:00', '2027-03-27 21:30:00'),
    (2013, 28, '音乐剧《剧院魅影》中文版', '经典音乐剧巡演',
     '韦伯经典音乐剧中文版巡演武汉站，呈现巴黎歌剧院的传奇故事。', '音乐剧,经典,爱情',
     '一人一票，建议正装入场', 36000, 46000, 2, 1, '2027-04-03 19:30:00', '2027-04-03 22:00:00');

INSERT IGNORE INTO tb_show_stock (show_id, stock, begin_time, end_time)
VALUES
    (2006, 700, NOW() - INTERVAL 1 DAY, '2027-02-13 19:30:00'),
    (2007, 550, NOW() - INTERVAL 1 DAY, '2027-02-20 20:00:00'),
    (2008, 350, NOW() - INTERVAL 1 DAY, '2027-02-27 19:30:00'),
    (2009, 260, NOW() - INTERVAL 1 DAY, '2027-03-06 19:30:00'),
    (2010, 400, NOW() - INTERVAL 1 DAY, '2027-03-13 19:30:00'),
    (2011, 500, NOW() - INTERVAL 1 DAY, '2027-03-20 19:30:00'),
    (2012, 420, NOW() - INTERVAL 1 DAY, '2027-03-27 19:30:00'),
    (2013, 480, NOW() - INTERVAL 1 DAY, '2027-04-03 19:30:00');

INSERT IGNORE INTO refund_policy (id, show_id, refund_enabled, deadline_hours, special_rules)
VALUES
    (206, 2006, 1, 2, NULL),
    (207, 2007, 1, 2, NULL),
    (208, 2008, 1, 2, NULL),
    (209, 2009, 1, 2, NULL),
    (210, 2010, 1, 2, NULL),
    (211, 2011, 1, 2, NULL),
    (212, 2012, 1, 2, NULL),
    (213, 2013, 1, 2, NULL);

-- 显式主键，保证重复执行时不会重复插入档位。
INSERT IGNORE INTO refund_tier (id, policy_id, before_hours, refund_percent)
VALUES
    (1001, 206, 72, 100.00), (1002, 206, 24, 80.00), (1003, 206, 2, 50.00),
    (1004, 207, 72, 100.00), (1005, 207, 24, 80.00), (1006, 207, 2, 50.00),
    (1007, 208, 72, 100.00), (1008, 208, 24, 80.00), (1009, 208, 2, 50.00),
    (1010, 209, 72, 100.00), (1011, 209, 24, 80.00), (1012, 209, 2, 50.00),
    (1013, 210, 72, 100.00), (1014, 210, 24, 80.00), (1015, 210, 2, 50.00),
    (1016, 211, 72, 100.00), (1017, 211, 24, 80.00), (1018, 211, 2, 50.00),
    (1019, 212, 72, 100.00), (1020, 212, 24, 80.00), (1021, 212, 2, 50.00),
    (1022, 213, 72, 100.00), (1023, 213, 24, 80.00), (1024, 213, 2, 50.00);

-- 9 号西岸美术馆（展览）与 12 号上海交响音乐厅（音乐会）各补 1 场
INSERT IGNORE INTO tb_show
    (id, venue_id, title, sub_title, description, tags, rules, pay_value, actual_value, type, status, start_time, finish_time)
VALUES
    (2014, 9, '「肖像的映象」蓬皮杜典藏展', '西岸美术馆 × 蓬皮杜中心',
     '西岸美术馆与蓬皮杜中心合作呈现的当代艺术典藏展，围绕肖像、影像与身份展开。', '当代艺术,蓬皮杜,展览',
     '一人一票，凭票入场；展厅内请勿触摸展品', 12000, 16000, 4, 1, '2027-03-01 10:00:00', '2027-05-31 18:00:00'),
    (2015, 12, '上海交响乐团音乐季·开幕音乐会', '经典交响之夜',
     '上海交响乐团新乐季开幕音乐会，演绎德沃夏克与勃拉姆斯经典作品。', '交响,音乐会,经典',
     '一人一票，演出中请保持安静；1.2 米以下儿童谢绝入场', 38000, 48000, 2, 1, '2027-03-05 19:30:00', '2027-03-05 21:30:00');

INSERT IGNORE INTO tb_show_stock (show_id, stock, begin_time, end_time)
VALUES
    (2014, 1200, NOW() - INTERVAL 1 DAY, '2027-03-01 10:00:00'),
    (2015, 600, NOW() - INTERVAL 1 DAY, '2027-03-05 19:30:00');

INSERT IGNORE INTO refund_policy (id, show_id, refund_enabled, deadline_hours, special_rules)
VALUES
    (214, 2014, 1, 2, NULL),
    (215, 2015, 1, 2, NULL);

INSERT IGNORE INTO refund_tier (id, policy_id, before_hours, refund_percent)
VALUES
    (1025, 214, 72, 100.00), (1026, 214, 24, 80.00), (1027, 214, 2, 50.00),
    (1028, 215, 72, 100.00), (1029, 215, 24, 80.00), (1030, 215, 2, 50.00);

INSERT IGNORE INTO tb_show
    (id, venue_id, title, sub_title, description, tags, rules, pay_value, actual_value, type, status, start_time, finish_time)
VALUES
    (2016, 1, '林俊杰 JJ20 世界巡回演唱会·上海站', 'JJ20 上海返场',
     '以经典曲目与全新舞台设计串联二十年音乐旅程，现场乐队与弦乐编制同台。', '流行,巡演,现场',
     '一人一票，实名制入场；演出中禁止摄影摄像', 88000, 108000, 1, 1, '2027-04-10 19:30:00', '2027-04-10 22:00:00'),
    (2017, 2, '五月天「诺亚方舟」返场·上海站', '诺亚方舟再启航',
     '五月天携经典曲目返场，体育场级别的合唱与灯光舞台。', '摇滚,流行,体育场',
     '一人一票，凭身份证入场；禁止携带荧光棒以外的发光物', 68000, 88000, 1, 1, '2027-04-17 19:00:00', '2027-04-17 22:00:00'),
    (2018, 3, '话剧《茶馆》纪念版', '老舍经典作品',
     '以三幕结构呈现裕泰茶馆半个世纪的兴衰，纪念版舞台还原京味市井。', '话剧,经典,京味',
     '1.2 米以下儿童谢绝入场；演出中禁止摄影', 28000, 38000, 2, 1, '2027-04-24 19:30:00', '2027-04-24 22:00:00'),
    (2019, 4, '音乐剧《悲惨世界》中文版', 'Les Misérables 中文版',
     '雨果名著改编音乐剧中文版巡演，完整乐队现场伴奏。', '音乐剧,经典,巡演',
     '一人一票，建议正装入场；演出中禁止摄影摄像', 38000, 48000, 2, 1, '2027-05-01 19:30:00', '2027-05-01 22:30:00'),
    (2020, 5, '维也纳爱乐乐团上海音乐会', '德奥经典之夜',
     '维也纳爱乐乐团演绎贝多芬与勃拉姆斯作品，指挥家执棒。', '交响乐,古典,音乐会',
     '1.2 米以下儿童谢绝入场；乐章间请勿鼓掌', 58000, 68000, 2, 1, '2027-05-08 19:30:00', '2027-05-08 21:30:00'),
    (2021, 19, '城市独立音乐夜', '独立乐队联合专场',
     '四支独立乐队轮番登台，呈现城市夜晚的另一种声音。', '独立,乐队,现场',
     '一人一票；演出中禁止使用闪光灯', 18000, 22000, 3, 1, '2027-05-15 20:00:00', '2027-05-15 23:00:00'),
    (2022, 8, '青铜文明特展', '商周青铜器专题',
     '汇集商周时期青铜礼器与铭文拓片，呈现早期中国的礼制与工艺。', '展览,青铜,历史',
     '一人一票；展厅内禁止触摸展品', 12000, 15000, 4, 1, '2027-05-20 10:00:00', '2027-08-20 18:00:00'),
    (2023, 21, '周杰伦「嘉年华」北京站', '嘉年华世界巡演',
     '周杰伦携经典曲目与全新舞美登陆鸟巢，呈现体育场级音乐嘉年华。', '流行,巡演,体育场',
     '一人一票，实名制入场；禁止携带专业摄影设备', 78000, 98000, 1, 1, '2027-05-29 19:30:00', '2027-05-29 22:30:00'),
    (2024, 22, '深圳湾夏日音乐节', '海风与电子的周末',
     '深圳湾畔的户外音乐节，集合独立乐队、电子音乐人与市集。', '音乐节,电子,户外',
     '一人一票，实名制入场；请勿携带瓶装饮料', 32000, 42000, 3, 1, '2027-06-05 16:00:00', '2027-06-05 22:00:00'),
    (2025, 23, '舞剧《永不消逝的电波》广州站', '红色经典舞剧',
     '以舞蹈语言重述隐蔽战线故事，舞台影像与灯光交织。', '舞剧,经典,巡演',
     '1.2 米以下儿童谢绝入场；演出中禁止摄影', 38000, 48000, 2, 1, '2027-06-12 19:30:00', '2027-06-12 21:30:00'),
    (2026, 24, '昆曲《长生殿》', '水磨腔里的帝妃爱情',
     '昆曲经典剧目《长生殿》全本呈现，园林式舞台与笛箫伴奏。', '昆曲,传统,戏曲',
     '一人一票，凭票入场；演出中请保持安静', 18000, 22000, 2, 1, '2027-06-19 19:30:00', '2027-06-19 21:30:00'),
    (2027, 25, '话剧《蒋公的面子》', '校园题材喜剧',
     '以一场饭局折射知识分子处境，台词密集、节奏轻快。', '话剧,喜剧,人文',
     '1.2 米以下儿童谢绝入场；演出中禁止录音', 22000, 28000, 2, 1, '2027-06-26 19:30:00', '2027-06-26 21:30:00'),
    (2028, 26, '成都交响乐团夏季音乐会', '蓉城夏日交响',
     '成都交响乐团演绎中国作品与西方经典，夏日音乐季开幕。', '交响乐,音乐会,城市',
     '1.2 米以下儿童谢绝入场；乐章间请勿鼓掌', 26000, 32000, 2, 1, '2027-07-03 19:30:00', '2027-07-03 21:30:00'),
    (2029, 27, '越剧《红楼梦》', '江南婉约经典',
     '越剧经典《红楼梦》精选折子，宝黛爱情在江南唱腔中展开。', '越剧,传统,戏曲',
     '一人一票，凭票入场；演出中请保持安静', 20000, 26000, 2, 1, '2027-07-10 19:30:00', '2027-07-10 21:30:00'),
    (2030, 28, '音乐剧《赵氏孤儿》', '东方悲剧新编',
     '以音乐剧形式重述赵氏孤儿故事，现场乐队与合唱团同台。', '音乐剧,经典,巡演',
     '一人一票，建议正装入场；演出中禁止摄影', 32000, 42000, 2, 1, '2027-07-17 19:30:00', '2027-07-17 22:00:00'),
    (2031, 6, '森兰草坪音乐节', '城市草坪上的夏天',
     '草坪、市集与独立音乐，适合全家参与的户外音乐日。', '音乐节,户外,亲子',
     '一人一票；请勿携带宠物入场', 26000, 32000, 3, 1, '2027-07-24 15:00:00', '2027-07-24 22:00:00'),
    (2032, 7, '世博夏日电子音乐节', '电子音乐与城市夜空',
     '国内外电子音乐人轮番登台，世博公园夜间舞台。', '电子,音乐节,户外',
     '一人一票；请勿携带瓶装饮料', 30000, 38000, 3, 1, '2027-07-31 16:00:00', '2027-07-31 23:00:00'),
    (2033, 9, '印象派大师真迹展', '光与色的革命',
     '汇集印象派代表画家真迹，呈现十九世纪绘画的光色实验。', '展览,印象派,艺术',
     '一人一票；展厅内禁止触摸展品', 15000, 18000, 4, 1, '2027-08-07 10:00:00', '2027-10-31 18:00:00'),
    (2034, 12, '贝多芬交响曲全集·第一场', '乐圣九部交响曲',
     '上海交响乐团开启贝多芬交响曲全集系列，首场演绎第三与第五。', '交响乐,古典,系列',
     '1.2 米以下儿童谢绝入场；乐章间请勿鼓掌', 28000, 36000, 2, 1, '2027-08-14 19:30:00', '2027-08-14 21:30:00'),
    (2035, 15, '当代雕塑双年展', '材料与空间',
     '国内外艺术家大型雕塑与装置作品，探索材料与空间的关系。', '展览,雕塑,当代',
     '一人一票；展厅内禁止触摸展品', 10000, 12000, 4, 1, '2027-08-21 10:00:00', '2027-11-30 18:00:00'),
    (2036, 16, '新媒体艺术展「光与影」', '沉浸式光影空间',
     '以投影、声音与交互装置构建沉浸式光影空间。', '展览,新媒体,沉浸',
     '一人一票；展厅内请勿使用闪光灯', 13000, 16000, 4, 1, '2027-08-28 10:00:00', '2027-11-15 18:00:00'),
    (2037, 17, '沉浸式话剧《不眠之夜》', '空间叙事体验',
     '观众在多层空间中自由行走，跟随演员完成一场不眠之夜。', '话剧,沉浸,实验',
     '一人一票；演出中请勿交谈或触碰演员', 48000, 58000, 2, 1, '2027-09-04 19:30:00', '2027-09-04 22:00:00'),
    (2038, 18, '芭蕾舞剧《天鹅湖》', '古典芭蕾经典',
     '柴可夫斯基经典芭蕾舞剧，白天鹅与黑天鹅同台呈现。', '芭蕾,古典,舞蹈',
     '1.2 米以下儿童谢绝入场；演出中禁止摄影', 38000, 48000, 2, 1, '2027-09-11 19:30:00', '2027-09-11 21:30:00'),
    (2039, 20, '话剧《暗恋桃花源》', '赖声川经典',
     '两个剧组在同一舞台排练，悲喜交错之间呈现时代记忆。', '话剧,经典,喜剧',
     '1.2 米以下儿童谢绝入场；演出中禁止录音', 26000, 32000, 2, 1, '2027-09-18 19:30:00', '2027-09-18 21:30:00'),
    (2040, 21, '北京秋季音乐节', '秋日户外舞台',
     '北京秋日户外音乐节，独立乐队与民谣歌手轮番登台。', '音乐节,民谣,户外',
     '一人一票；请勿携带瓶装饮料', 48000, 58000, 1, 1, '2027-09-25 19:00:00', '2027-09-25 22:30:00'),
    (2041, 22, '深圳湾群星演唱会', '湾区之夜',
     '多位华语歌手同台，深圳湾夜空下的群星演唱会。', '流行,拼盘,体育场',
     '一人一票，实名制入场；禁止携带专业摄影设备', 58000, 72000, 1, 1, '2027-10-02 19:30:00', '2027-10-02 22:00:00'),
    (2042, 23, '广州交响乐团开幕音乐会', '新乐季开幕',
     '广州交响乐团新乐季开幕，演绎德沃夏克与柴可夫斯基作品。', '交响乐,古典,开幕',
     '1.2 米以下儿童谢绝入场；乐章间请勿鼓掌', 28000, 36000, 2, 1, '2027-10-09 19:30:00', '2027-10-09 21:30:00');

INSERT IGNORE INTO tb_show_stock (show_id, stock, begin_time, end_time) VALUES
    (2016, 1200, NOW() - INTERVAL 1 DAY, '2027-04-10 19:30:00'),
    (2017, 2000, NOW() - INTERVAL 1 DAY, '2027-04-17 19:00:00'),
    (2018, 400,  NOW() - INTERVAL 1 DAY, '2027-04-24 19:30:00'),
    (2019, 500,  NOW() - INTERVAL 1 DAY, '2027-05-01 19:30:00'),
    (2020, 300,  NOW() - INTERVAL 1 DAY, '2027-05-08 19:30:00'),
    (2021, 200,  NOW() - INTERVAL 1 DAY, '2027-05-15 20:00:00'),
    (2022, 800,  NOW() - INTERVAL 1 DAY, '2027-05-20 10:00:00'),
    (2023, 3000, NOW() - INTERVAL 1 DAY, '2027-05-29 19:30:00'),
    (2024, 1500, NOW() - INTERVAL 1 DAY, '2027-06-05 16:00:00'),
    (2025, 400,  NOW() - INTERVAL 1 DAY, '2027-06-12 19:30:00'),
    (2026, 300,  NOW() - INTERVAL 1 DAY, '2027-06-19 19:30:00'),
    (2027, 350,  NOW() - INTERVAL 1 DAY, '2027-06-26 19:30:00'),
    (2028, 400,  NOW() - INTERVAL 1 DAY, '2027-07-03 19:30:00'),
    (2029, 350,  NOW() - INTERVAL 1 DAY, '2027-07-10 19:30:00'),
    (2030, 400,  NOW() - INTERVAL 1 DAY, '2027-07-17 19:30:00'),
    (2031, 1000, NOW() - INTERVAL 1 DAY, '2027-07-24 15:00:00'),
    (2032, 1200, NOW() - INTERVAL 1 DAY, '2027-07-31 16:00:00'),
    (2033, 900,  NOW() - INTERVAL 1 DAY, '2027-08-07 10:00:00'),
    (2034, 300,  NOW() - INTERVAL 1 DAY, '2027-08-14 19:30:00'),
    (2035, 700,  NOW() - INTERVAL 1 DAY, '2027-08-21 10:00:00'),
    (2036, 600,  NOW() - INTERVAL 1 DAY, '2027-08-28 10:00:00'),
    (2037, 250,  NOW() - INTERVAL 1 DAY, '2027-09-04 19:30:00'),
    (2038, 300,  NOW() - INTERVAL 1 DAY, '2027-09-11 19:30:00'),
    (2039, 400,  NOW() - INTERVAL 1 DAY, '2027-09-18 19:30:00'),
    (2040, 2500, NOW() - INTERVAL 1 DAY, '2027-09-25 19:00:00'),
    (2041, 1800, NOW() - INTERVAL 1 DAY, '2027-10-02 19:30:00'),
    (2042, 350,  NOW() - INTERVAL 1 DAY, '2027-10-09 19:30:00');

-- 15 场带特殊退款条款（住院 / 突发疾病 / 出差），12 场为普通规则
INSERT IGNORE INTO refund_policy (id, show_id, refund_enabled, deadline_hours, special_rules) VALUES
    (301, 2016, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (302, 2017, 1, 2, NULL),
    (303, 2018, 1, 2, '因突发疾病无法到场可凭急诊证明申请复核'),
    (304, 2019, 1, 2, NULL),
    (305, 2020, 1, 2, NULL),
    (306, 2021, 1, 2, NULL),
    (307, 2022, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (308, 2023, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (309, 2024, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (310, 2025, 1, 2, NULL),
    (311, 2026, 1, 2, '因出差无法到场可凭行程证明申请复核'),
    (312, 2027, 1, 2, NULL),
    (313, 2028, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (314, 2029, 1, 2, NULL),
    (315, 2030, 1, 2, '因突发疾病无法到场可凭急诊证明申请复核'),
    (316, 2031, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (317, 2032, 1, 2, NULL),
    (318, 2033, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (319, 2034, 1, 2, NULL),
    (320, 2035, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (321, 2036, 1, 2, NULL),
    (322, 2037, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (323, 2038, 1, 2, NULL),
    (324, 2039, 1, 2, '因突发疾病无法到场可凭急诊证明申请复核'),
    (325, 2040, 1, 2, NULL),
    (326, 2041, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (327, 2042, 1, 2, '因出差无法到场可凭行程证明申请复核');

-- 显式主键，重复执行不会重复插入档位
INSERT IGNORE INTO refund_tier (id, policy_id, before_hours, refund_percent) VALUES
    (5001,301,72,100.00),(5002,301,24,80.00),(5003,301,2,50.00),
    (5004,302,72,100.00),(5005,302,24,80.00),(5006,302,2,50.00),
    (5007,303,72,100.00),(5008,303,24,80.00),(5009,303,2,50.00),
    (5010,304,72,100.00),(5011,304,24,80.00),(5012,304,2,50.00),
    (5013,305,72,100.00),(5014,305,24,80.00),(5015,305,2,50.00),
    (5016,306,72,100.00),(5017,306,24,80.00),(5018,306,2,50.00),
    (5019,307,72,100.00),(5020,307,24,80.00),(5021,307,2,50.00),
    (5022,308,72,100.00),(5023,308,24,80.00),(5024,308,2,50.00),
    (5025,309,72,100.00),(5026,309,24,80.00),(5027,309,2,50.00),
    (5028,310,72,100.00),(5029,310,24,80.00),(5030,310,2,50.00),
    (5031,311,72,100.00),(5032,311,24,80.00),(5033,311,2,50.00),
    (5034,312,72,100.00),(5035,312,24,80.00),(5036,312,2,50.00),
    (5037,313,72,100.00),(5038,313,24,80.00),(5039,313,2,50.00),
    (5040,314,72,100.00),(5041,314,24,80.00),(5042,314,2,50.00),
    (5043,315,72,100.00),(5044,315,24,80.00),(5045,315,2,50.00),
    (5046,316,72,100.00),(5047,316,24,80.00),(5048,316,2,50.00),
    (5049,317,72,100.00),(5050,317,24,80.00),(5051,317,2,50.00),
    (5052,318,72,100.00),(5053,318,24,80.00),(5054,318,2,50.00),
    (5055,319,72,100.00),(5056,319,24,80.00),(5057,319,2,50.00),
    (5058,320,72,100.00),(5059,320,24,80.00),(5060,320,2,50.00),
    (5061,321,72,100.00),(5062,321,24,80.00),(5063,321,2,50.00),
    (5064,322,72,100.00),(5065,322,24,80.00),(5066,322,2,50.00),
    (5067,323,72,100.00),(5068,323,24,80.00),(5069,323,2,50.00),
    (5070,324,72,100.00),(5071,324,24,80.00),(5072,324,2,50.00),
    (5073,325,72,100.00),(5074,325,24,80.00),(5075,325,2,50.00),
    (5076,326,72,100.00),(5077,326,24,80.00),(5078,326,2,50.00),
    (5079,327,72,100.00),(5080,327,24,80.00),(5081,327,2,50.00);

-- 新增 90 场（2043-2132），其中 50 场带特殊退款条款

INSERT IGNORE INTO tb_show
    (id, venue_id, title, sub_title, description, tags, rules, pay_value, actual_value, type, status, start_time, finish_time)
VALUES
    (2043, 1, '城市之光巡回演唱会·上海站', '城市巡回', '城市之光巡回演唱会登陆上海，在梅赛德斯-奔驰文化中心呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 28000, 33600, 1, 1, '2027-10-16 19:30:00', '2027-10-16 22:00:00'),
    (2044, 2, '夏夜星空演唱会·上海站', '城市巡回', '夏夜星空演唱会登陆上海，在上海体育场呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 43000, 55900, 1, 1, '2027-10-20 19:30:00', '2027-10-20 22:00:00'),
    (2045, 3, '音乐剧《猫》·上海站', '经典重现', '音乐剧《猫》登陆上海，在上海大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 42000, 58799, 2, 1, '2027-10-24 19:30:00', '2027-10-24 22:00:00'),
    (2046, 4, '舞剧《天鹅湖》·上海站', '经典重现', '舞剧《天鹅湖》登陆上海，在上海文化广场呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 54000, 64800, 2, 1, '2027-10-28 19:30:00', '2027-10-28 22:00:00'),
    (2047, 5, '昆曲《牡丹亭》·上海站', '经典重现', '昆曲《牡丹亭》登陆上海，在上海东方艺术中心呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 66000, 85800, 2, 1, '2027-11-01 19:30:00', '2027-11-01 22:00:00'),
    (2048, 6, '户外音乐节·上海站', '户外现场', '户外音乐节登陆上海，在森兰绿地呈现一场面向城市的户外现场演出。', '音乐节,户外,现场', '一人一票，户外场地请注意天气；禁止携带瓶装饮料', 28000, 39200, 3, 1, '2027-11-05 15:00:00', '2027-11-05 22:00:00'),
    (2049, 7, '青年音乐节·上海站', '户外现场', '青年音乐节登陆上海，在世博公园呈现一场面向城市的户外现场演出。', '音乐节,户外,现场', '一人一票，户外场地请注意天气；禁止携带瓶装饮料', 38000, 45600, 3, 1, '2027-11-09 15:00:00', '2027-11-09 22:00:00'),
    (2050, 8, '沉浸式光影展·上海站', '特别展览', '沉浸式光影展登陆上海，在上海博物馆东馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 17000, 22100, 4, 1, '2027-11-13 10:00:00', '2027-11-13 18:00:00'),
    (2051, 9, '城市记忆展·上海站', '特别展览', '城市记忆展登陆上海，在西岸美术馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 8000, 11200, 4, 1, '2027-11-17 10:00:00', '2027-11-17 18:00:00'),
    (2052, 12, '歌剧《图兰朵》·上海站', '经典重现', '歌剧《图兰朵》登陆上海，在上海交响音乐厅呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 66000, 79200, 2, 1, '2027-11-21 19:30:00', '2027-11-21 22:00:00'),
    (2053, 15, '现代艺术特展·上海站', '特别展览', '现代艺术特展登陆上海，在上海当代艺术博物馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 14000, 18200, 4, 1, '2027-11-25 10:00:00', '2027-11-25 18:00:00'),
    (2054, 16, '摄影作品展·上海站', '特别展览', '摄影作品展登陆上海，在余德耀美术馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 17000, 23800, 4, 1, '2027-11-29 10:00:00', '2027-11-29 18:00:00'),
    (2055, 17, '音乐剧《猫》·上海站', '经典重现', '音乐剧《猫》登陆上海，在1862 时尚艺术中心呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 42000, 50400, 2, 1, '2027-12-03 19:30:00', '2027-12-03 22:00:00'),
    (2056, 18, '舞剧《天鹅湖》·上海站', '经典重现', '舞剧《天鹅湖》登陆上海，在上海国际舞蹈中心呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 54000, 70200, 2, 1, '2027-12-07 19:30:00', '2027-12-07 22:00:00'),
    (2057, 19, '摇滚音乐节·上海站', '户外现场', '摇滚音乐节登陆上海，在MAO Livehouse 上海呈现一场面向城市的户外现场演出。', '音乐节,户外,现场', '一人一票，户外场地请注意天气；禁止携带瓶装饮料', 38000, 53200, 3, 1, '2027-12-11 15:00:00', '2027-12-11 22:00:00'),
    (2058, 20, '越剧《梁祝》·上海站', '经典重现', '越剧《梁祝》登陆上海，在上海保利大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 18000, 21600, 2, 1, '2027-12-15 19:30:00', '2027-12-15 22:00:00'),
    (2059, 21, '电音派对之夜·北京站', '城市巡回', '电音派对之夜登陆北京，在国家体育场（鸟巢）呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 43000, 55900, 1, 1, '2027-12-19 19:30:00', '2027-12-19 22:00:00'),
    (2060, 22, '华语流行金曲夜·深圳站', '城市巡回', '华语流行金曲夜登陆深圳，在深圳湾体育中心呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 58000, 81200, 1, 1, '2027-12-23 19:30:00', '2027-12-23 22:00:00'),
    (2061, 23, '话剧《暗恋桃花源》·广州站', '经典重现', '话剧《暗恋桃花源》登陆广州，在广州大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 54000, 64800, 2, 1, '2027-12-27 19:30:00', '2027-12-27 22:00:00'),
    (2062, 24, '歌剧《图兰朵》·苏州站', '经典重现', '歌剧《图兰朵》登陆苏州，在苏州文化艺术中心呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 66000, 85800, 2, 1, '2027-12-31 19:30:00', '2027-12-31 22:00:00'),
    (2063, 25, '话剧《雷雨》·南京站', '经典重现', '话剧《雷雨》登陆南京，在南京保利大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 18000, 25200, 2, 1, '2028-01-04 19:30:00', '2028-01-04 22:00:00'),
    (2064, 26, '话剧《茶馆》·成都站', '经典重现', '话剧《茶馆》登陆成都，在成都城市音乐厅呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 30000, 36000, 2, 1, '2028-01-08 19:30:00', '2028-01-08 22:00:00'),
    (2065, 27, '音乐剧《猫》·杭州站', '经典重现', '音乐剧《猫》登陆杭州，在杭州大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 42000, 54600, 2, 1, '2028-01-12 19:30:00', '2028-01-12 22:00:00'),
    (2066, 28, '舞剧《天鹅湖》·武汉站', '经典重现', '舞剧《天鹅湖》登陆武汉，在武汉琴台大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 54000, 75600, 2, 1, '2028-01-16 19:30:00', '2028-01-16 22:00:00'),
    (2067, 1, '摇滚现场专场·上海站', '城市巡回', '摇滚现场专场登陆上海，在梅赛德斯-奔驰文化中心呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 88000, 105600, 1, 1, '2028-01-20 19:30:00', '2028-01-20 22:00:00'),
    (2068, 2, '民谣诗歌音乐会·上海站', '城市巡回', '民谣诗歌音乐会登陆上海，在上海体育场呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 28000, 36400, 1, 1, '2028-01-24 19:30:00', '2028-01-24 22:00:00'),
    (2069, 3, '交响音乐会《四季》·上海站', '经典重现', '交响音乐会《四季》登陆上海，在上海大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 30000, 42000, 2, 1, '2028-01-28 19:30:00', '2028-01-28 22:00:00'),
    (2070, 4, '芭蕾舞剧《胡桃夹子》·上海站', '经典重现', '芭蕾舞剧《胡桃夹子》登陆上海，在上海文化广场呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 42000, 50400, 2, 1, '2028-02-01 19:30:00', '2028-02-01 22:00:00'),
    (2071, 5, '话剧《暗恋桃花源》·上海站', '经典重现', '话剧《暗恋桃花源》登陆上海，在上海东方艺术中心呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 54000, 70200, 2, 1, '2028-02-05 19:30:00', '2028-02-05 22:00:00'),
    (2072, 6, '周末音乐节·上海站', '户外现场', '周末音乐节登陆上海，在森兰绿地呈现一场面向城市的户外现场演出。', '音乐节,户外,现场', '一人一票，户外场地请注意天气；禁止携带瓶装饮料', 28000, 39200, 3, 1, '2028-02-09 15:00:00', '2028-02-09 22:00:00'),
    (2073, 7, '城市草坪音乐节·上海站', '户外现场', '城市草坪音乐节登陆上海，在世博公园呈现一场面向城市的户外现场演出。', '音乐节,户外,现场', '一人一票，户外场地请注意天气；禁止携带瓶装饮料', 38000, 45600, 3, 1, '2028-02-13 15:00:00', '2028-02-13 22:00:00'),
    (2074, 8, '摄影作品展·上海站', '特别展览', '摄影作品展登陆上海，在上海博物馆东馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 17000, 22100, 4, 1, '2028-02-17 10:00:00', '2028-02-17 18:00:00'),
    (2075, 9, '雕塑艺术展·上海站', '特别展览', '雕塑艺术展登陆上海，在西岸美术馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 8000, 11200, 4, 1, '2028-02-21 10:00:00', '2028-02-21 18:00:00'),
    (2076, 12, '舞剧《天鹅湖》·上海站', '经典重现', '舞剧《天鹅湖》登陆上海，在上海交响音乐厅呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 54000, 64800, 2, 1, '2028-02-25 19:30:00', '2028-02-25 22:00:00'),
    (2077, 15, '历史文物展·上海站', '特别展览', '历史文物展登陆上海，在上海当代艺术博物馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 14000, 18200, 4, 1, '2028-02-29 10:00:00', '2028-02-29 18:00:00'),
    (2078, 16, '设计双年展·上海站', '特别展览', '设计双年展登陆上海，在余德耀美术馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 17000, 23800, 4, 1, '2028-03-04 10:00:00', '2028-03-04 18:00:00'),
    (2079, 17, '交响音乐会《四季》·上海站', '经典重现', '交响音乐会《四季》登陆上海，在1862 时尚艺术中心呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 30000, 36000, 2, 1, '2028-03-08 19:30:00', '2028-03-08 22:00:00'),
    (2080, 18, '芭蕾舞剧《胡桃夹子》·上海站', '经典重现', '芭蕾舞剧《胡桃夹子》登陆上海，在上海国际舞蹈中心呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 42000, 54600, 2, 1, '2028-03-12 19:30:00', '2028-03-12 22:00:00'),
    (2081, 19, '星空音乐节·上海站', '户外现场', '星空音乐节登陆上海，在MAO Livehouse 上海呈现一场面向城市的户外现场演出。', '音乐节,户外,现场', '一人一票，户外场地请注意天气；禁止携带瓶装饮料', 38000, 53200, 3, 1, '2028-03-16 15:00:00', '2028-03-16 22:00:00'),
    (2082, 20, '歌剧《图兰朵》·上海站', '经典重现', '歌剧《图兰朵》登陆上海，在上海保利大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 66000, 79200, 2, 1, '2028-03-20 19:30:00', '2028-03-20 22:00:00'),
    (2083, 21, '城市之光巡回演唱会·北京站', '城市巡回', '城市之光巡回演唱会登陆北京，在国家体育场（鸟巢）呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 28000, 36400, 1, 1, '2028-03-24 19:30:00', '2028-03-24 22:00:00'),
    (2084, 22, '夏夜星空演唱会·深圳站', '城市巡回', '夏夜星空演唱会登陆深圳，在深圳湾体育中心呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 43000, 60199, 1, 1, '2028-03-28 19:30:00', '2028-03-28 22:00:00'),
    (2085, 23, '音乐剧《猫》·广州站', '经典重现', '音乐剧《猫》登陆广州，在广州大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 42000, 50400, 2, 1, '2028-04-01 19:30:00', '2028-04-01 22:00:00'),
    (2086, 24, '舞剧《天鹅湖》·苏州站', '经典重现', '舞剧《天鹅湖》登陆苏州，在苏州文化艺术中心呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 54000, 70200, 2, 1, '2028-04-05 19:30:00', '2028-04-05 22:00:00'),
    (2087, 25, '昆曲《牡丹亭》·南京站', '经典重现', '昆曲《牡丹亭》登陆南京，在南京保利大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 66000, 92400, 2, 1, '2028-04-09 19:30:00', '2028-04-09 22:00:00'),
    (2088, 26, '越剧《梁祝》·成都站', '经典重现', '越剧《梁祝》登陆成都，在成都城市音乐厅呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 18000, 21600, 2, 1, '2028-04-13 19:30:00', '2028-04-13 22:00:00'),
    (2089, 27, '交响音乐会《四季》·杭州站', '经典重现', '交响音乐会《四季》登陆杭州，在杭州大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 30000, 39000, 2, 1, '2028-04-17 19:30:00', '2028-04-17 22:00:00'),
    (2090, 28, '芭蕾舞剧《胡桃夹子》·武汉站', '经典重现', '芭蕾舞剧《胡桃夹子》登陆武汉，在武汉琴台大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 42000, 58799, 2, 1, '2028-04-21 19:30:00', '2028-04-21 22:00:00'),
    (2091, 1, '青春回忆演唱会·上海站', '城市巡回', '青春回忆演唱会登陆上海，在梅赛德斯-奔驰文化中心呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 73000, 87600, 1, 1, '2028-04-25 19:30:00', '2028-04-25 22:00:00'),
    (2092, 2, '城市音乐节开幕演出·上海站', '城市巡回', '城市音乐节开幕演出登陆上海，在上海体育场呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 88000, 114400, 1, 1, '2028-04-29 19:30:00', '2028-04-29 22:00:00'),
    (2093, 3, '话剧《雷雨》·上海站', '经典重现', '话剧《雷雨》登陆上海，在上海大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 18000, 25200, 2, 1, '2028-05-03 19:30:00', '2028-05-03 22:00:00'),
    (2094, 4, '话剧《茶馆》·上海站', '经典重现', '话剧《茶馆》登陆上海，在上海文化广场呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 30000, 36000, 2, 1, '2028-05-07 19:30:00', '2028-05-07 22:00:00'),
    (2095, 5, '音乐剧《猫》·上海站', '经典重现', '音乐剧《猫》登陆上海，在上海东方艺术中心呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 42000, 54600, 2, 1, '2028-05-11 19:30:00', '2028-05-11 22:00:00'),
    (2096, 6, '民谣音乐节·上海站', '户外现场', '民谣音乐节登陆上海，在森兰绿地呈现一场面向城市的户外现场演出。', '音乐节,户外,现场', '一人一票，户外场地请注意天气；禁止携带瓶装饮料', 28000, 39200, 3, 1, '2028-05-15 15:00:00', '2028-05-15 22:00:00'),
    (2097, 7, '摇滚音乐节·上海站', '户外现场', '摇滚音乐节登陆上海，在世博公园呈现一场面向城市的户外现场演出。', '音乐节,户外,现场', '一人一票，户外场地请注意天气；禁止携带瓶装饮料', 38000, 45600, 3, 1, '2028-05-19 15:00:00', '2028-05-19 22:00:00'),
    (2098, 8, '设计双年展·上海站', '特别展览', '设计双年展登陆上海，在上海博物馆东馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 17000, 22100, 4, 1, '2028-05-23 10:00:00', '2028-05-23 18:00:00'),
    (2099, 9, '绘画大师展·上海站', '特别展览', '绘画大师展登陆上海，在西岸美术馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 8000, 11200, 4, 1, '2028-05-27 10:00:00', '2028-05-27 18:00:00'),
    (2100, 12, '芭蕾舞剧《胡桃夹子》·上海站', '经典重现', '芭蕾舞剧《胡桃夹子》登陆上海，在上海交响音乐厅呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 42000, 50400, 2, 1, '2028-05-31 19:30:00', '2028-05-31 22:00:00'),
    (2101, 15, '城市记忆展·上海站', '特别展览', '城市记忆展登陆上海，在上海当代艺术博物馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 14000, 18200, 4, 1, '2028-06-04 10:00:00', '2028-06-04 18:00:00'),
    (2102, 16, '当代装置展·上海站', '特别展览', '当代装置展登陆上海，在余德耀美术馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 17000, 23800, 4, 1, '2028-06-08 10:00:00', '2028-06-08 18:00:00'),
    (2103, 17, '话剧《雷雨》·上海站', '经典重现', '话剧《雷雨》登陆上海，在1862 时尚艺术中心呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 18000, 21600, 2, 1, '2028-06-12 19:30:00', '2028-06-12 22:00:00'),
    (2104, 18, '话剧《茶馆》·上海站', '经典重现', '话剧《茶馆》登陆上海，在上海国际舞蹈中心呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 30000, 39000, 2, 1, '2028-06-16 19:30:00', '2028-06-16 22:00:00'),
    (2105, 19, '独立音乐现场·上海站', '户外现场', '独立音乐现场登陆上海，在MAO Livehouse 上海呈现一场面向城市的户外现场演出。', '音乐节,户外,现场', '一人一票，户外场地请注意天气；禁止携带瓶装饮料', 38000, 53200, 3, 1, '2028-06-20 15:00:00', '2028-06-20 22:00:00'),
    (2106, 20, '舞剧《天鹅湖》·上海站', '经典重现', '舞剧《天鹅湖》登陆上海，在上海保利大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 54000, 64800, 2, 1, '2028-06-24 19:30:00', '2028-06-24 22:00:00'),
    (2107, 21, '摇滚现场专场·北京站', '城市巡回', '摇滚现场专场登陆北京，在国家体育场（鸟巢）呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 88000, 114400, 1, 1, '2028-06-28 19:30:00', '2028-06-28 22:00:00'),
    (2108, 22, '民谣诗歌音乐会·深圳站', '城市巡回', '民谣诗歌音乐会登陆深圳，在深圳湾体育中心呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 28000, 39200, 1, 1, '2028-07-02 19:30:00', '2028-07-02 22:00:00'),
    (2109, 23, '交响音乐会《四季》·广州站', '经典重现', '交响音乐会《四季》登陆广州，在广州大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 30000, 36000, 2, 1, '2028-07-06 19:30:00', '2028-07-06 22:00:00'),
    (2110, 24, '芭蕾舞剧《胡桃夹子》·苏州站', '经典重现', '芭蕾舞剧《胡桃夹子》登陆苏州，在苏州文化艺术中心呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 42000, 54600, 2, 1, '2028-07-10 19:30:00', '2028-07-10 22:00:00'),
    (2111, 25, '话剧《暗恋桃花源》·南京站', '经典重现', '话剧《暗恋桃花源》登陆南京，在南京保利大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 54000, 75600, 2, 1, '2028-07-14 19:30:00', '2028-07-14 22:00:00'),
    (2112, 26, '歌剧《图兰朵》·成都站', '经典重现', '歌剧《图兰朵》登陆成都，在成都城市音乐厅呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 66000, 79200, 2, 1, '2028-07-18 19:30:00', '2028-07-18 22:00:00'),
    (2113, 27, '话剧《雷雨》·杭州站', '经典重现', '话剧《雷雨》登陆杭州，在杭州大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 18000, 23400, 2, 1, '2028-07-22 19:30:00', '2028-07-22 22:00:00'),
    (2114, 28, '话剧《茶馆》·武汉站', '经典重现', '话剧《茶馆》登陆武汉，在武汉琴台大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 30000, 42000, 2, 1, '2028-07-26 19:30:00', '2028-07-26 22:00:00'),
    (2115, 1, '经典金曲回顾演唱会·上海站', '城市巡回', '经典金曲回顾演唱会登陆上海，在梅赛德斯-奔驰文化中心呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 58000, 69600, 1, 1, '2028-07-30 19:30:00', '2028-07-30 22:00:00'),
    (2116, 2, '新生代歌手联合演唱会·上海站', '城市巡回', '新生代歌手联合演唱会登陆上海，在上海体育场呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 73000, 94900, 1, 1, '2028-08-03 19:30:00', '2028-08-03 22:00:00'),
    (2117, 3, '昆曲《牡丹亭》·上海站', '经典重现', '昆曲《牡丹亭》登陆上海，在上海大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 66000, 92400, 2, 1, '2028-08-07 19:30:00', '2028-08-07 22:00:00'),
    (2118, 4, '越剧《梁祝》·上海站', '经典重现', '越剧《梁祝》登陆上海，在上海文化广场呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 18000, 21600, 2, 1, '2028-08-11 19:30:00', '2028-08-11 22:00:00'),
    (2119, 5, '交响音乐会《四季》·上海站', '经典重现', '交响音乐会《四季》登陆上海，在上海东方艺术中心呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 30000, 39000, 2, 1, '2028-08-15 19:30:00', '2028-08-15 22:00:00'),
    (2120, 6, '湖畔音乐节·上海站', '户外现场', '湖畔音乐节登陆上海，在森兰绿地呈现一场面向城市的户外现场演出。', '音乐节,户外,现场', '一人一票，户外场地请注意天气；禁止携带瓶装饮料', 28000, 39200, 3, 1, '2028-08-19 15:00:00', '2028-08-19 22:00:00'),
    (2121, 7, '星空音乐节·上海站', '户外现场', '星空音乐节登陆上海，在世博公园呈现一场面向城市的户外现场演出。', '音乐节,户外,现场', '一人一票，户外场地请注意天气；禁止携带瓶装饮料', 38000, 45600, 3, 1, '2028-08-23 15:00:00', '2028-08-23 22:00:00'),
    (2122, 8, '当代装置展·上海站', '特别展览', '当代装置展登陆上海，在上海博物馆东馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 17000, 22100, 4, 1, '2028-08-27 10:00:00', '2028-08-27 18:00:00'),
    (2123, 9, '现代艺术特展·上海站', '特别展览', '现代艺术特展登陆上海，在西岸美术馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 8000, 11200, 4, 1, '2028-08-31 10:00:00', '2028-08-31 18:00:00'),
    (2124, 12, '话剧《茶馆》·上海站', '经典重现', '话剧《茶馆》登陆上海，在上海交响音乐厅呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 30000, 36000, 2, 1, '2028-09-04 19:30:00', '2028-09-04 22:00:00'),
    (2125, 15, '雕塑艺术展·上海站', '特别展览', '雕塑艺术展登陆上海，在上海当代艺术博物馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 14000, 18200, 4, 1, '2028-09-08 10:00:00', '2028-09-08 18:00:00'),
    (2126, 16, '新媒体艺术展·上海站', '特别展览', '新媒体艺术展登陆上海，在余德耀美术馆呈现一场面向城市的特别展览演出。', '展览,艺术,沉浸', '一人一票；展厅内禁止触摸展品', 17000, 23800, 4, 1, '2028-09-12 10:00:00', '2028-09-12 18:00:00'),
    (2127, 17, '昆曲《牡丹亭》·上海站', '经典重现', '昆曲《牡丹亭》登陆上海，在1862 时尚艺术中心呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 66000, 79200, 2, 1, '2028-09-16 19:30:00', '2028-09-16 22:00:00'),
    (2128, 18, '越剧《梁祝》·上海站', '经典重现', '越剧《梁祝》登陆上海，在上海国际舞蹈中心呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 18000, 23400, 2, 1, '2028-09-20 19:30:00', '2028-09-20 22:00:00'),
    (2129, 19, '青年音乐节·上海站', '户外现场', '青年音乐节登陆上海，在MAO Livehouse 上海呈现一场面向城市的户外现场演出。', '音乐节,户外,现场', '一人一票，户外场地请注意天气；禁止携带瓶装饮料', 38000, 53200, 3, 1, '2028-09-24 15:00:00', '2028-09-24 22:00:00'),
    (2130, 20, '芭蕾舞剧《胡桃夹子》·上海站', '经典重现', '芭蕾舞剧《胡桃夹子》登陆上海，在上海保利大剧院呈现一场面向城市的经典重现演出。', '话剧,经典,舞台', '1.2 米以下儿童谢绝入场；演出中禁止摄影', 42000, 50400, 2, 1, '2028-09-28 19:30:00', '2028-09-28 22:00:00'),
    (2131, 21, '青春回忆演唱会·北京站', '城市巡回', '青春回忆演唱会登陆北京，在国家体育场（鸟巢）呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 73000, 94900, 1, 1, '2028-10-02 19:30:00', '2028-10-02 22:00:00'),
    (2132, 22, '城市音乐节开幕演出·深圳站', '城市巡回', '城市音乐节开幕演出登陆深圳，在深圳湾体育中心呈现一场面向城市的城市巡回演出。', '流行,巡演,现场', '一人一票，实名制入场；演出中禁止摄影摄像', 88000, 123199, 1, 1, '2028-10-06 19:30:00', '2028-10-06 22:00:00');

INSERT IGNORE INTO tb_show_stock (show_id, stock, begin_time, end_time) VALUES
    (2043, 800, NOW() - INTERVAL 1 DAY, '2027-10-16 19:30:00'),
    (2044, 1100, NOW() - INTERVAL 1 DAY, '2027-10-20 19:30:00'),
    (2045, 500, NOW() - INTERVAL 1 DAY, '2027-10-24 19:30:00'),
    (2046, 650, NOW() - INTERVAL 1 DAY, '2027-10-28 19:30:00'),
    (2047, 800, NOW() - INTERVAL 1 DAY, '2027-11-01 19:30:00'),
    (2048, 1600, NOW() - INTERVAL 1 DAY, '2027-11-05 15:00:00'),
    (2049, 600, NOW() - INTERVAL 1 DAY, '2027-11-09 15:00:00'),
    (2050, 600, NOW() - INTERVAL 1 DAY, '2027-11-13 10:00:00'),
    (2051, 800, NOW() - INTERVAL 1 DAY, '2027-11-17 10:00:00'),
    (2052, 650, NOW() - INTERVAL 1 DAY, '2027-11-21 19:30:00'),
    (2053, 1200, NOW() - INTERVAL 1 DAY, '2027-11-25 10:00:00'),
    (2054, 1400, NOW() - INTERVAL 1 DAY, '2027-11-29 10:00:00'),
    (2055, 200, NOW() - INTERVAL 1 DAY, '2027-12-03 19:30:00'),
    (2056, 350, NOW() - INTERVAL 1 DAY, '2027-12-07 19:30:00'),
    (2057, 1000, NOW() - INTERVAL 1 DAY, '2027-12-11 15:00:00'),
    (2058, 650, NOW() - INTERVAL 1 DAY, '2027-12-15 19:30:00'),
    (2059, 2000, NOW() - INTERVAL 1 DAY, '2027-12-19 19:30:00'),
    (2060, 2300, NOW() - INTERVAL 1 DAY, '2027-12-23 19:30:00'),
    (2061, 200, NOW() - INTERVAL 1 DAY, '2027-12-27 19:30:00'),
    (2062, 350, NOW() - INTERVAL 1 DAY, '2027-12-31 19:30:00'),
    (2063, 500, NOW() - INTERVAL 1 DAY, '2028-01-04 19:30:00'),
    (2064, 650, NOW() - INTERVAL 1 DAY, '2028-01-08 19:30:00'),
    (2065, 800, NOW() - INTERVAL 1 DAY, '2028-01-12 19:30:00'),
    (2066, 950, NOW() - INTERVAL 1 DAY, '2028-01-16 19:30:00'),
    (2067, 800, NOW() - INTERVAL 1 DAY, '2028-01-20 19:30:00'),
    (2068, 1100, NOW() - INTERVAL 1 DAY, '2028-01-24 19:30:00'),
    (2069, 500, NOW() - INTERVAL 1 DAY, '2028-01-28 19:30:00'),
    (2070, 650, NOW() - INTERVAL 1 DAY, '2028-02-01 19:30:00'),
    (2071, 800, NOW() - INTERVAL 1 DAY, '2028-02-05 19:30:00'),
    (2072, 1600, NOW() - INTERVAL 1 DAY, '2028-02-09 15:00:00'),
    (2073, 600, NOW() - INTERVAL 1 DAY, '2028-02-13 15:00:00'),
    (2074, 600, NOW() - INTERVAL 1 DAY, '2028-02-17 10:00:00'),
    (2075, 800, NOW() - INTERVAL 1 DAY, '2028-02-21 10:00:00'),
    (2076, 650, NOW() - INTERVAL 1 DAY, '2028-02-25 19:30:00'),
    (2077, 1200, NOW() - INTERVAL 1 DAY, '2028-02-29 10:00:00'),
    (2078, 1400, NOW() - INTERVAL 1 DAY, '2028-03-04 10:00:00'),
    (2079, 200, NOW() - INTERVAL 1 DAY, '2028-03-08 19:30:00'),
    (2080, 350, NOW() - INTERVAL 1 DAY, '2028-03-12 19:30:00'),
    (2081, 1000, NOW() - INTERVAL 1 DAY, '2028-03-16 15:00:00'),
    (2082, 650, NOW() - INTERVAL 1 DAY, '2028-03-20 19:30:00'),
    (2083, 2000, NOW() - INTERVAL 1 DAY, '2028-03-24 19:30:00'),
    (2084, 2300, NOW() - INTERVAL 1 DAY, '2028-03-28 19:30:00'),
    (2085, 200, NOW() - INTERVAL 1 DAY, '2028-04-01 19:30:00'),
    (2086, 350, NOW() - INTERVAL 1 DAY, '2028-04-05 19:30:00'),
    (2087, 500, NOW() - INTERVAL 1 DAY, '2028-04-09 19:30:00'),
    (2088, 650, NOW() - INTERVAL 1 DAY, '2028-04-13 19:30:00'),
    (2089, 800, NOW() - INTERVAL 1 DAY, '2028-04-17 19:30:00'),
    (2090, 950, NOW() - INTERVAL 1 DAY, '2028-04-21 19:30:00'),
    (2091, 800, NOW() - INTERVAL 1 DAY, '2028-04-25 19:30:00'),
    (2092, 1100, NOW() - INTERVAL 1 DAY, '2028-04-29 19:30:00'),
    (2093, 500, NOW() - INTERVAL 1 DAY, '2028-05-03 19:30:00'),
    (2094, 650, NOW() - INTERVAL 1 DAY, '2028-05-07 19:30:00'),
    (2095, 800, NOW() - INTERVAL 1 DAY, '2028-05-11 19:30:00'),
    (2096, 1600, NOW() - INTERVAL 1 DAY, '2028-05-15 15:00:00'),
    (2097, 600, NOW() - INTERVAL 1 DAY, '2028-05-19 15:00:00'),
    (2098, 600, NOW() - INTERVAL 1 DAY, '2028-05-23 10:00:00'),
    (2099, 800, NOW() - INTERVAL 1 DAY, '2028-05-27 10:00:00'),
    (2100, 650, NOW() - INTERVAL 1 DAY, '2028-05-31 19:30:00'),
    (2101, 1200, NOW() - INTERVAL 1 DAY, '2028-06-04 10:00:00'),
    (2102, 1400, NOW() - INTERVAL 1 DAY, '2028-06-08 10:00:00'),
    (2103, 200, NOW() - INTERVAL 1 DAY, '2028-06-12 19:30:00'),
    (2104, 350, NOW() - INTERVAL 1 DAY, '2028-06-16 19:30:00'),
    (2105, 1000, NOW() - INTERVAL 1 DAY, '2028-06-20 15:00:00'),
    (2106, 650, NOW() - INTERVAL 1 DAY, '2028-06-24 19:30:00'),
    (2107, 2000, NOW() - INTERVAL 1 DAY, '2028-06-28 19:30:00'),
    (2108, 2300, NOW() - INTERVAL 1 DAY, '2028-07-02 19:30:00'),
    (2109, 200, NOW() - INTERVAL 1 DAY, '2028-07-06 19:30:00'),
    (2110, 350, NOW() - INTERVAL 1 DAY, '2028-07-10 19:30:00'),
    (2111, 500, NOW() - INTERVAL 1 DAY, '2028-07-14 19:30:00'),
    (2112, 650, NOW() - INTERVAL 1 DAY, '2028-07-18 19:30:00'),
    (2113, 800, NOW() - INTERVAL 1 DAY, '2028-07-22 19:30:00'),
    (2114, 950, NOW() - INTERVAL 1 DAY, '2028-07-26 19:30:00'),
    (2115, 800, NOW() - INTERVAL 1 DAY, '2028-07-30 19:30:00'),
    (2116, 1100, NOW() - INTERVAL 1 DAY, '2028-08-03 19:30:00'),
    (2117, 500, NOW() - INTERVAL 1 DAY, '2028-08-07 19:30:00'),
    (2118, 650, NOW() - INTERVAL 1 DAY, '2028-08-11 19:30:00'),
    (2119, 800, NOW() - INTERVAL 1 DAY, '2028-08-15 19:30:00'),
    (2120, 1600, NOW() - INTERVAL 1 DAY, '2028-08-19 15:00:00'),
    (2121, 600, NOW() - INTERVAL 1 DAY, '2028-08-23 15:00:00'),
    (2122, 600, NOW() - INTERVAL 1 DAY, '2028-08-27 10:00:00'),
    (2123, 800, NOW() - INTERVAL 1 DAY, '2028-08-31 10:00:00'),
    (2124, 650, NOW() - INTERVAL 1 DAY, '2028-09-04 19:30:00'),
    (2125, 1200, NOW() - INTERVAL 1 DAY, '2028-09-08 10:00:00'),
    (2126, 1400, NOW() - INTERVAL 1 DAY, '2028-09-12 10:00:00'),
    (2127, 200, NOW() - INTERVAL 1 DAY, '2028-09-16 19:30:00'),
    (2128, 350, NOW() - INTERVAL 1 DAY, '2028-09-20 19:30:00'),
    (2129, 1000, NOW() - INTERVAL 1 DAY, '2028-09-24 15:00:00'),
    (2130, 650, NOW() - INTERVAL 1 DAY, '2028-09-28 19:30:00'),
    (2131, 2000, NOW() - INTERVAL 1 DAY, '2028-10-02 19:30:00'),
    (2132, 2300, NOW() - INTERVAL 1 DAY, '2028-10-06 19:30:00');

INSERT IGNORE INTO refund_policy (id, show_id, refund_enabled, deadline_hours, special_rules) VALUES
    (401, 2043, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (402, 2044, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (403, 2045, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (404, 2046, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (405, 2047, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (406, 2048, 1, 2, NULL),
    (407, 2049, 1, 2, NULL),
    (408, 2050, 1, 2, NULL),
    (409, 2051, 1, 2, NULL),
    (410, 2052, 1, 2, '因突发疾病无法到场可凭急诊证明申请复核'),
    (411, 2053, 1, 2, '因突发疾病无法到场可凭急诊证明申请复核'),
    (412, 2054, 1, 2, '因突发疾病无法到场可凭急诊证明申请复核'),
    (413, 2055, 1, 2, '因突发疾病无法到场可凭急诊证明申请复核'),
    (414, 2056, 1, 2, '因突发疾病无法到场可凭急诊证明申请复核'),
    (415, 2057, 1, 2, NULL),
    (416, 2058, 1, 2, NULL),
    (417, 2059, 1, 2, NULL),
    (418, 2060, 1, 2, NULL),
    (419, 2061, 1, 2, '因出差无法到场可凭行程证明申请复核'),
    (420, 2062, 1, 2, '因出差无法到场可凭行程证明申请复核'),
    (421, 2063, 1, 2, '因出差无法到场可凭行程证明申请复核'),
    (422, 2064, 1, 2, '因出差无法到场可凭行程证明申请复核'),
    (423, 2065, 1, 2, '因出差无法到场可凭行程证明申请复核'),
    (424, 2066, 1, 2, NULL),
    (425, 2067, 1, 2, NULL),
    (426, 2068, 1, 2, NULL),
    (427, 2069, 1, 2, NULL),
    (428, 2070, 1, 2, '因考试无法到场可凭准考证申请复核'),
    (429, 2071, 1, 2, '因考试无法到场可凭准考证申请复核'),
    (430, 2072, 1, 2, '因考试无法到场可凭准考证申请复核'),
    (431, 2073, 1, 2, '因考试无法到场可凭准考证申请复核'),
    (432, 2074, 1, 2, '因考试无法到场可凭准考证申请复核'),
    (433, 2075, 1, 2, NULL),
    (434, 2076, 1, 2, NULL),
    (435, 2077, 1, 2, NULL),
    (436, 2078, 1, 2, NULL),
    (437, 2079, 1, 2, '因签证拒签无法到场可凭拒签证明申请复核'),
    (438, 2080, 1, 2, '因签证拒签无法到场可凭拒签证明申请复核'),
    (439, 2081, 1, 2, '因签证拒签无法到场可凭拒签证明申请复核'),
    (440, 2082, 1, 2, '因签证拒签无法到场可凭拒签证明申请复核'),
    (441, 2083, 1, 2, '因签证拒签无法到场可凭拒签证明申请复核'),
    (442, 2084, 1, 2, NULL),
    (443, 2085, 1, 2, NULL),
    (444, 2086, 1, 2, NULL),
    (445, 2087, 1, 2, NULL),
    (446, 2088, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (447, 2089, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (448, 2090, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (449, 2091, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (450, 2092, 1, 2, '因住院无法到场可凭三甲医院证明申请复核'),
    (451, 2093, 1, 2, NULL),
    (452, 2094, 1, 2, NULL),
    (453, 2095, 1, 2, NULL),
    (454, 2096, 1, 2, NULL),
    (455, 2097, 1, 2, '因突发疾病无法到场可凭急诊证明申请复核'),
    (456, 2098, 1, 2, '因突发疾病无法到场可凭急诊证明申请复核'),
    (457, 2099, 1, 2, '因突发疾病无法到场可凭急诊证明申请复核'),
    (458, 2100, 1, 2, '因突发疾病无法到场可凭急诊证明申请复核'),
    (459, 2101, 1, 2, '因突发疾病无法到场可凭急诊证明申请复核'),
    (460, 2102, 1, 2, NULL),
    (461, 2103, 1, 2, NULL),
    (462, 2104, 1, 2, NULL),
    (463, 2105, 1, 2, NULL),
    (464, 2106, 1, 2, '因出差无法到场可凭行程证明申请复核'),
    (465, 2107, 1, 2, '因出差无法到场可凭行程证明申请复核'),
    (466, 2108, 1, 2, '因出差无法到场可凭行程证明申请复核'),
    (467, 2109, 1, 2, '因出差无法到场可凭行程证明申请复核'),
    (468, 2110, 1, 2, '因出差无法到场可凭行程证明申请复核'),
    (469, 2111, 1, 2, NULL),
    (470, 2112, 1, 2, NULL),
    (471, 2113, 1, 2, NULL),
    (472, 2114, 1, 2, NULL),
    (473, 2115, 1, 2, '因考试无法到场可凭准考证申请复核'),
    (474, 2116, 1, 2, '因考试无法到场可凭准考证申请复核'),
    (475, 2117, 1, 2, '因考试无法到场可凭准考证申请复核'),
    (476, 2118, 1, 2, '因考试无法到场可凭准考证申请复核'),
    (477, 2119, 1, 2, '因考试无法到场可凭准考证申请复核'),
    (478, 2120, 1, 2, NULL),
    (479, 2121, 1, 2, NULL),
    (480, 2122, 1, 2, NULL),
    (481, 2123, 1, 2, NULL),
    (482, 2124, 1, 2, '因签证拒签无法到场可凭拒签证明申请复核'),
    (483, 2125, 1, 2, '因签证拒签无法到场可凭拒签证明申请复核'),
    (484, 2126, 1, 2, '因签证拒签无法到场可凭拒签证明申请复核'),
    (485, 2127, 1, 2, '因签证拒签无法到场可凭拒签证明申请复核'),
    (486, 2128, 1, 2, '因签证拒签无法到场可凭拒签证明申请复核'),
    (487, 2129, 1, 2, NULL),
    (488, 2130, 1, 2, NULL),
    (489, 2131, 1, 2, NULL),
    (490, 2132, 1, 2, NULL);

INSERT IGNORE INTO refund_tier (id, policy_id, before_hours, refund_percent) VALUES
    (6001, 401, 72, 100.00),
    (6002, 401, 24, 80.00),
    (6003, 401, 2, 50.00),
    (6004, 402, 72, 100.00),
    (6005, 402, 24, 80.00),
    (6006, 402, 2, 50.00),
    (6007, 403, 72, 100.00),
    (6008, 403, 24, 80.00),
    (6009, 403, 2, 50.00),
    (6010, 404, 72, 100.00),
    (6011, 404, 24, 80.00),
    (6012, 404, 2, 50.00),
    (6013, 405, 72, 100.00),
    (6014, 405, 24, 80.00),
    (6015, 405, 2, 50.00),
    (6016, 406, 72, 100.00),
    (6017, 406, 24, 80.00),
    (6018, 406, 2, 50.00),
    (6019, 407, 72, 100.00),
    (6020, 407, 24, 80.00),
    (6021, 407, 2, 50.00),
    (6022, 408, 72, 100.00),
    (6023, 408, 24, 80.00),
    (6024, 408, 2, 50.00),
    (6025, 409, 72, 100.00),
    (6026, 409, 24, 80.00),
    (6027, 409, 2, 50.00),
    (6028, 410, 72, 100.00),
    (6029, 410, 24, 80.00),
    (6030, 410, 2, 50.00),
    (6031, 411, 72, 100.00),
    (6032, 411, 24, 80.00),
    (6033, 411, 2, 50.00),
    (6034, 412, 72, 100.00),
    (6035, 412, 24, 80.00),
    (6036, 412, 2, 50.00),
    (6037, 413, 72, 100.00),
    (6038, 413, 24, 80.00),
    (6039, 413, 2, 50.00),
    (6040, 414, 72, 100.00),
    (6041, 414, 24, 80.00),
    (6042, 414, 2, 50.00),
    (6043, 415, 72, 100.00),
    (6044, 415, 24, 80.00),
    (6045, 415, 2, 50.00),
    (6046, 416, 72, 100.00),
    (6047, 416, 24, 80.00),
    (6048, 416, 2, 50.00),
    (6049, 417, 72, 100.00),
    (6050, 417, 24, 80.00),
    (6051, 417, 2, 50.00),
    (6052, 418, 72, 100.00),
    (6053, 418, 24, 80.00),
    (6054, 418, 2, 50.00),
    (6055, 419, 72, 100.00),
    (6056, 419, 24, 80.00),
    (6057, 419, 2, 50.00),
    (6058, 420, 72, 100.00),
    (6059, 420, 24, 80.00),
    (6060, 420, 2, 50.00),
    (6061, 421, 72, 100.00),
    (6062, 421, 24, 80.00),
    (6063, 421, 2, 50.00),
    (6064, 422, 72, 100.00),
    (6065, 422, 24, 80.00),
    (6066, 422, 2, 50.00),
    (6067, 423, 72, 100.00),
    (6068, 423, 24, 80.00),
    (6069, 423, 2, 50.00),
    (6070, 424, 72, 100.00),
    (6071, 424, 24, 80.00),
    (6072, 424, 2, 50.00),
    (6073, 425, 72, 100.00),
    (6074, 425, 24, 80.00),
    (6075, 425, 2, 50.00),
    (6076, 426, 72, 100.00),
    (6077, 426, 24, 80.00),
    (6078, 426, 2, 50.00),
    (6079, 427, 72, 100.00),
    (6080, 427, 24, 80.00),
    (6081, 427, 2, 50.00),
    (6082, 428, 72, 100.00),
    (6083, 428, 24, 80.00),
    (6084, 428, 2, 50.00),
    (6085, 429, 72, 100.00),
    (6086, 429, 24, 80.00),
    (6087, 429, 2, 50.00),
    (6088, 430, 72, 100.00),
    (6089, 430, 24, 80.00),
    (6090, 430, 2, 50.00),
    (6091, 431, 72, 100.00),
    (6092, 431, 24, 80.00),
    (6093, 431, 2, 50.00),
    (6094, 432, 72, 100.00),
    (6095, 432, 24, 80.00),
    (6096, 432, 2, 50.00),
    (6097, 433, 72, 100.00),
    (6098, 433, 24, 80.00),
    (6099, 433, 2, 50.00),
    (6100, 434, 72, 100.00),
    (6101, 434, 24, 80.00),
    (6102, 434, 2, 50.00),
    (6103, 435, 72, 100.00),
    (6104, 435, 24, 80.00),
    (6105, 435, 2, 50.00),
    (6106, 436, 72, 100.00),
    (6107, 436, 24, 80.00),
    (6108, 436, 2, 50.00),
    (6109, 437, 72, 100.00),
    (6110, 437, 24, 80.00),
    (6111, 437, 2, 50.00),
    (6112, 438, 72, 100.00),
    (6113, 438, 24, 80.00),
    (6114, 438, 2, 50.00),
    (6115, 439, 72, 100.00),
    (6116, 439, 24, 80.00),
    (6117, 439, 2, 50.00),
    (6118, 440, 72, 100.00),
    (6119, 440, 24, 80.00),
    (6120, 440, 2, 50.00),
    (6121, 441, 72, 100.00),
    (6122, 441, 24, 80.00),
    (6123, 441, 2, 50.00),
    (6124, 442, 72, 100.00),
    (6125, 442, 24, 80.00),
    (6126, 442, 2, 50.00),
    (6127, 443, 72, 100.00),
    (6128, 443, 24, 80.00),
    (6129, 443, 2, 50.00),
    (6130, 444, 72, 100.00),
    (6131, 444, 24, 80.00),
    (6132, 444, 2, 50.00),
    (6133, 445, 72, 100.00),
    (6134, 445, 24, 80.00),
    (6135, 445, 2, 50.00),
    (6136, 446, 72, 100.00),
    (6137, 446, 24, 80.00),
    (6138, 446, 2, 50.00),
    (6139, 447, 72, 100.00),
    (6140, 447, 24, 80.00),
    (6141, 447, 2, 50.00),
    (6142, 448, 72, 100.00),
    (6143, 448, 24, 80.00),
    (6144, 448, 2, 50.00),
    (6145, 449, 72, 100.00),
    (6146, 449, 24, 80.00),
    (6147, 449, 2, 50.00),
    (6148, 450, 72, 100.00),
    (6149, 450, 24, 80.00),
    (6150, 450, 2, 50.00),
    (6151, 451, 72, 100.00),
    (6152, 451, 24, 80.00),
    (6153, 451, 2, 50.00),
    (6154, 452, 72, 100.00),
    (6155, 452, 24, 80.00),
    (6156, 452, 2, 50.00),
    (6157, 453, 72, 100.00),
    (6158, 453, 24, 80.00),
    (6159, 453, 2, 50.00),
    (6160, 454, 72, 100.00),
    (6161, 454, 24, 80.00),
    (6162, 454, 2, 50.00),
    (6163, 455, 72, 100.00),
    (6164, 455, 24, 80.00),
    (6165, 455, 2, 50.00),
    (6166, 456, 72, 100.00),
    (6167, 456, 24, 80.00),
    (6168, 456, 2, 50.00),
    (6169, 457, 72, 100.00),
    (6170, 457, 24, 80.00),
    (6171, 457, 2, 50.00),
    (6172, 458, 72, 100.00),
    (6173, 458, 24, 80.00),
    (6174, 458, 2, 50.00),
    (6175, 459, 72, 100.00),
    (6176, 459, 24, 80.00),
    (6177, 459, 2, 50.00),
    (6178, 460, 72, 100.00),
    (6179, 460, 24, 80.00),
    (6180, 460, 2, 50.00),
    (6181, 461, 72, 100.00),
    (6182, 461, 24, 80.00),
    (6183, 461, 2, 50.00),
    (6184, 462, 72, 100.00),
    (6185, 462, 24, 80.00),
    (6186, 462, 2, 50.00),
    (6187, 463, 72, 100.00),
    (6188, 463, 24, 80.00),
    (6189, 463, 2, 50.00),
    (6190, 464, 72, 100.00),
    (6191, 464, 24, 80.00),
    (6192, 464, 2, 50.00),
    (6193, 465, 72, 100.00),
    (6194, 465, 24, 80.00),
    (6195, 465, 2, 50.00),
    (6196, 466, 72, 100.00),
    (6197, 466, 24, 80.00),
    (6198, 466, 2, 50.00),
    (6199, 467, 72, 100.00),
    (6200, 467, 24, 80.00),
    (6201, 467, 2, 50.00),
    (6202, 468, 72, 100.00),
    (6203, 468, 24, 80.00),
    (6204, 468, 2, 50.00),
    (6205, 469, 72, 100.00),
    (6206, 469, 24, 80.00),
    (6207, 469, 2, 50.00),
    (6208, 470, 72, 100.00),
    (6209, 470, 24, 80.00),
    (6210, 470, 2, 50.00),
    (6211, 471, 72, 100.00),
    (6212, 471, 24, 80.00),
    (6213, 471, 2, 50.00),
    (6214, 472, 72, 100.00),
    (6215, 472, 24, 80.00),
    (6216, 472, 2, 50.00),
    (6217, 473, 72, 100.00),
    (6218, 473, 24, 80.00),
    (6219, 473, 2, 50.00),
    (6220, 474, 72, 100.00),
    (6221, 474, 24, 80.00),
    (6222, 474, 2, 50.00),
    (6223, 475, 72, 100.00),
    (6224, 475, 24, 80.00),
    (6225, 475, 2, 50.00),
    (6226, 476, 72, 100.00),
    (6227, 476, 24, 80.00),
    (6228, 476, 2, 50.00),
    (6229, 477, 72, 100.00),
    (6230, 477, 24, 80.00),
    (6231, 477, 2, 50.00),
    (6232, 478, 72, 100.00),
    (6233, 478, 24, 80.00),
    (6234, 478, 2, 50.00),
    (6235, 479, 72, 100.00),
    (6236, 479, 24, 80.00),
    (6237, 479, 2, 50.00),
    (6238, 480, 72, 100.00),
    (6239, 480, 24, 80.00),
    (6240, 480, 2, 50.00),
    (6241, 481, 72, 100.00),
    (6242, 481, 24, 80.00),
    (6243, 481, 2, 50.00),
    (6244, 482, 72, 100.00),
    (6245, 482, 24, 80.00),
    (6246, 482, 2, 50.00),
    (6247, 483, 72, 100.00),
    (6248, 483, 24, 80.00),
    (6249, 483, 2, 50.00),
    (6250, 484, 72, 100.00),
    (6251, 484, 24, 80.00),
    (6252, 484, 2, 50.00),
    (6253, 485, 72, 100.00),
    (6254, 485, 24, 80.00),
    (6255, 485, 2, 50.00),
    (6256, 486, 72, 100.00),
    (6257, 486, 24, 80.00),
    (6258, 486, 2, 50.00),
    (6259, 487, 72, 100.00),
    (6260, 487, 24, 80.00),
    (6261, 487, 2, 50.00),
    (6262, 488, 72, 100.00),
    (6263, 488, 24, 80.00),
    (6264, 488, 2, 50.00),
    (6265, 489, 72, 100.00),
    (6266, 489, 24, 80.00),
    (6267, 489, 2, 50.00),
    (6268, 490, 72, 100.00),
    (6269, 490, 24, 80.00),
    (6270, 490, 2, 50.00);

INSERT INTO tb_review (id, venue_id, user_id, title, images, content, liked, comments) VALUES
(1, 1, 2, '梅奔的声场是真的顶', '/imgs/reviews/1.jpg', '内场第三排，灯牌和应援色全开的时候鸡皮疙瘩起来了。散场地铁 8 号线人有点多，建议提前 10 分钟走。', 12, 2),
(2, 4, 3, '《剧院魅影》中文版值回票价', '/imgs/reviews/2.jpg', '舞台机械和吊灯下落的瞬间全场鼓掌，译配比想象中自然。二楼前排视线无遮挡，性价比高。', 8, 1),
(3, 3, 4, '哈姆雷特三小时不觉得长', '/imgs/reviews/3.jpg', '台词功底扎实，中场休息 20 分钟。池座偏左侧会挡一部分调度，尽量选中间。', 5, 0),
(4, 6, 5, '草莓音乐节避坑指南', '/imgs/reviews/4.jpg', '下午四点后进场最舒服，记得带防晒和便携凳。散场打车排队一小时，建议坐接驳车。', 21, 3),
(5, 8, 6, '古埃及展要留足三小时', '/imgs/reviews/5.jpg', '预约制，人不多。木乃伊展厅禁止拍照，其他区域可以。文创店排队比较久。', 7, 0),
(6, 5, 2, '新年音乐会仪式感拉满', '/imgs/reviews/6.jpg', '返场加了《拉德茨基进行曲》，全场打拍子。建议提前 30 分钟到，附近不好停车。', 9, 1);

INSERT INTO tb_review_comments (user_id, review_id, parent_id, answer_id, content, liked, status) VALUES
(1, 1, 0, 0, '同场！安可那首直接哭出来', 2, 0),
(5, 1, 0, 0, '内场票价多少收的？', 0, 0),
(1, 2, 0, 0, '译配确实比预期好，二楼视野也够', 1, 0),
(3, 4, 0, 0, '接驳车排队也长，还是地铁靠谱', 3, 0),
(6, 4, 0, 0, '谢谢避坑，下周就去', 0, 0),
(1, 6, 0, 0, '拉德茨基那下太感动了', 1, 0);

INSERT INTO tb_follow (user_id, follow_user_id) VALUES
(2, 1), (3, 1), (4, 1), (5, 2);
