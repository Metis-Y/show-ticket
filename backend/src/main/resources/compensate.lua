-- 抢票预扣的幂等回补：抢「已回补」标记，抢到才执行「库存 +1、释放一人一票占位」
-- KEYS[1] = 幂等标记 key（compensate:{orderId}）
-- KEYS[2] = 库存 key（ticket:stock:{showId}）
-- KEYS[3] = 一人一票占位 key（ticket:order:{showId}）
-- ARGV[1] = userId  ARGV[2] = 标记 TTL（秒）  ARGV[3] = 补偿来源
-- 返回 1 = 已回补；0 = 已处理；2 = 退票时库存缓存缺失，已释放占位
if redis.call('set', KEYS[1], '1', 'NX', 'EX', tonumber(ARGV[2])) == false then
    return 0
end
if ARGV[3] == 'refund' and redis.call('exists', KEYS[2]) == 0 then
    redis.call('srem', KEYS[3], ARGV[1])
    return 2
end
redis.call('incr', KEYS[2])
redis.call('srem', KEYS[3], ARGV[1])
return 1
