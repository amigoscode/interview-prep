-- Sliding window log: one sorted set entry per served request, scored by its time in milliseconds.
--
-- KEYS[1]  the log, e.g. ratelimit:log:key-a
-- ARGV[1]  limit: requests allowed in any window
-- ARGV[2]  window length in milliseconds
-- ARGV[3]  now, in milliseconds, from the application's clock
-- ARGV[4]  a unique id for this request (two requests in the same millisecond need two entries)
--
-- Returns {allowed (1 or 0), remaining, ms until the oldest entry leaves the window and frees a place}.
local limit = tonumber(ARGV[1])
local window = tonumber(ARGV[2])
local now = tonumber(ARGV[3])

-- Forget every request that is older than one window.
redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now - window)

local count = redis.call('ZCARD', KEYS[1])
local allowed = 0
if count < limit then
  redis.call('ZADD', KEYS[1], now, ARGV[4])
  count = count + 1
  allowed = 1
end
redis.call('PEXPIRE', KEYS[1], window)

local frees_in = window
local oldest = redis.call('ZRANGE', KEYS[1], 0, 0, 'WITHSCORES')
if oldest[2] then
  frees_in = tonumber(oldest[2]) + window - now
end
return {allowed, limit - count, frees_in}
