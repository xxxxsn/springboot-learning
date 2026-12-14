-- 比较并设置。GET 到的旧值和随后的 SET 必须在同一次脚本里完成。
-- KEYS[1] 目标 key。
-- ARGV[1] 期望的旧值（字符串原样比较，不做数字转换，避免 "01" 和 "1" 被当成同一个数）。
-- ARGV[2] 要写成的新值。
-- 返回：1 写上了；0 key 不存在；-1 当前值已经不是期望值。

local current = redis.call('GET', KEYS[1])
if current == false then
    return 0
end

if current == ARGV[1] then
    redis.call('SET', KEYS[1], ARGV[2])
    return 1
end

-- 值已经被别人改过。这里不能 SET，否则会把别人的更新盖掉。
return -1
