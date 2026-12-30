package com.ImJhoon.placeDiary.domain.auth.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

import com.ImJhoon.placeDiary.global.exception.ApiException;
import com.ImJhoon.placeDiary.global.exception.ErrorCode;

import lombok.RequiredArgsConstructor;

@Repository
@RequiredArgsConstructor
public class TokenStateRepository {

    private static final String SESSION_PREFIX = "auth:session:";
    private static final String REFRESH_PREFIX = "auth:refresh:";

    private static final String SAVE_SESSION = """
            local function saveSession(sessionKey, refreshKey, state, sessionId, expiresAt,
                    previousRefreshKey, absoluteExpiresAt)
                -- 교체된 해시로 세션을 계속 찾을 수 있도록 절대 만료 시각까지 연결을 남긴다.
                if previousRefreshKey then
                    redis.call('PEXPIREAT', previousRefreshKey, absoluteExpiresAt)
                end
                redis.call('SET', sessionKey, state, 'PXAT', expiresAt)
                redis.call('SET', refreshKey, sessionId, 'PXAT', expiresAt)
            end
            """;

    private static final RedisScript<Long> REGISTER = RedisScript.of(SAVE_SESSION + """
            saveSession(KEYS[1], KEYS[2], ARGV[1], ARGV[2], ARGV[3])
            return 1
            """, Long.class);

    private static final RedisScript<String> ROTATE = RedisScript.of(SAVE_SESSION + """
            local sessionKey, nextKey, submittedKey = KEYS[1], KEYS[2], KEYS[3]
            local sessionId, submittedHash, nextHash, idleExpiresAt = ARGV[1], ARGV[2], ARGV[3], ARGV[4]

            -- Java에서 조회한 연결이 토큰 교체 시점에도 유효한지 다시 확인한다.
            if redis.call('GET', submittedKey) ~= sessionId then
                return nil
            end
            local state = redis.call('GET', sessionKey)
            if not state then
                return nil
            end
            local userId, currentHash, absoluteExpiresAt = string.match(state, '^([^:]+):([^:]+):(%d+)$')
            if not userId then
                return redis.error_reply('Invalid stored refresh session')
            end

            local time = redis.call('TIME')
            local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
            local absoluteExpiry = tonumber(absoluteExpiresAt)
            if absoluteExpiry <= now then
                return nil
            end
            if currentHash ~= submittedHash then
                -- 갱신에는 세션 키가 필요하므로 세션을 삭제하면 연결된 모든 토큰이 무효화된다.
                redis.call('DEL', sessionKey)
                return nil
            end
            local expiresAt = math.min(tonumber(idleExpiresAt), absoluteExpiry)
            if expiresAt <= now then
                return nil
            end
            if redis.call('EXISTS', nextKey) ~= 0 then
                return redis.error_reply('Refresh token hash already exists')
            end

            local expiry = string.format('%.0f', expiresAt)
            local nextState = userId .. ':' .. nextHash .. ':' .. absoluteExpiresAt
            saveSession(sessionKey, nextKey, nextState, sessionId, expiry, submittedKey, absoluteExpiresAt)
            return userId .. ':' .. expiry
            """, String.class);

    private static final RedisScript<Long> REVOKE = RedisScript.of("""
            local sessionKey, submittedKey = KEYS[1], KEYS[2]
            if redis.call('GET', submittedKey) ~= ARGV[1] then
                return 0
            end
            -- 갱신이 먼저 완료되어도 이전 해시가 가리키는 세션을 폐기한다.
            return redis.call('DEL', sessionKey)
            """, Long.class);

    private final StringRedisTemplate redis;

    public void register(UUID userId, UUID sessionId, String refreshHash, Instant absoluteExpiresAt,
            Instant refreshExpiresAt) {
        if (!refreshExpiresAt.isAfter(Instant.now()) || refreshExpiresAt.isAfter(absoluteExpiresAt)) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }

        String sessionKey = SESSION_PREFIX + sessionId;
        String refreshKey = REFRESH_PREFIX + refreshHash;
        // Redis TTL은 비활동 시 먼저 만료될 수 있어 절대 만료 시각을 별도로 보존한다.
        String state = userId + ":" + refreshHash + ":" + absoluteExpiresAt.toEpochMilli();
        Long result = redis.execute(REGISTER, List.of(sessionKey, refreshKey), state, sessionId.toString(),
                Long.toString(refreshExpiresAt.toEpochMilli()));
        if (!Long.valueOf(1).equals(result)) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
    }

    public Optional<RotatedSession> rotate(String submittedHash, String nextHash, Instant idleExpiresAt) {
        String submittedKey = REFRESH_PREFIX + submittedHash;
        String sessionId = redis.opsForValue().get(submittedKey);
        if (sessionId == null) {
            return Optional.empty();
        }

        List<String> keys = List.of(SESSION_PREFIX + sessionId, REFRESH_PREFIX + nextHash, submittedKey);
        String result = redis.execute(ROTATE, keys, sessionId, submittedHash, nextHash,
                Long.toString(idleExpiresAt.toEpochMilli()));
        if (result == null) {
            return Optional.empty();
        }

        String[] fields = result.split(":");
        UUID userId = UUID.fromString(fields[0]);
        Instant refreshExpiresAt = Instant.ofEpochMilli(Long.parseLong(fields[1]));
        return Optional.of(new RotatedSession(userId, refreshExpiresAt));
    }

    public void revoke(String submittedHash) {
        String submittedKey = REFRESH_PREFIX + submittedHash;
        String sessionId = redis.opsForValue().get(submittedKey);
        if (sessionId != null) {
            redis.execute(REVOKE, List.of(SESSION_PREFIX + sessionId, submittedKey), sessionId);
        }
    }

    public record RotatedSession(UUID userId, Instant refreshExpiresAt) {
    }
}
