-- Token bucket rate limiter
-- KEYS[1] = bucket key
-- ARGV[1] = capacity (max tokens the bucket can hold)
-- ARGV[2] = refill rate (tokens added per second)
-- ARGV[3] = current timestamp in milliseconds
-- ARGV[4] = requested tokens
-- Returns: {allowed (0/1), remaining tokens, wait millis until next token}

local key = KEYS[1]
local capacity = tonumber(ARGV[1])
local refillRate = tonumber(ARGV[2])
local now = tonumber(ARGV[3])
local requested = tonumber(ARGV[4])

local bucket = redis.call('HMGET', key, 'tokens', 'timestamp')
local tokens = tonumber(bucket[1])
local lastRefill = tonumber(bucket[2])

if tokens == nil then
    tokens = capacity
    lastRefill = now
end

-- Refill based on elapsed time
local elapsed = math.max(0, now - lastRefill)
local refilled = elapsed / 1000 * refillRate
tokens = math.min(capacity, tokens + refilled)

local allowed = 0
local waitMillis = 0
if tokens >= requested then
    tokens = tokens - requested
    allowed = 1
else
    local deficit = requested - tokens
    waitMillis = math.ceil(deficit / refillRate * 1000)
end

redis.call('HSET', key, 'tokens', tokens, 'timestamp', now)
-- Expire the bucket after it would naturally refill to full (avoids stale keys)
local ttl = math.ceil(capacity / refillRate) + 1
redis.call('EXPIRE', key, ttl)

return {allowed, math.floor(tokens), waitMillis}
