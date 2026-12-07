-- 返回扁平记录列表，既接管未确认项，也领取新项。
local claimed = redis.call('XAUTOCLAIM', KEYS[1], ARGV[1], ARGV[2], ARGV[3], ARGV[4], 'COUNT', ARGV[5])
local out = {claimed[1]}
local function append(rows)
    for _, row in ipairs(rows) do
        local fields = {}
        for i = 1, #row[2], 2 do fields[row[2][i]] = row[2][i+1] end
        table.insert(out, table.concat({row[1], fields.prev, fields.gen, fields.user,
            fields.article, fields.author, fields.state, fields.request, fields.delta}, '|'))
    end
end
append(claimed[2])
local room = tonumber(ARGV[5]) - #claimed[2]
if room > 0 then
    local fresh = redis.call('XREADGROUP','GROUP',ARGV[1],ARGV[2],'COUNT',room,'STREAMS',KEYS[1],'>')
    if fresh then append(fresh[1][2]) end
end
return out
