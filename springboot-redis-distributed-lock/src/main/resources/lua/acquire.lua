-- 获取锁。锁是一个 hash：token 是持有者，count 是同一持有者的重入次数。过期时间在 key 上。
-- KEYS[1] 锁 key
-- ARGV[1] 持有者令牌
-- ARGV[2] 租约毫秒
-- 返回：1 新拿到；2 同一令牌重入；0 别人持有；-2 租约不合法
--
-- 不用 SET NX 再单独 EXPIRE：那是两条命令，进程在两条之间死掉会留下没有过期时间的锁。
-- HSET 和 PEXPIRE 放在同一次脚本里，要么一起生效，要么都不生效。

local ttl = tonumber(ARGV[2])
if ttl == nil or ttl <= 0 or ttl ~= math.floor(ttl) then
    return -2
end

local current = redis.call('HGET', KEYS[1], 'token')
if current == false then
    redis.call('HSET', KEYS[1], 'token', ARGV[1], 'count', 1)
    redis.call('PEXPIRE', KEYS[1], ttl)
    return 1
end

if current == ARGV[1] then
    -- 重入只加次数并刷新租约。不换令牌，否则外层解锁对不上。
    redis.call('HINCRBY', KEYS[1], 'count', 1)
    redis.call('PEXPIRE', KEYS[1], ttl)
    return 2
end

return 0
