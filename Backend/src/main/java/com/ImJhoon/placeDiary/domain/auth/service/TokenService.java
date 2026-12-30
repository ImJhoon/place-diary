package com.ImJhoon.placeDiary.domain.auth.service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.ImJhoon.placeDiary.domain.auth.repository.TokenStateRepository;
import com.ImJhoon.placeDiary.domain.auth.repository.TokenStateRepository.RotatedSession;
import com.ImJhoon.placeDiary.global.exception.ApiException;
import com.ImJhoon.placeDiary.global.exception.ErrorCode;
import com.ImJhoon.placeDiary.global.security.AccessTokenService;

@Service
public class TokenService {

    private static final Duration ACCESS_LIFETIME = Duration.ofMinutes(15); // accessToken 만료 시간
    private static final Duration IDLE_TIMEOUT = Duration.ofDays(14);
    private static final Duration SESSION_LIFETIME = Duration.ofDays(30);
    private static final int TOKEN_BYTES = 32;

    private final TokenStateRepository tokenStateRepository;
    private final SecureRandom random = new SecureRandom();
    private final AccessTokenService accessTokens;

    public TokenService(TokenStateRepository tokenStateRepository, AccessTokenService accessTokens) {
        this.tokenStateRepository = tokenStateRepository;
        this.accessTokens = accessTokens;
    }

    public IssuedTokens issue(UUID userId) {
        // JWT 만료 시각을 초 단위로 기록하고 두 토큰의 발급 기준을 통일한다.
        Instant issuedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant accessExpiresAt = issuedAt.plus(ACCESS_LIFETIME);
        Instant absoluteExpiresAt = issuedAt.plus(SESSION_LIFETIME);
        Instant refreshExpiresAt = refreshExpiresAt(issuedAt, absoluteExpiresAt);
        String refreshToken = newRefreshToken();
        String accessToken = accessTokens.issue(userId, issuedAt, accessExpiresAt);

        // 저장소 등록에 실패하면 토큰 발급을 완료하지 않는다.
        tokenStateRepository.register(userId, UUID.randomUUID(), hash(refreshToken), absoluteExpiresAt,
                refreshExpiresAt);
        return new IssuedTokens(accessToken, accessExpiresAt, refreshToken, refreshExpiresAt);
    }

    public IssuedTokens refresh(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED);
        }

        Instant issuedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant accessExpiresAt = issuedAt.plus(ACCESS_LIFETIME);
        String nextRefreshToken = newRefreshToken();
        RotatedSession session = tokenStateRepository
                .rotate(hash(refreshToken), hash(nextRefreshToken), idleExpiresAt(issuedAt))
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));

        String accessToken = accessTokens.issue(session.userId(), issuedAt, accessExpiresAt);
        // Redis에서 적용한 만료 시각을 그대로 반환해 쿠키와 저장 상태의 만료 기준을 맞춘다.
        return new IssuedTokens(accessToken, accessExpiresAt, nextRefreshToken, session.refreshExpiresAt());
    }

    public void revokeSession(String refreshToken) {
        if (refreshToken != null && !refreshToken.isBlank()) {
            tokenStateRepository.revoke(hash(refreshToken));
        }
    }

    static Instant refreshExpiresAt(Instant issuedAt, Instant absoluteExpiresAt) {
        // 갱신해도 최초 로그인 시 정해진 절대 만료 시각은 연장하지 않는다.
        Instant idleExpiry = idleExpiresAt(issuedAt);
        return idleExpiry.isBefore(absoluteExpiresAt) ? idleExpiry : absoluteExpiresAt;
    }

    private static Instant idleExpiresAt(Instant issuedAt) {
        return issuedAt.plus(IDLE_TIMEOUT);
    }

    private String newRefreshToken() {
        // Refresh Token 원문은 쿠키로 전달하고 저장소에는 SHA-256 해시를 사용한다.
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes());
    }

    private byte[] randomBytes() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return bytes;
    }

    private String hash(String token) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
