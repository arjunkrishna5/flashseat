-- Atomically delete a seat hold ONLY if the caller still owns it.
-- KEYS[1] = seat:{eventId}:{seatId}
-- ARGV[1] = {userId}:{holdToken}
if redis.call("get", KEYS[1]) == ARGV[1] then
    return redis.call("del", KEYS[1])
else
    return 0
end
