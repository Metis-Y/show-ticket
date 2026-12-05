-- 候补入队：已持票拒绝、已在队返回原排位、超上限拒绝，否则入队返回排位
-- KEYS[1] = 候补队列 waitlist:{showId}（ZSet）
-- KEYS[2] = 一人一票占位 Set ticket:order:{showId}
-- ARGV[1] = userId  ARGV[2] = 当前毫秒  ARGV[3] = 候补上限
-- 返回：>=1 排位；-1 已持有该场票；0 队满
if redis.call('sismember', KEYS[2], ARGV[1]) == 1 then
    return -1
end
local rank = redis.call('zrank', KEYS[1], ARGV[1])
if rank ~= false then
    return rank + 1
end
if redis.call('zcard', KEYS[1]) >= tonumber(ARGV[3]) then
    return 0
end
redis.call('zadd', KEYS[1], ARGV[2], ARGV[1])
return redis.call('zrank', KEYS[1], ARGV[1]) + 1