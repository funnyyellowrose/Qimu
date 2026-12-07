-- 冻结后按目标状态重放最后一个未应用项。每次接收都检查尾部，因此至多一项。
local rows = redis.call('XREVRANGE', KEYS[1], '+', '-', 'COUNT', 1)
if redis.call('GET', KEYS[6]) ~= string.match(redis.call('INFO','server'), 'run_id:([%x]+)') then return 'FROZEN' end
if #rows == 0 then return 'EMPTY' end
local id = rows[1][1]
if redis.call('GET', KEYS[2]) == id then return 'OK' end
local fields = {}
for i = 1, #rows[1][2], 2 do fields[rows[1][2][i]] = rows[1][2][i+1] end
if fields.prev ~= redis.call('GET', KEYS[2]) or fields.article ~= ARGV[1]
    or fields.user ~= ARGV[2] or fields.request ~= ARGV[3]
    or fields.gen ~= redis.call('GET', KEYS[5]) then return 'FROZEN' end
if fields.state == '1' then redis.call('SADD', KEYS[3], fields.user)
else redis.call('SREM', KEYS[3], fields.user) end
local click = string.sub(fields.request, 1, 13)
local expires = tonumber(click) + tonumber(ARGV[4])
redis.call('SET', KEYS[7], click, 'PXAT', expires)
redis.call('SET', KEYS[4], fields.state .. ':' .. id, 'PXAT', expires)
redis.call('SET', KEYS[2], id)
return 'OK'
