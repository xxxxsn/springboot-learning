-- 释放锁。只允许令牌相同的持有者改这个 key，避免租约到期后把别人刚拿到的锁删掉。
-- KEYS[1] 锁 key
-- ARGV[1] 持有者令牌
-- ARGV[2] 重入未清零时续上的租约毫秒
-- 返回：1 完全释放并删除；2 重入次数减一但仍持有；0 key 已经不在；-1 令牌不是持有者
--
-- 不能用 DEL。DEL 不看令牌，会把别人的锁一起删掉，临界区就重叠了。

local current = redis.call('HGET', KEYS[1], 'token')
if current == false then
    return 0
end

if current ~= ARGV[1] then
    return -1
end

local count = tonumber(redis.call('HINCRBY', KEYS[1], 'count', -1))
if count == nil or count <= 0 then
    redis.call('DEL', KEYS[1])
    return 1
end

-- 还在重入里。HINCRBY 不会延长 key 的过期时间，这里按剩余业务把租约补上。
local ttl = tonumber(ARGV[2])
if ttl ~= nil and ttl > 0 then
    redis.call('PEXPIRE', KEYS[1], ttl)
end
return 2
