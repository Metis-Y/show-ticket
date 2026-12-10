-- 抢票预扣的幂等回补：抢「已回补」标记，抢到才执行「库存 +1、释放一人一票占位」
-- KEYS[1] = 幂等标记 key（compensate:{orderId}）
-- KEYS[2] = 库存 key（ticket:stock:{showId}）
-- KEYS[3] = 一人一票占位 key（ticket:order:{showId}）
-- ARGV[1] = userId  ARGV[2] = 标记 TTL（秒）  ARGV[3] = 补偿来源
-- ARGV[4] = 已提交订单的回补截止时间（毫秒时间戳）
-- 返回 1 = 已回补；0 = 已处理；2 = 库存缓存缺失，已释放占位
local committed = ARGV[3] == 'committed'
if committed then
    local now = redis.call('time')
    if now[1] * 1000 + math.floor(now[2] / 1000) >= tonumber(ARGV[4]) then
        return redis.error_reply('Stock release expired')
    end
    if redis.call('exists', KEYS[1]) == 1 then
        return 0
    end
    local orders_type = redis.call('type', KEYS[3]).ok
    if orders_type ~= 'none' and orders_type ~= 'set' then
        return redis.error_reply('Invalid ticket reservation key type')
    end
end
if redis.call('set', KEYS[1], '1', 'NX', 'EX', tonumber(ARGV[2])) == false then
    return 0
end
if committed and redis.call('exists', KEYS[2]) == 0 then
    redis.call('srem', KEYS[3], ARGV[1])
    return 2
end
local updated = redis.pcall('incr', KEYS[2])
if type(updated) == 'table' then
    redis.call('del', KEYS[1])
    return updated
end
redis.call('srem', KEYS[3], ARGV[1])
return 1
