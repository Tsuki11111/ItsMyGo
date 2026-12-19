local key = KEYS[1]
local ttl = tonumber(ARGV[1])
-- 每个参数是一个「第几天 - 1」的 bit 偏移，逐个置 1
for i = 2, #ARGV do
    redis.call('SETBIT', key, tonumber(ARGV[i]), 1)
end
-- 写完再刷新过期时间，保证 key 不会永不过期
redis.call('EXPIRE', key, ttl)
return #ARGV - 1
