package com.ImJhoon.placeDiary.global.security;

import java.security.SecureRandom;
import java.text.ParseException;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.ImJhoon.placeDiary.global.exception.ApiException;
import com.ImJhoon.placeDiary.global.exception.ErrorCode;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

@Service
public class AccessTokenService {

    private static final JWSAlgorithm ALGORITHM = JWSAlgorithm.HS256;
    private static final String ISSUER = "place-diary";
    private static final String AUDIENCE = "place-diary-api";
    private static final int MIN_KEY_BYTES = 32;

    private final MACSigner signer;
    private final MACVerifier verifier;

    public AccessTokenService(@Value("${place-diary.auth.jwt-secret:}") String encodedSecret,
            @Value("${place-diary.auth.local-development:false}") boolean localDevelopment) throws JOSEException {
        byte[] key;
        // 로컬에서 생성한 임시 키도 발급과 검증에서 같은 값을 사용한다.
        if (encodedSecret.isBlank() && localDevelopment) {
            key = new byte[MIN_KEY_BYTES];
            new SecureRandom().nextBytes(key);
        } else {
            key = Base64.getDecoder().decode(encodedSecret);
        }
        if (key.length < MIN_KEY_BYTES) {
            throw new IllegalArgumentException("JWT signing key must contain at least 32 random bytes in Base64");
        }
        this.signer = new MACSigner(key);
        this.verifier = new MACVerifier(key);
    }

    public String issue(UUID userId, Instant issuedAt, Instant expiresAt) {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().subject(userId.toString())
                // jti는 JWT 한 개만 식별하고 로그인 세션은 별도 ID를 사용한다.
                .jwtID(UUID.randomUUID().toString()).issuer(ISSUER).audience(AUDIENCE).issueTime(Date.from(issuedAt))
                .expirationTime(Date.from(expiresAt)).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(ALGORITHM), claims);
        try {
            jwt.sign(signer);
        } catch (JOSEException exception) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
        return jwt.serialize();
    }

    public Optional<UUID> authenticate(String token, Instant now) {
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            // Nimbus의 MAC 검증기는 다른 HMAC 알고리즘도 지원하므로 HS256을 먼저 확인한다.
            if (!ALGORITHM.equals(jwt.getHeader().getAlgorithm()) || !jwt.verify(verifier)) {
                return Optional.empty();
            }

            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            Date expiration = claims.getExpirationTime();
            String subject = claims.getSubject();
            if (!ISSUER.equals(claims.getIssuer()) || !claims.getAudience().contains(AUDIENCE) || expiration == null
                    || !expiration.toInstant().isAfter(now) || subject == null) {
                return Optional.empty();
            }

            UUID userId = UUID.fromString(subject);
            // UUID.fromString은 축약된 문자열도 허용하므로 표준 UUID 문자열 형식을 확인한다.
            return userId.toString().equalsIgnoreCase(subject) ? Optional.of(userId) : Optional.empty();
        } catch (ParseException | JOSEException | IllegalArgumentException exception) {
            return Optional.empty();
        }
    }
}
