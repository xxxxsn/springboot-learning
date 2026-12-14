-- 固定窗口：INCR + PEXPIRE 放在同一次 EVAL 里，避免两次往返把额度打穿。
-- 返回 allowed|remaining|resetMs。窗口从第一笔请求起算，到期整窗清零。
local limit = tonumber(ARGV[1])
local window = tonumber(ARGV[2])
local current = redis.call('INCR', KEYS[1])
if current == 1 then
    redis.call('PEXPIRE', KEYS[1], window)
end
local ttl = redis.call('PTTL', KEYS[1])
if ttl < 0 then
    redis.call('PEXPIRE', KEYS[1], window)
    ttl = window
end
local allowed = 0
if current <= limit then
    allowed = 1
end
local remaining = limit - current
if remaining < 0 then
    remaining = 0
end
return string.format('%d|%d|%d', allowed, remaining, ttl)
