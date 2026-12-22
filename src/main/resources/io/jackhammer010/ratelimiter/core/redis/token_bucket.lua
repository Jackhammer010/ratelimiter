local key = KEYS[1]
local cost = tonumber(ARGV[1])
local capacity = tonumber(ARGV[2])
local refill_tokens = tonumber(ARGV[3])
local refill_period_us = tonumber(ARGV[4])
local policy = ARGV[5]
local ttl_ms = tonumber(ARGV[6])

local state = redis.call('HMGET', key, 'tokens', 'last_sec', 'last_usec', 'policy')
if state[4] and state[4] ~= policy then
    return 'POLICY_MISMATCH'
end

local now = redis.call('TIME')
local now_sec = tonumber(now[1])
local now_usec = tonumber(now[2])
local tokens = tonumber(state[1])
local last_sec = tonumber(state[2])
local last_usec = tonumber(state[3])

if not tokens then
    tokens = capacity
    last_sec = now_sec
    last_usec = now_usec
else
    local elapsed_us = (now_sec - last_sec) * 1000000 + now_usec - last_usec
    if elapsed_us > 0 then
        tokens = math.min(capacity, tokens + elapsed_us * refill_tokens / refill_period_us)
        last_sec = now_sec
        last_usec = now_usec
    end
end

local allowed = 0
local retry_after_us = 0
if tokens >= cost then
    tokens = tokens - cost
    allowed = 1
else
    retry_after_us = math.ceil((cost - tokens) * refill_period_us / refill_tokens)
    if retry_after_us < 1 then
        retry_after_us = 1
    end
end

local reset_after_us = math.ceil((capacity - tokens) * refill_period_us / refill_tokens)
if reset_after_us < 1 then
    reset_after_us = 1
end

redis.call('HSET', key,
    'tokens', string.format('%.17g', tokens),
    'last_sec', string.format('%.0f', last_sec),
    'last_usec', string.format('%.0f', last_usec),
    'policy', policy)
redis.call('PEXPIRE', key, ttl_ms)

return tostring(allowed) .. ':' .. string.format('%.0f', math.floor(tokens))
    .. ':' .. string.format('%.0f', retry_after_us)
    .. ':' .. string.format('%.0f', reset_after_us)
