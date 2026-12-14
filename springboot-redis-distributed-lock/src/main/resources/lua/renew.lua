-- 看门狗续期。只有令牌还是自己的才延长，否则说明锁已经过期并被别人拿走，继续 PEXPIRE 会把别人的租约越续越长。
-- KEYS[1] 锁 key
-- ARGV[1] 持有者令牌
-- ARGV[2] 新的租约毫秒
-- 返回：1 已续期；0 锁不在或令牌不匹配

local ttl = tonumber(ARGV[2])
if ttl == nil or ttl <= 0 then
    return 0
end

local current = redis.call('HGET', KEYS[1], 'token')
if current == ARGV[1] then
    redis.call('PEXPIRE', KEYS[1], ttl)
    return 1
end

return 0
