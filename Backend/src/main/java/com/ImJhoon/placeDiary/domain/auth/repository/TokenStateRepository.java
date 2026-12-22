package com.ImJhoon.placeDiary.domain.auth.repository;

import java.time.Duration;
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

    // 두 토큰 상태를 하나의 Lua 스크립트로 등록해 중간 상태의 조회를 막는다.
    private static final RedisScript<Long> REGISTER = RedisScript.of("""
            redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
            redis.call('SET', KEYS[2], ARGV[1], 'PX', ARGV[3])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;

    public void register(UUID userId, String accessId, String refreshHash, Instant accessExpiresAt,
            Instant refreshExpiresAt) {
        // Redis TTL은 발급 시각부터 경과한 시간을 제외한 실제 잔여시간이다.
        Instant now = Instant.now();
        long accessTtl = Duration.between(now, accessExpiresAt).toMillis();
        long refreshTtl = Duration.between(now, refreshExpiresAt).toMillis();
        if (accessTtl <= 0 || refreshTtl <= 0) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }

        String accessKey = "auth:access:" + accessId;
        String refreshKey = "auth:refresh:" + refreshHash;
        // 두 키에서 같은 로그인 사용자와 상대 토큰을 조회할 수 있게 한다.
        String state = userId + ":" + accessId + ":" + refreshHash;
        Long result = redis.execute(REGISTER, List.of(accessKey, refreshKey), state, Long.toString(accessTtl),
                Long.toString(refreshTtl));
        if (!Long.valueOf(1).equals(result)) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
    }
}
