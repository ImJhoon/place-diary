package com.ImJhoon.placeDiary.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TokenServiceTest {

    @ParameterizedTest
    @CsvSource({"0,14", "15,14", "16,14", "17,13", "30,0"})
    void refreshLifetimeIsCappedAtOriginalSessionExpiry(int elapsedDays, int remainingDays) {
        Instant login = Instant.parse("2026-01-01T00:00:00Z");
        Instant issuedAt = login.plus(Duration.ofDays(elapsedDays));
        Instant absoluteExpiry = login.plus(Duration.ofDays(30));

        Instant expiry = TokenService.refreshExpiresAt(issuedAt, absoluteExpiry);

        assertThat(Duration.between(issuedAt, expiry)).isEqualTo(Duration.ofDays(remainingDays));
    }
}
