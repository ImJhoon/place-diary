package com.ImJhoon.placeDiary.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.test.context.ActiveProfiles;

import com.ImJhoon.placeDiary.domain.auth.repository.TokenStateRepository.RotatedSession;

@SpringBootTest
@ActiveProfiles("test")
class TokenStateRepositoryIntegrationTest {

    private static final long SESSION_SEED = 30420L;
    private static final RedisScript<Long> EXPIRES_AT = RedisScript.of("return redis.call('PEXPIRETIME', KEYS[1])",
            Long.class);

    private final StringRedisTemplate redis;
    private final TokenStateRepository tokenStates;

    @Autowired
    TokenStateRepositoryIntegrationTest(StringRedisTemplate redis, TokenStateRepository tokenStates) {
        this.redis = redis;
        this.tokenStates = tokenStates;
    }

    @Test
    void retiredTokenHashesRemainLinkedUntilAbsoluteExpiryAcrossSessionExtensions() {
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        String firstHash = UUID.randomUUID().toString();
        String secondHash = UUID.randomUUID().toString();
        String thirdHash = UUID.randomUUID().toString();
        String sessionKey = "auth:session:" + sessionId;
        String firstKey = "auth:refresh:" + firstHash;
        String secondKey = "auth:refresh:" + secondHash;
        String thirdKey = "auth:refresh:" + thirdHash;

        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant absoluteExpiry = now.plus(30, ChronoUnit.DAYS);
        Instant firstExpiry = now.plus(14, ChronoUnit.DAYS);
        Instant secondExpiry = now.plus(20, ChronoUnit.DAYS);
        Instant thirdIdleExpiry = now.plus(31, ChronoUnit.DAYS);

        try {
            tokenStates.register(userId, sessionId, firstHash, absoluteExpiry, firstExpiry);
            assertThat(redis.execute(EXPIRES_AT, List.of(firstKey))).isEqualTo(firstExpiry.toEpochMilli());

            assertThat(tokenStates.rotate(firstHash, secondHash, secondExpiry))
                    .contains(new RotatedSession(userId, secondExpiry));
            assertThat(redis.execute(EXPIRES_AT, List.of(secondKey))).isEqualTo(secondExpiry.toEpochMilli());

            assertThat(tokenStates.rotate(secondHash, thirdHash, thirdIdleExpiry))
                    .contains(new RotatedSession(userId, absoluteExpiry));

            assertThat(redis.opsForValue().multiGet(List.of(firstKey, secondKey, thirdKey)))
                    .containsExactly(sessionId.toString(), sessionId.toString(), sessionId.toString());
            assertThat(redis.opsForValue().get(sessionKey))
                    .isEqualTo(userId + ":" + thirdHash + ":" + absoluteExpiry.toEpochMilli());
            assertThat(redis.execute(EXPIRES_AT, List.of(firstKey))).isEqualTo(absoluteExpiry.toEpochMilli());
            assertThat(redis.execute(EXPIRES_AT, List.of(secondKey))).isEqualTo(absoluteExpiry.toEpochMilli());
            assertThat(redis.execute(EXPIRES_AT, List.of(thirdKey))).isEqualTo(absoluteExpiry.toEpochMilli());
            assertThat(redis.execute(EXPIRES_AT, List.of(sessionKey))).isEqualTo(absoluteExpiry.toEpochMilli());
        } finally {
            redis.delete(List.of(sessionKey, firstKey, secondKey, thirdKey));
        }
    }

