-- 不是我的锁（或已过期被别人抢走）：不动
if redis.call('HEXISTS', KEYS[1], ARGV[1]) == 0 then
    return 0
end
local remain = redis.call('HINCRBY', KEYS[1], ARGV[1], -1)
-- 重入次数减到 0，才真正删除这把锁
if remain <= 0 then
    redis.call('DEL', KEYS[1])
end
return remain
