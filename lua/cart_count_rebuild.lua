-- 整份重建：先删旧 key，再写入 count、builtAt、各 sku 的数量，最后设置过期时间
local key = KEYS[1]
redis.call('DEL', key)
redis.call('HSET', key, 'count', ARGV[1])
redis.call('HSET', key, 'builtAt', ARGV[2])
-- ARGV[3] 开始是成对的 field/value（sku:1=数量），最后一位是 TTL 秒
for i = 3, #ARGV - 1, 2 do
    redis.call('HSET', key, ARGV[i], ARGV[i + 1])
end
redis.call('EXPIRE', key, tonumber(ARGV[#ARGV]))
return 1
