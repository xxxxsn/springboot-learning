-- 令牌桶：容量按毫令牌（1 令牌 = 1000）存成整数，避免 Lua 浮点把临界值判歪。
-- 匀速补充，闲置最多补满容量。返回 allowed|remaining|resetMs。
local capacity = tonumber(ARGV[1])
local windowMs = tonumber(ARGV[2])
local now = tonumber(ARGV[3])
local ttlSec = tonumber(ARGV[4])
local scale = 1000
local capacityUnits = capacity * scale
local data = redis.call('HMGET', KEYS[1], 'tokens', 'ts')
local tokens = tonumber(data[1])
local ts = tonumber(data[2])
if tokens == nil then
    tokens = capacityUnits
    ts = now
end
local elapsed = now - ts
if elapsed < 0 then
    elapsed = 0
end
local filled = math.floor(tokens + elapsed * capacityUnits / windowMs)
if filled > capacityUnits then
    filled = capacityUnits
end
local allowed = 0
local retry = 0
if filled >= scale then
    filled = filled - scale
    allowed = 1
else
    local deficit = scale - filled
    retry = math.ceil(deficit * windowMs / capacityUnits)
end
redis.call('HSET', KEYS[1], 'tokens', filled, 'ts', now)
redis.call('EXPIRE', KEYS[1], ttlSec)
local remaining = math.floor(filled / scale)
return string.format('%d|%d|%d', allowed, remaining, retry)
