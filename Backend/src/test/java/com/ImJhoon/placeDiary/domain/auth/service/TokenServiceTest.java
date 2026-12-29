package com.ImJhoon.placeDiary.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.SplittableRandom;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TokenServiceTest {

    private static final long EXPIRY_SEED = 30311L;

    @ParameterizedTest
    @CsvSource({"0,14", "15,14", "16,14", "17,13", "30,0"})
    void refreshLifetimeIsCappedAtOriginalSessionExpiry(int elapsedDays, int remainingDays) {
        Instant login = Instant.parse("2026-01-01T00:00:00Z");
        Instant issuedAt = login.plus(Duration.ofDays(elapsedDays));
        Instant absoluteExpiry = login.plus(Duration.ofDays(30));

        Instant expiry = TokenService.refreshExpiresAt(issuedAt, absoluteExpiry);

        assertThat(Duration.between(issuedAt, expiry)).isEqualTo(Duration.ofDays(remainingDays));
    }

    @Test
    void generatedRenewalTimesAlwaysUseTheEarlierDeadline() {
        Instant login = Instant.parse("2026-01-01T00:00:00Z");
        Instant absoluteExpiry = login.plus(30, ChronoUnit.DAYS);
        Instant crossover = login.plus(16, ChronoUnit.DAYS);
        var random = new SplittableRandom(EXPIRY_SEED);
        long sessionMillis = Duration.ofDays(30).toMillis();

        for (int trial = 0; trial < 512; trial++) {
            Instant renewal = login.plusMillis(random.nextLong(sessionMillis));
            assertEarlierExpiry(renewal, absoluteExpiry);
        }
        assertEarlierExpiry(crossover.minusMillis(1), absoluteExpiry);
        assertEarlierExpiry(crossover, absoluteExpiry);
        assertEarlierExpiry(crossover.plusMillis(1), absoluteExpiry);

        Instant firstRenewal = login.plus(12, ChronoUnit.DAYS);
        Instant secondRenewal = login.plus(24, ChronoUnit.DAYS);
        Instant firstExpiry = TokenService.refreshExpiresAt(firstRenewal, absoluteExpiry);
        assertThat(firstExpiry).isEqualTo(firstRenewal.plus(14, ChronoUnit.DAYS)).isAfter(secondRenewal);
        assertThat(TokenService.refreshExpiresAt(secondRenewal, absoluteExpiry))
                .isEqualTo(secondRenewal.plus(6, ChronoUnit.DAYS));
    }

    private static void assertEarlierExpiry(Instant renewal, Instant absoluteExpiry) {
        Instant idleExpiry = renewal.plus(14, ChronoUnit.DAYS);
        assertThat(TokenService.refreshExpiresAt(renewal, absoluteExpiry))
                .as("seed=%s renewal=%s absoluteExpiry=%s", EXPIRY_SEED, renewal, absoluteExpiry)
                .isIn(idleExpiry, absoluteExpiry).isBeforeOrEqualTo(idleExpiry).isBeforeOrEqualTo(absoluteExpiry);
    }
}
