-- 同一分区的 Stream 是重放依据。最后推进检查点，读写双方检查尾部。
-- KEYS: stream, applied, membership, receipt, article-generation, persisted, incarnation, latest-click
-- ARGV: generation, user, article, author, desired, request, requestWindowMs, maxBacklog, visibility
if redis.call('GET', KEYS[7]) ~= string.match(redis.call('INFO','server'), 'run_id:([%x]+)') then return {'FROZEN'} end
local tail = redis.call('XREVRANGE', KEYS[1], '+', '-', 'COUNT', 1)
local previous = #tail == 0 and '0-0' or tail[1][1]
if redis.call('GET', KEYS[2]) ~= previous then return {'FROZEN'} end
if redis.call('GET', KEYS[5]) ~= ARGV[1] then return {'FROZEN'} end
local click = string.sub(ARGV[6], 1, 13)
local expires = tonumber(click) + tonumber(ARGV[7])
local now = redis.call('TIME')
if expires <= tonumber(now[1])*1000 + math.floor(tonumber(now[2])/1000) then return {'EXPIRED'} end
local prior = redis.call('GET', KEYS[4])
if prior then
    if string.sub(prior, 1, 1) ~= ARGV[5] then return {'CONFLICT'} end
    return {'OK', string.sub(prior, 3)}
end
local latest = redis.call('GET', KEYS[8])
if latest and click <= latest then return {'STALE'} end
local persisted = redis.call('GET', KEYS[6])
if not persisted then return {'FROZEN'} end
-- Keep the persisted boundary record when trimming. Read at most two entries.
local function offset(row)
    if #row == 0 then return 0 end
    local fields = row[1][2]
    for i = 1, #fields, 2 do
        if fields[i] == 'offset' then return tonumber(fields[i+1]) end
    end
end
local committed = 0
if persisted ~= '0-0' then
    local row = redis.call('XRANGE', KEYS[1], persisted, persisted)
    if #row == 0 then return {'FROZEN'} end
    committed = offset(row)
end
local total = offset(tail)
if not total or not committed or committed > total then return {'FROZEN'} end
if total - committed >= tonumber(ARGV[8]) then return {'BUSY'} end
if ARGV[9] == 'hidden' then return {'HIDDEN'} end
local old = redis.call('SISMEMBER', KEYS[3], ARGV[2])
local delta = tonumber(ARGV[5]) - old
local id = redis.call('XADD', KEYS[1], '*', 'prev', previous, 'gen', ARGV[1],
    'user', ARGV[2], 'article', ARGV[3], 'author', ARGV[4], 'state', ARGV[5],
    'request', ARGV[6], 'delta', tostring(delta), 'offset', tostring(total + 1))
if ARGV[5] == '1' then redis.call('SADD', KEYS[3], ARGV[2])
else redis.call('SREM', KEYS[3], ARGV[2]) end
redis.call('SET', KEYS[8], click, 'PXAT', expires)
redis.call('SET', KEYS[4], ARGV[5] .. ':' .. id, 'PXAT', expires)
redis.call('SET', KEYS[2], id)
return {'OK', id}
