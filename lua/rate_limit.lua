-- 本窗口计数 +1
local count = redis.call('INCR', KEYS[1])
-- 如果是本窗口第一个请求，设置窗口过期时间
if count == 1 then
    redis.call('EXPIRE', KEYS[1], ARGV[1])
end
-- 超过配额：返回 0 表示拒绝
if count > tonumber(ARGV[2]) then
    return 0
end
return 1
