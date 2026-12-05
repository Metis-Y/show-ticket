package com.showticket.utils;

public class RedisConstants {

    /**
     * 所有 key 的统一前缀。
     * 多个项目共用同一个 Redis 实例时靠它隔离，避免 login:/feed: 这类通用 key 互相覆盖。
     */
    public static final String KEY_PREFIX = "show-ticket:";

    public static final String LOGIN_CODE_KEY = KEY_PREFIX + "login:code:";
    public static final Long LOGIN_CODE_TTL = 2L;
    /** 登录 refresh token（长命，value=userId），配合 JWT access token 做无感刷新与主动失效 */
    public static final String LOGIN_REFRESH_KEY = KEY_PREFIX + "login:refresh:";
    public static final Long LOGIN_REFRESH_DAYS = 7L;

    /** 验证码发送限流：同一手机号 60 秒一次 */
    public static final String LOGIN_CODE_COOLDOWN_KEY = KEY_PREFIX + "login:code:cooldown:";
    public static final Long LOGIN_CODE_COOLDOWN_SEC = 60L;
    /** 验证码发送限流：同一 IP 每小时最多 10 次 */
    public static final String LOGIN_CODE_IP_KEY = KEY_PREFIX + "login:code:ip:";
    public static final Long LOGIN_CODE_IP_LIMIT = 10L;
    public static final Long LOGIN_CODE_IP_WINDOW_SEC = 3600L;
    /** 登录失败计数：连续 5 次锁定 15 分钟 */
    public static final String LOGIN_FAIL_KEY = KEY_PREFIX + "login:fail:";
    public static final Integer LOGIN_FAIL_MAX = 5;
    public static final Long LOGIN_FAIL_LOCK_SEC = 900L;

    //缓存空对象的ttl,封装后用不上
    public static final Long CACHE_NULL_TTL = 2L;

    public static final Long CACHE_VENUE_TTL = 30L;
    public static final String CACHE_VENUE_KEY = KEY_PREFIX + "cache:venue:";

    public static final String LOCK_VENUE_KEY = KEY_PREFIX + "lock:venue:";
    public static final Long LOCK_VENUE_TTL = 10L;

    /** 抢票库存，value 为剩余票数 */
    public static final String GRAB_STOCK_KEY = KEY_PREFIX + "ticket:stock:";
    /** 开售窗口，hash：begin / end（epoch 秒） */
    public static final String SHOW_WINDOW_KEY = KEY_PREFIX + "ticket:window:";
    /** 已抢到票的用户集合，用于一人一票 */
    public static final String TICKET_ORDER_KEY = KEY_PREFIX + "ticket:order:";
    /** 抢票预扣补偿幂等标记 key（按订单号，防重复回补库存/释放占位） */
    public static final String COMPENSATE_KEY = KEY_PREFIX + "compensate:";
    /** 补偿标记 TTL：1 天，覆盖所有可能重复触发补偿的时间窗 */
    public static final Long COMPENSATE_MARK_TTL = 86400L;
    /** 订单「异步落库中」标记：抢票消息已发、订单还没落库，查询接口据此返回处理中 */
    public static final String ORDER_CREATING_KEY = KEY_PREFIX + "order:creating:";
    /** 创建中标记 TTL（秒）：覆盖落库耗时即可，尽量缩短「处理中」窗口 */
    public static final Long ORDER_CREATING_TTL = 10L;
    /** 抢票接口限流令牌桶 key（v1 单接口全局） */
    public static final String RATE_LIMIT_KEY = KEY_PREFIX + "rate:grab";
    /** 场馆详情页 UV（HyperLogLog） */
    public static final String VENUE_UV_KEY = KEY_PREFIX + "venue:uv:";

    public static final String REVIEW_LIKED_KEY = KEY_PREFIX + "review:liked:";
    public static final String FEED_KEY = KEY_PREFIX + "feed:";
    public static final String VENUE_GEO_KEY = KEY_PREFIX + "venue:geo:";
    public static final String USER_SIGN_KEY = KEY_PREFIX + "sign:";
    /** 关注关系集合 */
    public static final String FOLLOW_KEY = KEY_PREFIX + "follows:";

    /** 收藏关系：某场演出的收藏者集合（Set：userId） */
    public static final String SHOW_COLLECT_KEY = KEY_PREFIX + "show:collect:";
    /** 收藏关系：某用户收藏的演出集合（Set：showId） */
    public static final String USER_COLLECT_KEY = KEY_PREFIX + "user:collect:";
    /** 开售提醒去重标记（SET NX，同一场只提醒一次） */
    public static final String SHOW_REMIND_KEY = KEY_PREFIX + "show:remind:";
    /** 提醒去重标记 TTL（秒）：1 天 */
    public static final Long SHOW_REMIND_TTL = 86400L;

    /** 候补队列：ZSet，member=userId，score=登记时间（先到先得） */
    public static final String WAITLIST_KEY = KEY_PREFIX + "waitlist:";
    /** 候补人数上限 */
    public static final Long WAITLIST_LIMIT = 500L;
    /** 候补派发预出票记录（Hash：userId / showId） */
    public static final String WAIT_BOOK_KEY = KEY_PREFIX + "wait:book:";
    /** 预出票记录索引：ZSet，member=orderId，score=派发时间戳（对账扫表用） */
    public static final String WAIT_BOOKING_KEY = KEY_PREFIX + "wait:booking";
    /** 预出票记录 TTL（秒） */
    public static final Long WAIT_BOOK_TTL = 600L;
    /** 预出票对账超时（毫秒）：超时仍无订单则撤销预扣并重新派发 */
    public static final Long WAIT_BOOK_TIMEOUT_MS = 60000L;
}