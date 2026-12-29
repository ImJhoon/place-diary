package com.ImJhoon.placeDiary.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.test.context.ActiveProfiles;

import com.ImJhoon.placeDiary.domain.auth.repository.TokenStateRepository;
import com.ImJhoon.placeDiary.global.exception.ApiException;
import com.ImJhoon.placeDiary.global.exception.ErrorCode;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.SignedJWT;

@SpringBootTest
@ActiveProfiles("test")
class TokenServiceIntegrationTest {

    private static final RedisScript<Long> EXPIRES_AT = RedisScript.of("return redis.call('PEXPIRETIME', KEYS[1])",
            Long.class);

    private final StringRedisTemplate redis;
    private final TokenStateRepository tokenStates;
    private final TokenService tokenService;

    @Autowired
    TokenServiceIntegrationTest(StringRedisTemplate redis, TokenStateRepository tokenStates,
            TokenService tokenService) {
        this.redis = redis;
        this.tokenStates = tokenStates;
        this.tokenService = tokenService;
    }

    @ParameterizedTest
    @ValueSource(ints = {6, 18})
    void refreshKeepsTheUserAndSessionAndReturnsTheExpiryAppliedInRedis(int daysUntilAbsoluteExpiry) throws Exception {
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        String sessionKey = "auth:session:" + sessionId;
        byte[] oldTokenBytes = new byte[32];
        new SecureRandom().nextBytes(oldTokenBytes);
        String oldToken = Base64.getUrlEncoder().withoutPadding().encodeToString(oldTokenBytes);
        String oldHash = hash(oldToken);
        List<String> keys = new ArrayList<>(List.of(sessionKey, "auth:refresh:" + oldHash));

        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant absoluteExpiry = now.plus(daysUntilAbsoluteExpiry, ChronoUnit.DAYS).plusMillis(321);
        try {
            tokenStates.register(userId, sessionId, oldHash, absoluteExpiry, now.plus(1, ChronoUnit.HOURS));
            IssuedTokens tokens = tokenService.refresh(oldToken);
            String newHash = hash(tokens.refreshToken());
            String newKey = "auth:refresh:" + newHash;
            keys.add(newKey);

            assertThat(tokens.refreshToken()).isNotEqualTo(oldToken);
            assertThat(Base64.getUrlDecoder().decode(tokens.refreshToken())).hasSize(32);
            SignedJWT jwt = SignedJWT.parse(tokens.accessToken());
            assertThat(jwt.verify(new MACVerifier(new byte[32]))).isTrue();
            var claims = jwt.getJWTClaimsSet();
            assertThat(claims.getSubject()).isEqualTo(userId.toString());
            Instant issuedAt = claims.getIssueTime().toInstant();
            assertThat(tokens.accessExpiresAt()).isEqualTo(issuedAt.plus(Duration.ofMinutes(15)))
                    .isEqualTo(claims.getExpirationTime().toInstant());

            Instant expectedExpiry = TokenService.refreshExpiresAt(issuedAt, absoluteExpiry);
            assertThat(tokens.refreshExpiresAt()).isEqualTo(expectedExpiry);
            assertThat(redis.opsForValue().get(newKey)).isEqualTo(sessionId.toString());
            assertThat(redis.opsForValue().get(sessionKey))
                    .isEqualTo(userId + ":" + newHash + ":" + absoluteExpiry.toEpochMilli());
            assertThat(redis.execute(EXPIRES_AT, List.of(newKey))).isEqualTo(expectedExpiry.toEpochMilli());
            assertThat(redis.execute(EXPIRES_AT, List.of(sessionKey))).isEqualTo(expectedExpiry.toEpochMilli());
        } finally {
            redis.delete(keys);
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "unknown-refresh-token"})
    void refreshRejectsMissingOrUnknownToken(String refreshToken) {
        assertThatThrownBy(() -> tokenService.refresh(refreshToken)).isInstanceOfSatisfying(ApiException.class,
                exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.UNAUTHENTICATED));
    }

    private static String hash(String refreshToken) throws NoSuchAlgorithmException {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(refreshToken.getBytes(StandardCharsets.US_ASCII));
        return HexFormat.of().formatHex(hash);
    }
}
