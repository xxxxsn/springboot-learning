-- 原子扣库存。
-- KEYS[1] 库存 key，值是十进制整数字符串。
-- ARGV[1] 要扣的数量，必须是正整数。
-- 返回整数：1 成功；0 key 不存在；-1 库存不足；-2 参数或当前值不是正整数语义。
--
-- 整段脚本在 Redis 单线程里跑完才会执行别的命令。
-- 如果拆成客户端的 GET 和 DECRBY，两条命令之间别的客户端可以插进来，扣减判断就失效了。

local qty = tonumber(ARGV[1])
if qty == nil or qty <= 0 or qty ~= math.floor(qty) then
    return -2
end

local raw = redis.call('GET', KEYS[1])
-- redis.call 在 key 不存在时返回 false，不是 nil。用 nil 判断会把「没有这件商品」当成 0 继续扣。
if raw == false then
    return 0
end

local stock = tonumber(raw)
if stock == nil or stock ~= math.floor(stock) then
    return -2
end

if stock < qty then
    return -1
end

-- 判断和扣减之间没有客户端往返，所以不会出现两个调用都看到「还够」然后都扣成功。
redis.call('DECRBY', KEYS[1], qty)
return 1
