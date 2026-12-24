package com.ImJhoon.placeDiary.domain.auth.repository;

import java.time.Instant;
import java.util.List;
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

    // 세션과 해시 조회용 키를 함께 등록하고 두 키의 만료 시각을 밀리초 단위로 일치시킨다.
    private static final RedisScript<Long> REGISTER = RedisScript.of("""
            redis.call('SET', KEYS[1], ARGV[1], 'PXAT', ARGV[3])
            redis.call('SET', KEYS[2], ARGV[2], 'PXAT', ARGV[3])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;

    public void register(UUID userId, UUID sessionId, String refreshHash, Instant absoluteExpiresAt,
            Instant refreshExpiresAt) {
        if (!refreshExpiresAt.isAfter(Instant.now()) || refreshExpiresAt.isAfter(absoluteExpiresAt)) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }

        String sessionKey = "auth:session:" + sessionId;
        String refreshKey = "auth:refresh:" + refreshHash;
        // Redis TTL은 비활동 시 먼저 만료될 수 있어 절대 만료 시각을 별도로 보존한다.
        String state = userId + ":" + refreshHash + ":" + absoluteExpiresAt.toEpochMilli();
        Long result = redis.execute(REGISTER, List.of(sessionKey, refreshKey), state, sessionId.toString(),
                Long.toString(refreshExpiresAt.toEpochMilli()));
        if (!Long.valueOf(1).equals(result)) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
    }
}