    @Test
    void oneConcurrentRotationSucceedsAndReuseRevokesItsReplacement() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        String currentHash = UUID.randomUUID().toString();
        String nextHashA = UUID.randomUUID().toString();
        String nextHashB = UUID.randomUUID().toString();
        String sessionKey = "auth:session:" + sessionId;
        String currentKey = "auth:refresh:" + currentHash;
        String nextKeyA = "auth:refresh:" + nextHashA;
        String nextKeyB = "auth:refresh:" + nextHashB;
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant absoluteExpiry = now.plus(30, ChronoUnit.DAYS);
        Instant idleExpiry = now.plus(14, ChronoUnit.DAYS);
        var executor = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);

        try {
            tokenStates.register(userId, sessionId, currentHash, absoluteExpiry, idleExpiry);
            var first = executor.submit(() -> {
                start.await();
                return tokenStates.rotate(currentHash, nextHashA, idleExpiry);
            });
            var second = executor.submit(() -> {
                start.await();
                return tokenStates.rotate(currentHash, nextHashB, idleExpiry);
            });
            start.countDown();

            var firstResult = first.get(5, TimeUnit.SECONDS);
            var secondResult = second.get(5, TimeUnit.SECONDS);
            assertThat(firstResult.isPresent()).isNotEqualTo(secondResult.isPresent());
            var winner = firstResult.or(() -> secondResult);
            assertThat(winner).contains(new RotatedSession(userId, idleExpiry));
            String winningHash = firstResult.isPresent() ? nextHashA : nextHashB;
            String losingHash = firstResult.isPresent() ? nextHashB : nextHashA;
            String losingKey = firstResult.isPresent() ? nextKeyB : nextKeyA;

            assertThat(redis.hasKey(sessionKey)).isFalse();
            assertThat(tokenStates.rotate(winningHash, losingHash, idleExpiry)).isEmpty();
            assertThat(redis.hasKey(losingKey)).isFalse();
        } finally {
            executor.shutdownNow();
            redis.delete(List.of(sessionKey, currentKey, nextKeyA, nextKeyB));
        }
    }

    @Test
    void reusedHashRevokesOnlyItsOwnSession() {
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        UUID otherSessionId = UUID.randomUUID();
        String originalHash = UUID.randomUUID().toString();
        String latestHash = UUID.randomUUID().toString();
        String otherHash = UUID.randomUUID().toString();
        String nextHash = UUID.randomUUID().toString();
        String sessionKey = "auth:session:" + sessionId;
        String otherSessionKey = "auth:session:" + otherSessionId;

        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant idleExpiry = now.plus(14, ChronoUnit.DAYS);
        Instant absoluteExpiry = now.plus(30, ChronoUnit.DAYS);

        try {
            tokenStates.register(userId, sessionId, originalHash, absoluteExpiry, idleExpiry);
            tokenStates.register(userId, otherSessionId, otherHash, absoluteExpiry, idleExpiry);
            assertThat(tokenStates.rotate(originalHash, latestHash, idleExpiry))
                    .contains(new RotatedSession(userId, idleExpiry));

            assertThat(tokenStates.rotate(originalHash, nextHash, idleExpiry)).isEmpty();
            assertThat(redis.hasKey(sessionKey)).isFalse();
            assertThat(tokenStates.rotate(latestHash, nextHash, idleExpiry)).isEmpty();
            assertThat(redis.hasKey("auth:refresh:" + nextHash)).isFalse();

            assertThat(tokenStates.rotate(otherHash, nextHash, idleExpiry))
                    .contains(new RotatedSession(userId, idleExpiry));
            assertThat(redis.opsForValue().get("auth:refresh:" + nextHash)).isEqualTo(otherSessionId.toString());
        } finally {
            redis.delete(List.of(sessionKey, otherSessionKey, "auth:refresh:" + originalHash,
                    "auth:refresh:" + latestHash, "auth:refresh:" + otherHash, "auth:refresh:" + nextHash));
        }
    }

    @Test
    void generatedRotationAndReplaySequencesPreserveSessionIsolation() {
        var random = new SplittableRandom(SESSION_SEED);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant idleExpiry = now.plus(14, ChronoUnit.DAYS);
        Instant absoluteExpiry = now.plus(30, ChronoUnit.DAYS);

        for (int trial = 0; trial < 24; trial++) {
            UUID userId = UUID.randomUUID();
            List<UUID> sessionIds = List.of(UUID.randomUUID(), UUID.randomUUID());
            List<List<String>> histories = List.of(new ArrayList<>(), new ArrayList<>());
            List<String> keys = new ArrayList<>();
            try {
                for (int session = 0; session < sessionIds.size(); session++) {
                    UUID sessionId = sessionIds.get(session);
                    keys.add("auth:session:" + sessionId);
                    String initialHash = newHash(keys);
                    tokenStates.register(userId, sessionId, initialHash, absoluteExpiry, idleExpiry);
                    histories.get(session).add(initialHash);
                }
                int rotations = random.nextInt(3, 11);
                for (int step = 0; step < rotations; step++) {
                    int session = step < 2 ? step : random.nextInt(2);
                    List<String> history = histories.get(session);
                    String nextHash = newHash(keys);
                    assertThat(tokenStates.rotate(history.get(history.size() - 1), nextHash, idleExpiry))
                            .as("seed=%s trial=%s step=%s session=%s", SESSION_SEED, trial, step, session)
                            .contains(new RotatedSession(userId, idleExpiry));
                    history.add(nextHash);
                }

                int replayedSession = random.nextInt(2);
                List<String> replayedHistory = histories.get(replayedSession);
                int replayIndex = random.nextInt(replayedHistory.size() - 1);
                String rejectedNextHash = newHash(keys);
                assertThat(tokenStates.rotate(replayedHistory.get(replayIndex), rejectedNextHash, idleExpiry))
                        .as("seed=%s trial=%s session=%s replayIndex=%s", SESSION_SEED, trial, replayedSession,
                                replayIndex)
                        .isEmpty();
                assertThat(tokenStates.rotate(replayedHistory.get(replayedHistory.size() - 1), rejectedNextHash,
                        idleExpiry)).as("seed=%s trial=%s revoked session=%s", SESSION_SEED, trial, replayedSession)
                        .isEmpty();
                assertThat(redis.hasKey("auth:refresh:" + rejectedNextHash)).isFalse();

                List<String> survivingHistory = histories.get(1 - replayedSession);
                assertThat(tokenStates.rotate(survivingHistory.get(survivingHistory.size() - 1), newHash(keys),
                        idleExpiry))
                        .as("seed=%s trial=%s surviving session=%s", SESSION_SEED, trial, 1 - replayedSession)
                        .contains(new RotatedSession(userId, idleExpiry));
            } finally {
                redis.delete(keys);
            }
        }
    }

    private static String newHash(List<String> redisKeys) {
        String hash = UUID.randomUUID().toString();
        redisKeys.add("auth:refresh:" + hash);
        return hash;
    }

    @Test
    void hashWithoutALiveSessionCannotRegisterAReplacement() {
        UUID sessionId = UUID.randomUUID();
        String currentHash = UUID.randomUUID().toString();
        String nextHash = UUID.randomUUID().toString();
        String sessionKey = "auth:session:" + sessionId;
        String currentKey = "auth:refresh:" + currentHash;
        String nextKey = "auth:refresh:" + nextHash;
        Instant now = Instant.now();
        Instant idleExpiry = now.plus(14, ChronoUnit.DAYS);

        try {
            tokenStates.register(UUID.randomUUID(), sessionId, currentHash, now.plus(30, ChronoUnit.DAYS), idleExpiry);
            redis.delete(sessionKey);

            assertThat(redis.hasKey(currentKey)).isTrue();
            assertThat(tokenStates.rotate(currentHash, nextHash, idleExpiry)).isEmpty();
            assertThat(redis.hasKey(nextKey)).isFalse();
        } finally {
            redis.delete(List.of(sessionKey, currentKey, nextKey));
        }
    }
}
