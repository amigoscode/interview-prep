-- Fixed window counter, in one atomic step.
--
-- KEYS[1]  the counter for one subject and one window, e.g. ratelimit:fixed:key-a:1767268800
-- ARGV[1]  the window length in seconds
--
-- Returns the count after this request.
--
-- Redis runs a script as one command: nothing else runs in between, and if the client dies the
-- script still runs to the end. So the counter never exists without a TTL.
local count = redis.call('INCR', KEYS[1])
if count == 1 then
  redis.call('EXPIRE', KEYS[1], ARGV[1])
end
return count
