-- 两个余额一起改。脚本结束前，别的命令看不到「钱已扣、还没加上」的中间状态。
-- KEYS[1] 转出账户。
-- KEYS[2] 转入账户。Cluster 下这两个 key 必须落在同一个哈希槽，调用方用相同的 hash tag。
-- ARGV[1] 金额，正整数。
-- 返回：1 成功；0 转出 key 不存在；-1 余额不足；-2 参数非法；-3 转入 key 不存在。
--
-- 转入 key 不存在时故意失败，而不是让 INCRBY 把它创成「只有这次金额」。
-- 创出来会把写错账号伪装成转账成功。

local amount = tonumber(ARGV[1])
if amount == nil or amount <= 0 or amount ~= math.floor(amount) then
    return -2
end

local fromRaw = redis.call('GET', KEYS[1])
if fromRaw == false then
    return 0
end

local toRaw = redis.call('GET', KEYS[2])
if toRaw == false then
    return -3
end

local fromBalance = tonumber(fromRaw)
local toBalance = tonumber(toRaw)
if fromBalance == nil or toBalance == nil or fromBalance ~= math.floor(fromBalance) or toBalance ~= math.floor(toBalance) then
    return -2
end

if fromBalance < amount then
    return -1
end

redis.call('DECRBY', KEYS[1], amount)
redis.call('INCRBY', KEYS[2], amount)
return 1
