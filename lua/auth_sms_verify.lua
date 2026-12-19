local cached = redis.call('GET', KEYS[1])
if cached and cached == ARGV[1] then
    redis.call('DEL', KEYS[1])
    redis.call('DEL', KEYS[2])
    return 1
end
local fails = redis.call('INCR', KEYS[2])
redis.call('EXPIRE', KEYS[2], ARGV[2])
if fails >= tonumber(ARGV[3]) then
    redis.call('DEL', KEYS[1])
end
return 0
