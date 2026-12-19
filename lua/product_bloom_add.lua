-- 先续期，再把每个偏移位置的 bit 置 1
redis.call('EXPIRE', KEYS[1], ARGV[1])
for i = 2, #ARGV do
    redis.call('SETBIT', KEYS[1], ARGV[i], 1)
end
return {1}
