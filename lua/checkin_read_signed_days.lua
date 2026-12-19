local key = KEYS[1]
local days = tonumber(ARGV[1])
local out = {}
-- 从 bit 0（1 号）读到 bit days-1，每天一个 '0' 或 '1'
for i = 0, days - 1 do
    out[i + 1] = tostring(redis.call('GETBIT', key, i))
end
return table.concat(out)
