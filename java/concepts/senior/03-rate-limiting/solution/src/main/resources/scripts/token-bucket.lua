-- Token bucket, in one atomic step.
--
-- KEYS[1]  the bucket, a hash with two fields: tokens and ts (when tokens was last worked out)
-- ARGV[1]  capacity: the most tokens the bucket holds, so the biggest burst
-- ARGV[2]  milliseconds to refill an empty bucket completely
-- ARGV[3]  now, in milliseconds, from the application's clock
--
-- Returns {allowed (1 or 0), whole tokens left, ms until the next whole token drips in}.
local capacity = tonumber(ARGV[1])
local refill_ms = tonumber(ARGV[2])
local now = tonumber(ARGV[3])

local bucket = redis.call('HMGET', KEYS[1], 'tokens', 'ts')
local tokens = tonumber(bucket[1])
local ts = tonumber(bucket[2])
if tokens == nil then
  -- A new client starts with a full bucket.
  tokens = capacity
  ts = now
end

-- Add the tokens that dripped in since last time, but never more than the capacity.
if now > ts then
  tokens = math.min(capacity, tokens + (now - ts) * capacity / refill_ms)
  ts = now
end

local allowed = 0
if tokens >= 1 then
  tokens = tokens - 1
  allowed = 1
end

redis.call('HSET', KEYS[1], 'tokens', tostring(tokens), 'ts', tostring(ts))
-- An untouched bucket is full again after refill_ms: then it can simply be deleted.
redis.call('PEXPIRE', KEYS[1], refill_ms)

local whole = math.floor(tokens)
local next_token = 0
if tokens < capacity then
  next_token = math.ceil((whole + 1 - tokens) * refill_ms / capacity)
end
return {allowed, whole, next_token}
