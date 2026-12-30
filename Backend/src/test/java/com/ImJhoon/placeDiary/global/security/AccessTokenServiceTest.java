package com.ImJhoon.placeDiary.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class AccessTokenServiceTest {

    @Test
    void acceptsTokenUntilExpirationButRejectsItAtAndAfterExpiration() throws Exception {
        var service = new AccessTokenService("", true);
        var userId = UUID.randomUUID();
        var expiration = Instant.parse("2026-01-01T00:15:00Z");
        String token = service.issue(userId, expiration.minusSeconds(900), expiration);

        assertThat(service.authenticate(token, expiration.minusNanos(1))).contains(userId);
        assertThat(service.authenticate(token, expiration)).isEmpty();
        assertThat(service.authenticate(token, expiration.plusNanos(1))).isEmpty();
    }
}
