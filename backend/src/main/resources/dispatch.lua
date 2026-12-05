-- 候补派发：原子「弹队首 → 预扣库存与占位 → 写预出票记录」
-- KEYS[1] = 候补队列 waitlist:{showId}
-- KEYS[2] = 库存 key ticket:stock:{showId}
-- KEYS[3] = 一人一票占位 Set ticket:order:{showId}
-- KEYS[4] = 预出票记录 wait:book:{orderId}（Hash）
-- KEYS[5] = 预出票索引 wait:booking（ZSet，member=orderId，score=派发毫秒）
-- ARGV[1] = showId  ARGV[2] = 记录 TTL 秒  ARGV[3] = 当前毫秒  ARGV[4] = orderId
-- 返回：派发到的 userId；队空返回 nil
local popped = redis.call('zpopmin', KEYS[1], 1)
if #popped == 0 then
    return nil
end
local userId = popped[1]
-- 与 grab.lua 同方向预扣：库存 -1、占位 +1
redis.call('decr', KEYS[2])
redis.call('sadd', KEYS[3], userId)
-- 预出票记录：落库成功后由对账任务清理；超时无订单则撤销预扣并重新派发
redis.call('hset', KEYS[4], 'userId', userId, 'showId', ARGV[1])
redis.call('expire', KEYS[4], tonumber(ARGV[2]))
redis.call('zadd', KEYS[5], ARGV[3], ARGV[4])
return userId