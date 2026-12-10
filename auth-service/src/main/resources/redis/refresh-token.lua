-- KEYS[1] presented record, KEYS[2] presented grace pair
-- ARGV: mode, recordPrefix, familyPrefix, now, graceMs, [newHash, idleMs, maxMs, payload]
local mode = ARGV[1]
local recordPrefix = ARGV[2]
local familyPrefix = ARGV[3]
local nowText = ARGV[4]
local now = tonumber(nowText)
local grace = tonumber(ARGV[5])

local r = redis.call('HMGET', KEYS[1], 'userId', 'familyId', 'generation', 'familyStartedAt', 'expiresAt', 'rotatedAt', 'successorHash')
if not r[1] or not r[2] or not r[4] or not r[5] then
  return {'INVALID'}
end
local familyKey = familyPrefix .. r[2]
local family = redis.call('HMGET', familyKey, 'currentHash', 'expiresAt')
if not family[1] or not family[2] or tonumber(family[2]) <= now or tonumber(r[5]) <= now then
  return {'INVALID'}
end
local generation = r[3] or ''

if r[6] then
  local payload = redis.call('GET', KEYS[2])
  -- A rotated token is only a parallel-tab retry while its successor is still the family's current token.
  if payload and family[1] == r[7] and now - tonumber(r[6]) <= grace then
    local successorExpiresAt = redis.call('HGET', recordPrefix .. r[7], 'expiresAt')
    if successorExpiresAt then
      return {'GRACE', r[1], r[2], generation, r[4], r[5], payload, successorExpiresAt}
    end
  end
  redis.call('DEL', familyKey)
  return {'REUSED', r[1], r[2], generation, r[4], r[5]}
end

if family[1] ~= string.sub(KEYS[1], string.len(recordPrefix) + 1) then
  redis.call('DEL', familyKey)
  return {'REUSED', r[1], r[2], generation, r[4], r[5]}
end

if mode == 'inspect' then
  return {'VALID', r[1], r[2], generation, r[4], r[5]}
end

local newHash = ARGV[6]
local idle = tonumber(ARGV[7])
local familyEnd = tonumber(r[4]) + tonumber(ARGV[8])
local newExpiresAt = math.min(now + idle, familyEnd)
if newExpiresAt <= now then
  return {'INVALID'}
end
local newExpiresText = string.format('%d', newExpiresAt)
local newKey = recordPrefix .. newHash

redis.call('HSET', KEYS[1], 'rotatedAt', nowText, 'successorHash', newHash)
redis.call('PEXPIRE', KEYS[1], math.max(tonumber(r[5]) - now, 1) + grace)
redis.call('SET', KEYS[2], ARGV[9], 'PX', grace)
redis.call('HSET', newKey, 'userId', r[1], 'familyId', r[2], 'generation', generation,
  'familyStartedAt', r[4], 'expiresAt', newExpiresText)
redis.call('PEXPIRE', newKey, newExpiresAt - now)
redis.call('HSET', familyKey, 'currentHash', newHash)
return {'ROTATED', r[1], r[2], generation, r[4], r[5], newExpiresText}
