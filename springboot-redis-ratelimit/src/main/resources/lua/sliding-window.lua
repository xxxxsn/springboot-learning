-- 滑动窗口日志：ZSET 的 score 是请求时间，窗外的成员删掉再计数。
-- 只记录放行的请求。返回 allowed|remaining|resetMs。
local limit = tonumber(ARGV[1])
local window = tonumber(ARGV[2])
local now = tonumber(ARGV[3])
local member = ARGV[4]
redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now - window)
local count = redis.call('ZCARD', KEYS[1])
if count >= limit then
    redis.call('PEXPIRE', KEYS[1], window)
    local oldest = redis.call('ZRANGE', KEYS[1], 0, 0, 'WITHSCORES')
    local retry = window
    if oldest[2] ~= nil then
        retry = window - (now - tonumber(oldest[2]))
        if retry < 0 then
            retry = 0
        end
    end
    return string.format('%d|%d|%d', 0, 0, math.floor(retry))
end
redis.call('ZADD', KEYS[1], now, member)
redis.call('PEXPIRE', KEYS[1], window)
local remaining = limit - count - 1
return string.format('%d|%d|%d', 1, remaining, window)
