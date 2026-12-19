local key = KEYS[1]
local ttl = tonumber(ARGV[1])
-- 逐个加入成员，累加「真正新增」的数量（已存在的成员 SADD 返回 0）
local added = 0
for i = 2, #ARGV do
    added = added + redis.call('SADD', key, ARGV[i])
end
-- 写完统一刷新过期时间，避免留下不带 TTL 的 key
redis.call('EXPIRE', key, ttl)
return added
