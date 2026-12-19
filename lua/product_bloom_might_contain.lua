-- 只要有一个 bit 是 0，就说明「一定没加过」
for i = 1, #ARGV do
    if redis.call('GETBIT', KEYS[1], ARGV[i]) == 0 then
        return {0}
    end
end
-- 所有 bit 都是 1：可能加过（布隆过滤器允许小概率误判）
return {1}
