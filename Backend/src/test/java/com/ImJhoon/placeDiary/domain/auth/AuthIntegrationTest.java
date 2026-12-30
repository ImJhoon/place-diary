package com.ImJhoon.placeDiary.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import com.ImJhoon.placeDiary.domain.auth.repository.TokenStateRepository;
import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@MockitoSpyBean(types = {TokenStateRepository.class, StringRedisTemplate.class})
class AuthIntegrationTest {

    private static final String AUTH = "/api/v1/auth";
    private static final String PASSWORD = "Example!123";
    private static final RedisScript<Long> REDIS_MILLIS = RedisScript.of("""
            local t = redis.call('TIME')
            return tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
            """, Long.class);
    private static final RedisScript<Long> EXPIRES_AT = RedisScript.of("return redis.call('PEXPIRETIME', KEYS[1])",
            Long.class);
    private static final RedisScript<Long> UPDATE_ABSOLUTE_EXPIRY = RedisScript.of("""
            redis.call('SET', KEYS[1], ARGV[1], 'KEEPTTL')
            return 1
            """, Long.class);

    private final MockMvc mvc;
    private final ObjectMapper mapper;
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final StringRedisTemplate redis;
    private final TokenStateRepository tokenStates;
    private final String prefix = "it-" + UUID.randomUUID();
    private final String email = prefix + "@example.com";
    private final Set<String> issuedRedisKeys = ConcurrentHashMap.newKeySet();

    @Autowired
    AuthIntegrationTest(MockMvc mvc, ObjectMapper mapper, JdbcTemplate jdbc, PasswordEncoder passwordEncoder,
            StringRedisTemplate redis, TokenStateRepository tokenStates) {
        this.mvc = mvc;
        this.mapper = mapper;
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.redis = redis;
        this.tokenStates = tokenStates;
    }

    @AfterEach
    void cleanUp() {
        // 폐기된 세션의 해시 조회 키도 각 발급 응답에서 수집한 목록으로 정리한다.
        if (!issuedRedisKeys.isEmpty()) {
            redis.delete(issuedRedisKeys);
        }
        jdbc.update("delete from users where email like ?", prefix + "%");
    }

    @Test
    void swaggerDocumentsCurrentUserCookieAndResponses() throws Exception {
        String operation = "$.paths['/api/v1/auth/me'].get";
        String schema = ".content['application/json'].schema['$ref']";
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".requestBody").doesNotExist())
                .andExpect(jsonPath(operation + ".parameters[*].name")
                        .value(org.hamcrest.Matchers.contains("accessToken")))
                .andExpect(jsonPath(operation + ".parameters[?(@.name == 'accessToken' && @.in == 'cookie' "
                        + "&& @.required == true)]").isNotEmpty())
                .andExpect(
                        jsonPath(operation + ".responses['200']" + schema).value("#/components/schemas/UserResponse"))
                .andExpect(
                        jsonPath(operation + ".responses['401']" + schema).value("#/components/schemas/ErrorResponse"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"algorithm", "signature", "malformed", "missing-issuer", "missing-audience",
            "missing-expiration", "missing-subject", "issuer", "audience", "subject", "short-subject", "expired"})
    void currentUserRejectsInvalidAccessTokens(String defect) throws Exception {
        var claims = new JWTClaimsSet.Builder().issuer("place-diary").audience("place-diary-api")
                .subject(UUID.randomUUID().toString()).expirationTime(Date.from(Instant.now().plusSeconds(60)));
        switch (defect) {
            case "missing-issuer" -> claims.issuer(null);
            case "missing-audience" -> claims.audience((String) null);
            case "missing-expiration" -> claims.expirationTime(null);
            case "missing-subject" -> claims.subject(null);
            case "issuer" -> claims.issuer("another-issuer");
            case "audience" -> claims.audience("another-service");
            case "subject" -> claims.subject("invalid-uuid");
            case "short-subject" -> claims.subject("1-1-1-1-1");
            case "expired" -> claims.expirationTime(Date.from(Instant.now().minusSeconds(60)));
            default -> {
            }
        }
        String rawToken = switch (defect) {
            case "algorithm" -> signAccessToken(claims.build(), JWSAlgorithm.HS384, 48);
            case "malformed" -> "not-a-jwt";
            case "signature" -> {
                String token = signAccessToken(claims.build(), JWSAlgorithm.HS256, 32);
                byte[] signature = SignedJWT.parse(token).getSignature().decode();
                signature[0] ^= 1;
                yield token.substring(0, token.lastIndexOf('.') + 1) + Base64URL.encode(signature);
            }
            default -> signAccessToken(claims.build(), JWSAlgorithm.HS256, 32);
        };

        assertUnauthenticated(mvc.perform(get(AUTH + "/me").cookie(new Cookie("accessToken", rawToken))));
    }

    @Test
    void currentUserAuthenticatesWithoutRedisCalls() throws Exception {
        CsrfSession csrf = csrf();
        register(csrf, email, PASSWORD).andExpect(status().isCreated());
        MvcResult login = login(csrf, email, PASSWORD).andExpect(status().isOk()).andReturn();
        String id = json(login, "$.id");
        clearInvocations(redis, tokenStates);

        mvc.perform(get(AUTH + "/me").cookie(accessCookie(login))).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));

        verifyNoInteractions(redis, tokenStates);
    }

    @Test
    void currentUserUsesOnlyTheTokenFromTheCurrentRequest() throws Exception {
        CsrfSession browser = csrf();
        String secondEmail = prefix + "-second@example.com";
        register(browser, email, PASSWORD).andExpect(status().isCreated());
        register(browser, secondEmail, PASSWORD).andExpect(status().isCreated());
        MvcResult first = login(browser, email, PASSWORD).andExpect(status().isOk()).andReturn();
        MvcResult second = login(csrf(browser.session()), secondEmail, PASSWORD).andExpect(status().isOk()).andReturn();
        String firstId = json(first, "$.id");
        String secondId = json(second, "$.id");
        assertThat(firstId).isNotEqualTo(secondId);

        mvc.perform(get(AUTH + "/me").session(browser.session()).cookie(accessCookie(first))).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(firstId));
        mvc.perform(get(AUTH + "/me").session(browser.session()).cookie(accessCookie(second)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(secondId));
        assertUnauthenticated(mvc.perform(get(AUTH + "/me").session(browser.session())));
    }

    @Test
    void loginWithExpiredAccessTokenAndValidCsrfIssuesFreshCookies() throws Exception {
        CsrfSession csrf = csrf();
        MvcResult account = register(csrf, email, PASSWORD).andExpect(status().isCreated()).andReturn();
        String id = json(account, "$.id");
        Cookie expired = expiredAccessCookie(id);

        MvcResult login = mvc
                .perform(post(AUTH + "/login").session(csrf.session()).header("X-CSRF-TOKEN", csrf.token())
                        .cookie(expired).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("identifier", email, "password", PASSWORD))))
                .andDo(this::rememberIssuedRedisKeys).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id))
                .andReturn();
        Cookie access = accessCookie(login);
        assertThat(access.getValue()).isNotEqualTo(expired.getValue());
        assertThat(refreshCookie(login).getValue()).isNotEmpty();
        mvc.perform(get(AUTH + "/me").cookie(access)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
    }

    @Test
    void swaggerDocumentsRefreshCookiesCsrfAndResponses() throws Exception {
        String operation = "$.paths['/api/v1/auth/refresh'].post";
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".requestBody").doesNotExist())
                .andExpect(jsonPath(operation + ".parameters[?(@.name == 'refreshToken' && @.in == 'cookie' "
                        + "&& @.required == true)]").isNotEmpty())
                .andExpect(jsonPath(operation + ".parameters[?(@.name == 'X-CSRF-TOKEN' && @.in == 'header' "
                        + "&& @.required == true)]").isNotEmpty())
                .andExpect(jsonPath(operation + ".responses['204'].headers['Set-Cookie']").exists())
                .andExpect(jsonPath(operation + ".responses['204'].content").doesNotExist())
                .andExpect(jsonPath(operation + ".responses['401']").exists())
                .andExpect(jsonPath(operation + ".responses['403']").exists())
                .andExpect(jsonPath(operation + ".description")
                        .value(org.hamcrest.Matchers.containsString("후속 요청은 세션을 폐기합니다")));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refreshReplacesCookiesWithMissingOrExpiredAccessToken(boolean sendExpiredAccess) throws Exception {
        CsrfSession beforeLogin = csrf();
        register(beforeLogin, email, PASSWORD).andExpect(status().isCreated());
        MvcResult loginResult = login(beforeLogin, email, PASSWORD).andExpect(status().isOk()).andReturn();
        Cookie originalRefresh = refreshCookie(loginResult);
        CsrfSession afterLogin = csrf(beforeLogin.session());

        // CSRF 검증에 실패한 요청으로는 토큰이 교체되지 않는다.
        mvc.perform(post(AUTH + "/refresh").session(afterLogin.session()).cookie(originalRefresh))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_INVALID"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
        mvc.perform(post(AUTH + "/refresh").session(afterLogin.session()).cookie(originalRefresh).header("X-CSRF-TOKEN",
                "invalid")).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_INVALID"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

        Cookie[] requestCookies = sendExpiredAccess
                ? new Cookie[]{originalRefresh, expiredAccessCookie(json(loginResult, "$.id"))}
                : new Cookie[]{originalRefresh};
        MvcResult result = refresh(afterLogin, requestCookies).andExpect(status().isNoContent())
                .andExpect(content().string("")).andReturn();
        List<String> cookies = result.getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(cookies).hasSize(2);
        assertThat(cookie(cookies, "accessToken")).contains("HttpOnly", "SameSite=Lax", "Secure", "Path=/api/v1;");
        assertThat(cookie(cookies, "refreshToken")).contains("HttpOnly", "SameSite=Lax", "Secure",
                "Path=/api/v1/auth;");
        Cookie newRefresh = refreshCookie(result);
        assertThat(newRefresh.getValue()).isNotEqualTo(originalRefresh.getValue());
        SignedJWT access = SignedJWT.parse(cookieValue(cookie(cookies, "accessToken")));
        assertThat(access.verify(new MACVerifier(new byte[32]))).isTrue();
        JWTClaimsSet claims = access.getJWTClaimsSet();
        assertThat(claims.getSubject()).isEqualTo(json(loginResult, "$.id"));
        assertThat(Duration.between(claims.getIssueTime().toInstant(), claims.getExpirationTime().toInstant()))
                .isEqualTo(Duration.ofMinutes(15));
        SignedJWT loginAccess = SignedJWT.parse(
                cookieValue(cookie(loginResult.getResponse().getHeaders(HttpHeaders.SET_COOKIE), "accessToken")));
        assertThat(claims.getJWTID()).isNotEqualTo(loginAccess.getJWTClaimsSet().getJWTID());

        assertUnauthenticated(refresh(afterLogin, originalRefresh));
        assertUnauthenticated(refresh(afterLogin, newRefresh));
    }

    @Test
    void refreshWithoutCookieReturnsUnauthenticated() throws Exception {
        CsrfSession session = csrf();
        assertUnauthenticated(refresh(session));
        assertUnauthenticated(refresh(session, new Cookie("refreshToken", UUID.randomUUID().toString())));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refreshSucceedsBeforeDeadlineAndIsRejectedAtDeadline(boolean absoluteDeadline) throws Exception {
        CsrfSession beforeLogin = csrf();
        register(beforeLogin, email, PASSWORD).andExpect(status().isCreated());
        MvcResult loginResult = login(beforeLogin, email, PASSWORD).andExpect(status().isOk()).andReturn();
        CsrfSession session = csrf(beforeLogin.session());
        Cookie previous = refreshCookie(loginResult);
        long upcomingDeadline = redisMillis() + 3_000;
        setRefreshDeadline(previous, upcomingDeadline, absoluteDeadline);

        MvcResult result = refresh(session, previous).andExpect(status().isNoContent()).andReturn();
        Cookie replacement = refreshCookie(result);
        String replacementKey = refreshKey(replacement);
        String sessionKey = "auth:session:" + redis.opsForValue().get(replacementKey);
        Long expiry = redis.execute(EXPIRES_AT, List.of(replacementKey));
        assertThat(expiry).isEqualTo(redis.execute(EXPIRES_AT, List.of(sessionKey)));
        if (absoluteDeadline) {
            assertThat(expiry).isEqualTo(upcomingDeadline);
        } else {
            String access = cookieValue(cookie(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE), "accessToken"));
            Instant issuedAt = SignedJWT.parse(access).getJWTClaimsSet().getIssueTime().toInstant();
            assertThat(expiry).isEqualTo(issuedAt.plus(Duration.ofDays(14)).toEpochMilli());
        }
        long maxAge = maxAge(cookie(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE), "refreshToken"));
        long remainingSeconds = Math.max(0, expiry / 1_000 - redisMillis() / 1_000);
        assertThat(maxAge).isBetween(Math.max(0, remainingSeconds - 1), remainingSeconds + 1);

        setRefreshDeadline(replacement, redisMillis(), absoluteDeadline);
        assertUnauthenticated(refresh(session, replacement));
    }

    @Test
    void replayAfterOriginalIdleDeadlineOnlyRevokesTheAssociatedLogin() throws Exception {
        CsrfSession first = csrf();
        register(first, email, PASSWORD).andExpect(status().isCreated());
        Cookie original = refreshCookie(login(first, email, PASSWORD).andExpect(status().isOk()).andReturn());
        CsrfSession second = csrf();
        Cookie independent = refreshCookie(login(second, email, PASSWORD).andExpect(status().isOk()).andReturn());
        CsrfSession renewedFirst = csrf(first.session());
        CsrfSession renewedSecond = csrf(second.session());

        long originalDeadline = redisMillis() + 2_000;
        setRefreshDeadline(original, originalDeadline, false);
        Cookie middle = refreshCookie(refresh(renewedFirst, original).andExpect(status().isNoContent()).andReturn());
        Cookie latest = refreshCookie(refresh(renewedFirst, middle).andExpect(status().isNoContent()).andReturn());
        Thread.sleep(Math.max(0L, originalDeadline - redisMillis() + 10));
        assertThat(redisMillis()).isGreaterThanOrEqualTo(originalDeadline);

        assertUnauthenticated(refresh(renewedFirst, original));
        assertUnauthenticated(refresh(renewedFirst, latest));
        refresh(renewedSecond, independent).andExpect(status().isNoContent());
    }

    @Test
    void concurrentHttpRefreshOnlySucceedsOnceAndRevokesTheReplacement() throws Exception {
        CsrfSession beforeLogin = csrf();
        register(beforeLogin, email, PASSWORD).andExpect(status().isCreated());
        Cookie original = refreshCookie(login(beforeLogin, email, PASSWORD).andExpect(status().isOk()).andReturn());
        CsrfSession session = csrf(beforeLogin.session());
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            var first = executor.submit(() -> {
                ready.countDown();
                start.await();
                return refresh(session, original).andReturn();
            });
            var second = executor.submit(() -> {
                ready.countDown();
                start.await();
                return refresh(session, original).andReturn();
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            MvcResult left = first.get(10, TimeUnit.SECONDS);
            MvcResult right = second.get(10, TimeUnit.SECONDS);
            assertThat(List.of(left.getResponse().getStatus(), right.getResponse().getStatus()))
                    .containsExactlyInAnyOrder(204, 401);
            MvcResult success = left.getResponse().getStatus() == 204 ? left : right;
            MvcResult rejection = success == left ? right : left;
            assertThat(json(rejection, "$.code")).isEqualTo("UNAUTHENTICATED");
            assertUnauthenticated(refresh(session, refreshCookie(success)));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void swaggerDocumentsExecutableAuthOperationsAndCsrfHeader() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("Place Diary API"))
                .andExpect(jsonPath("$.paths['/api/v1/auth/csrf'].get.responses['200']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/csrf'].get.parameters").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/register'].post.parameters[0].name").value("X-CSRF-TOKEN"))
                .andExpect(jsonPath("$.paths['/api/v1/auth/register'].post.parameters[0].in").value("header"))
                .andExpect(jsonPath("$.paths['/api/v1/auth/register'].post.parameters[0].required").value(true))
                .andExpect(jsonPath("$.paths['/api/v1/auth/register'].post.responses['201']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/register'].post.responses['400']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/register'].post.responses['403']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/register'].post.responses['409']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/login'].post.parameters[0].name").value("X-CSRF-TOKEN"))
                .andExpect(jsonPath("$.paths['/api/v1/auth/login'].post.parameters[0].required").value(true))
                .andExpect(
                        jsonPath("$.paths['/api/v1/auth/login'].post.responses['200'].headers['Set-Cookie']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/login'].post.description")
                        .value(org.hamcrest.Matchers.containsString("비활동 14일, 최초 로그인부터 최대 30일")))
                .andExpect(jsonPath("$.paths['/api/v1/auth/login'].post.responses['401']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/login'].post.responses['403']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/login'].post.responses['500']").exists())
                .andExpect(jsonPath("$.components.schemas.RegisterRequest.properties.password.minLength").value(8))
                .andExpect(jsonPath("$.components.schemas.RegisterRequest.properties.password.maxLength").value(64))
                .andExpect(jsonPath("$.components.schemas.RegisterRequest.properties.identifier.example")
                        .value("demo@example.com"));
    }

    @Test
    void registerNormalizesEmailAndStoresSaltedArgon2idWithoutAuthCookies() throws Exception {
        MvcResult result = register(csrf(), "  " + email.toUpperCase(java.util.Locale.ROOT) + "  ", PASSWORD)
                .andExpect(status().isCreated()).andReturn();
        String userId = json(result, "$.id");
        assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
        Map<String, Object> row = jdbc.queryForMap("select * from users where email = ?", email);
        assertThat(row.get("id").toString()).isEqualTo(userId);
        assertThat(row.get("auth_type")).isEqualTo("local");
        assertThat(row.get("provider")).isNull();
        assertThat(row.get("provider_user_id")).isNull();
        String firstHash = (String) row.get("password_hash");
        assertThat(firstHash).startsWith("$argon2id$").contains("m=19456,t=2,p=1").isNotEqualTo(PASSWORD);
        assertThat(passwordEncoder.matches(PASSWORD, firstHash)).isTrue();

        // 동일 비밀번호로 가입해도 무작위 솔트로 서로 다른 해시가 저장되어야 한다.
        String secondEmail = prefix + "-second@example.com";
        register(csrf(), secondEmail, PASSWORD).andExpect(status().isCreated());
        String secondHash = jdbc.queryForObject("select password_hash from users where email = ?", String.class,
                secondEmail);
        assertThat(secondHash).isNotEqualTo(firstHash);
        assertThat(passwordEncoder.matches(PASSWORD, secondHash)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"!!!!!!!!", "~~~~~~~~", "aaaaaaaa", "12345678",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void registerAcceptsPasswordBoundariesAndAnyAllowedCharacterMix(String password) throws Exception {
        register(csrf(), email, password).andExpect(status().isCreated());
        String hash = jdbc.queryForObject("select password_hash from users where email = ?", String.class, email);
        assertThat(passwordEncoder.matches(password, hash)).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"1234567", "1234567 ", "한글12345678", "1234567\t", "1234567\u007f",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void registerRejectsInvalidPasswordWithoutSaving(String password) throws Exception {
        register(csrf(), email, password).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("password"));
        assertThat(userCount()).isZero();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"not-an-email", "  ", "@example.com"})
    void registerRejectsInvalidIdentifierWithoutSaving(String identifier) throws Exception {
        register(csrf(), identifier, PASSWORD).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("identifier"));
        assertThat(userCount()).isZero();
    }

    @Test
    void csrfIsRequiredForBothWritesAndLoginRotatesToken() throws Exception {
        CsrfSession csrf = csrf();
        Set<String> before = redis.keys("auth:*");
        for (String path : List.of("/register", "/login")) {
            for (String header : List.of("", "invalid")) {
                var request = post(AUTH + path).session(csrf.session()).contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(email, PASSWORD));
                if (!header.isEmpty()) {
                    request.header("X-CSRF-TOKEN", header);
                }
                mvc.perform(request).andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("CSRF_INVALID"))
                        .andExpect(jsonPath("$.fieldErrors").isEmpty());
            }
        }
        assertThat(userCount()).isZero();
        assertThat(redis.keys("auth:*")).isEqualTo(before);
        register(csrf, email, PASSWORD).andExpect(status().isCreated());
        login(csrf, email, PASSWORD).andExpect(status().isOk());
        // 로그인 성공 전의 CSRF 토큰으로 다시 요청하면 거절되어야 한다.
        login(csrf, email, PASSWORD).andExpect(status().isForbidden());
        CsrfSession renewed = csrf(csrf.session());
        assertThat(renewed.token()).isNotEqualTo(csrf.token());
        login(renewed, email, PASSWORD).andExpect(status().isOk());
    }

    @Test
    void duplicateLocalAndSocialEmailReturnsConflictAndKeepsExistingAccount() throws Exception {
        register(csrf(), email, PASSWORD).andExpect(status().isCreated());
        Map<String, Object> row = jdbc.queryForMap("select * from users where email = ?", email);
        register(csrf(), " " + email.toUpperCase(java.util.Locale.ROOT), "Different123!")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDENTIFIER_ALREADY_EXISTS"));
        assertThat(jdbc.queryForMap("select * from users where email = ?", email)).isEqualTo(row);

        String social = prefix + "-social@example.com";
        insertSocial(social);
        Map<String, Object> socialRow = jdbc.queryForMap("select * from users where email = ?", social);
        register(csrf(), social.toUpperCase(java.util.Locale.ROOT), PASSWORD).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDENTIFIER_ALREADY_EXISTS"));
        assertThat(jdbc.queryForMap("select * from users where email = ?", social)).isEqualTo(socialRow);
    }

    @Test
    void concurrentRegistrationsCreateOnlyOneAccount() throws Exception {
        CsrfSession first = csrf();
        CsrfSession second = csrf();
        CountDownLatch start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> {
                start.await();
                return register(first, email, PASSWORD).andReturn().getResponse().getStatus();
            });
            var b = pool.submit(() -> {
                start.await();
                return register(second, email.toUpperCase(java.util.Locale.ROOT), PASSWORD).andReturn().getResponse()
                        .getStatus();
            });
            // 각 요청에 독립 세션을 사용하고 같은 시점에 가입을 시도한다.
            start.countDown();
            assertThat(List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS))).containsExactlyInAnyOrder(201,
                    409);
            assertThat(userCount()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void eachLoginCreatesAnIndependentRefreshSessionWithoutStoringAccessToken() throws Exception {
        String id = json(register(csrf(), email, PASSWORD).andExpect(status().isCreated()).andReturn(), "$.id");
        String first = loginAndCheckSession(id);
        String second = loginAndCheckSession(id);
        assertThat(second).isNotEqualTo(first);
        assertThat(redis.hasKey("auth:session:" + first)).isTrue();
    }

    private String loginAndCheckSession(String id) throws Exception {
        Instant before = Instant.now();
        MvcResult result = login(csrf(), " " + email.toUpperCase(java.util.Locale.ROOT), PASSWORD)
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id)).andReturn();

        List<String> cookies = result.getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(cookies).hasSize(2);
        String accessCookie = cookie(cookies, "accessToken");
        String refreshCookie = cookie(cookies, "refreshToken");
        assertThat(accessCookie).contains("HttpOnly", "SameSite=Lax", "Path=/api/v1;");
        assertThat(refreshCookie).contains("HttpOnly", "SameSite=Lax", "Path=/api/v1/auth;");
        assertThat(accessCookie).contains("Secure");
        assertThat(refreshCookie).contains("Secure");
        String access = cookieValue(accessCookie);
        String refresh = cookieValue(refreshCookie);
        assertThat(Base64.getUrlDecoder().decode(refresh)).hasSize(32);

        SignedJWT jwt = SignedJWT.parse(access);
        assertThat(jwt.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.HS256);
        assertThat(jwt.verify(new MACVerifier(new byte[32]))).isTrue();
        var claims = jwt.getJWTClaimsSet();
        assertThat(claims.getSubject()).isEqualTo(id);
        assertThat(claims.getIssuer()).isEqualTo("place-diary");
        assertThat(claims.getAudience()).containsExactly("place-diary-api");
        assertThat(claims.getIssueTime().toInstant()).isBetween(before.minusSeconds(1), Instant.now());
        assertThat(Duration.between(claims.getIssueTime().toInstant(), claims.getExpirationTime().toInstant()))
                .isEqualTo(Duration.ofMinutes(15));

        String hash = refreshHash(refresh);
        assertThat(claims.getJWTID()).isNotBlank();
        String refreshKey = "auth:refresh:" + hash;
        String sessionId = redis.opsForValue().get(refreshKey);
        assertThat(sessionId).isNotBlank().isNotEqualTo(claims.getJWTID());
        String sessionKey = "auth:session:" + sessionId;
        long absoluteExpiry = claims.getIssueTime().toInstant().plus(Duration.ofDays(30)).toEpochMilli();
        assertThat(redis.opsForValue().get(sessionKey)).isEqualTo(id + ":" + hash + ":" + absoluteExpiry);
        for (String key : redis.keys("auth:*")) {
            assertThat(key).doesNotContain(access, claims.getJWTID(), refresh);
            assertThat(redis.opsForValue().get(key)).doesNotContain(access, claims.getJWTID(), refresh);
        }

        // 요청 처리 및 검증 과정에서 경과하는 시간을 TTL 비교에 반영한다.
        long idleSeconds = Duration.ofDays(14).toSeconds();
        assertThat(redis.getExpire(sessionKey, TimeUnit.SECONDS)).isBetween(idleSeconds - 5, idleSeconds);
        assertThat(redis.getExpire(refreshKey, TimeUnit.SECONDS)).isBetween(idleSeconds - 5, idleSeconds);
        // 상대 TTL의 허용 오차에 가려지는 두 키의 만료 시각 차이를 밀리초 단위로 확인한다.
        RedisScript<Long> expireTime = RedisScript.of("return redis.call('PEXPIRETIME', KEYS[1])", Long.class);
        Long sessionExpiry = redis.execute(expireTime, List.of(sessionKey));
        assertThat(sessionExpiry).isPositive().isEqualTo(redis.execute(expireTime, List.of(refreshKey)));
        assertThat(maxAge(accessCookie)).isBetween(895L, 900L);
        assertThat(maxAge(refreshCookie)).isBetween(idleSeconds - 5, idleSeconds);
        return sessionId;
    }

    @Test
    void invalidCredentialsDoNotCreateTokenStateOrCookies() throws Exception {
        register(csrf(), email, PASSWORD).andExpect(status().isCreated());
        String social = prefix + "-social@example.com";
        insertSocial(social);
        Set<String> before = redis.keys("auth:*");
        for (String password : List.of("incorrect", PASSWORD + " ")) {
            assertInvalidLogin(email, password);
        }
        assertInvalidLogin(prefix + "-missing@example.com", PASSWORD);
        assertInvalidLogin(social, PASSWORD);
        assertInvalidLogin(email, null);
        assertThat(redis.keys("auth:*")).isEqualTo(before);
    }

    @Test
    void redisRegistrationFailureDoesNotReturnAuthCookies() throws Exception {
        register(csrf(), email, PASSWORD).andExpect(status().isCreated());
        Set<String> before = redis.keys("auth:*");
        // 사용자 인증에 성공한 뒤 상태 저장에 실패하는 상황을 재현한다.
        doThrow(new DataAccessResourceFailureException("test Redis failure")).when(tokenStates)
                .register(any(UUID.class), any(UUID.class), anyString(), any(Instant.class), any(Instant.class));
        MvcResult result = login(csrf(), email, PASSWORD).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR")).andReturn();
        assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
        assertThat(redis.keys("auth:*")).isEqualTo(before);
    }

    private void assertInvalidLogin(String identifier, String password) throws Exception {
        MvcResult result = login(csrf(), identifier, password).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.fieldErrors").isEmpty()).andReturn();
        assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"valid", "missing", "expired"})
    void logoutExpiresBothCookiesAndRevokesOnlyTheCurrentSession(String accessState) throws Exception {
        register(csrf(), email, PASSWORD).andExpect(status().isCreated());
        MvcResult signedIn = login(csrf(), email, PASSWORD).andExpect(status().isOk()).andReturn();
        Cookie current = refreshCookie(signedIn);
        Cookie independent = loginForRefresh();
        String sessionKey = "auth:session:" + redis.opsForValue().get(refreshKey(current));
        CsrfSession request = csrf();
        switch (accessState) {
            case "valid" -> expiredLogoutCookies(logout(request, current, new Cookie("accessToken",
                    cookieValue(cookie(signedIn.getResponse().getHeaders(HttpHeaders.SET_COOKIE), "accessToken")))));
            case "expired" ->
                expiredLogoutCookies(logout(request, current, expiredAccessCookie(json(signedIn, "$.id"))));
            case "missing" -> expiredLogoutCookies(logout(request, current));
            default -> throw new IllegalArgumentException(accessState);
        }
        assertThat(redis.hasKey(sessionKey)).isFalse();
        assertUnauthenticated(refresh(csrf(), current));
        refresh(csrf(), independent).andExpect(status().isNoContent());
        mvc.perform(post(AUTH + "/logout").session(request.session()).header("X-CSRF-TOKEN", request.token()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_INVALID"));
    }

    @Test
    void logoutSucceedsWithoutAnIdentifiableSessionAndOnRepeat() throws Exception {
        register(csrf(), email, PASSWORD).andExpect(status().isCreated());
        Cookie independent = loginForRefresh();
        Cookie expired = loginForRefresh();
        setRefreshDeadline(expired, redisMillis() - 1, false);
        assertThat(redis.hasKey(refreshKey(expired))).isFalse();
        expiredLogoutCookies(logout(csrf()));
        expiredLogoutCookies(logout(csrf(), new Cookie("refreshToken", "unregistered")));
        expiredLogoutCookies(logout(csrf(), expired));
        refresh(csrf(), independent).andExpect(status().isNoContent());
        Cookie repeated = loginForRefresh();
        CsrfSession first = csrf();
        expiredLogoutCookies(logout(first, repeated));
        expiredLogoutCookies(logout(csrf(first.session()), repeated));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rejectedLogoutDoesNotRevokeSession(boolean sendInvalidCsrf) throws Exception {
        register(csrf(), email, PASSWORD).andExpect(status().isCreated());
        Cookie token = loginForRefresh();
        CsrfSession csrf = csrf();
        var request = post(AUTH + "/logout").session(csrf.session()).cookie(token);
        if (sendInvalidCsrf) {
            request.header("X-CSRF-TOKEN", "invalid");
        }
        mvc.perform(request).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_INVALID"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
        refresh(csrf, token).andExpect(status().isNoContent());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void redisFailureDuringLogoutReturnsInternalError(boolean duringDelete) throws Exception {
        register(csrf(), email, PASSWORD).andExpect(status().isCreated());
        Cookie token = loginForRefresh();
        if (duringDelete) {
            doThrow(new DataAccessResourceFailureException("test Redis delete failure")).when(redis)
                    .execute(any(RedisScript.class), anyList(), anyString());
        } else {
            String key = refreshKey(token);
            redis.delete(key);
            redis.opsForList().rightPush(key, "wrong-lookup-type");
        }
        logout(csrf(), token).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
    }

    @Test
    void concurrentLogoutAndRefreshLeaveNoActiveToken() throws Exception {
        register(csrf(), email, PASSWORD).andExpect(status().isCreated());
        Cookie token = loginForRefresh();
        CsrfSession logoutCsrf = csrf();
        CsrfSession refreshCsrf = csrf();
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            var logoutResult = executor.submit(() -> {
                ready.countDown();
                start.await();
                expiredLogoutCookies(logout(logoutCsrf, token));
                return null;
            });
            var refreshResult = executor.submit(() -> {
                ready.countDown();
                start.await();
                return refresh(refreshCsrf, token).andReturn();
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            logoutResult.get(10, TimeUnit.SECONDS);
            MvcResult result = refreshResult.get(10, TimeUnit.SECONDS);
            assertThat(result.getResponse().getStatus()).isIn(204, 401);
            if (result.getResponse().getStatus() == 204) {
                assertUnauthenticated(refresh(refreshCsrf, refreshCookie(result)));
            } else {
                assertThat(json(result, "$.code")).isEqualTo("UNAUTHENTICATED");
            }
            assertUnauthenticated(refresh(refreshCsrf, token));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void logoutKeepsSessionsIsolatedAcrossSeededRotationOrders() throws Exception {
        register(csrf(), email, PASSWORD).andExpect(status().isCreated());
        Random random = new Random(29016);
        CsrfSession refreshCsrf = csrf();
        for (int scenario = 0; scenario < 12; scenario++) {
            Cookie[] original = {loginForRefresh(), loginForRefresh()};
            Cookie[] active = original.clone();
            int revoked = random.nextInt(2);
            for (int step = 0; step < 3; step++) {
                int index = random.nextInt(2);
                active[index] = refreshCookie(
                        refresh(refreshCsrf, active[index]).andExpect(status().isNoContent()).andReturn());
            }
            Cookie submitted = random.nextBoolean() ? original[revoked] : active[revoked];
            expiredLogoutCookies(logout(csrf(), submitted));
            assertUnauthenticated(refresh(refreshCsrf, active[revoked]));
            refresh(refreshCsrf, active[1 - revoked]).andExpect(status().isNoContent());
        }
    }

    @Test
    void swaggerDocumentsLogoutCookiesCsrfAndResponses() throws Exception {
        String operation = "$.paths['/api/v1/auth/logout'].post";
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".requestBody").doesNotExist())
                .andExpect(jsonPath(operation + ".parameters[?(@.name == 'X-CSRF-TOKEN' && @.in == 'header' "
                        + "&& @.required == true)]").isNotEmpty())
                .andExpect(jsonPath(operation + ".parameters[?(@.in == 'cookie')].name")
                        .value(org.hamcrest.Matchers.containsInAnyOrder("accessToken", "refreshToken")))
                .andExpect(jsonPath(operation + ".parameters[?(@.in == 'cookie' && @.required == true)]").isEmpty())
                .andExpect(jsonPath(operation + ".responses['204'].headers['Set-Cookie'].description").value(
                        org.hamcrest.Matchers.allOf(org.hamcrest.Matchers.containsString("accessToken(Path=/api/v1)"),
                                org.hamcrest.Matchers.containsString("refreshToken(Path=/api/v1/auth)"),
                                org.hamcrest.Matchers.containsString("Max-Age=0"))))
                .andExpect(jsonPath(operation + ".responses['204'].content").doesNotExist())
                .andExpect(jsonPath(operation + ".responses['403'].content['application/json']").exists())
                .andExpect(jsonPath(operation + ".responses['500'].content['application/json']").exists());
    }

    private Cookie loginForRefresh() throws Exception {
        return refreshCookie(login(csrf(), email, PASSWORD).andExpect(status().isOk()).andReturn());
    }

    private ResultActions logout(CsrfSession csrf, Cookie... cookies) throws Exception {
        var request = post(AUTH + "/logout").session(csrf.session()).header("X-CSRF-TOKEN", csrf.token());
        if (cookies.length > 0) {
            request.cookie(cookies);
        }
        return mvc.perform(request);
    }

    private void expiredLogoutCookies(ResultActions result) throws Exception {
        List<String> cookies = result.andExpect(status().isNoContent()).andExpect(content().string("")).andReturn()
                .getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(cookies).hasSize(2);
        assertThat(cookie(cookies, "accessToken")).startsWith("accessToken=;").contains("Path=/api/v1;", "Max-Age=0",
                "HttpOnly", "SameSite=Lax");
        assertThat(cookie(cookies, "refreshToken")).startsWith("refreshToken=;").contains("Path=/api/v1/auth;",
                "Max-Age=0", "HttpOnly", "SameSite=Lax");
    }

    private CsrfSession csrf() throws Exception {
        return csrf(new MockHttpSession());
    }

    private CsrfSession csrf(MockHttpSession session) throws Exception {
        MvcResult result = mvc.perform(get(AUTH + "/csrf").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty()).andReturn();
        return new CsrfSession(session, json(result, "$.token"));
    }

    private ResultActions register(CsrfSession csrf, String identifier, String password) throws Exception {
        return write("/register", csrf, identifier, password);
    }

    private ResultActions login(CsrfSession csrf, String identifier, String password) throws Exception {
        return write("/login", csrf, identifier, password).andDo(this::rememberIssuedRedisKeys);
    }

    private ResultActions refresh(CsrfSession csrf, Cookie... cookies) throws Exception {
        var request = post(AUTH + "/refresh").session(csrf.session()).header("X-CSRF-TOKEN", csrf.token());
        if (cookies.length > 0) {
            request.cookie(cookies);
        }
        return mvc.perform(request).andDo(this::rememberIssuedRedisKeys);
    }

    private void rememberIssuedRedisKeys(MvcResult result) throws NoSuchAlgorithmException {
        for (String value : result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)) {
            if (!value.startsWith("refreshToken=")) {
                continue;
            }
            String refreshKey = "auth:refresh:" + refreshHash(cookieValue(value));
            issuedRedisKeys.add(refreshKey);
            String sessionId = redis.opsForValue().get(refreshKey);
            if (sessionId != null) {
                issuedRedisKeys.add("auth:session:" + sessionId);
            }
        }
    }

    private Cookie refreshCookie(MvcResult result) {
        String setCookie = cookie(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE), "refreshToken");
        return new Cookie("refreshToken", cookieValue(setCookie));
    }

    private Cookie accessCookie(MvcResult result) {
        String setCookie = cookie(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE), "accessToken");
        return new Cookie("accessToken", cookieValue(setCookie));
    }

    private String signAccessToken(JWTClaimsSet claims, JWSAlgorithm algorithm, int keyBytes) throws Exception {
        var jwt = new SignedJWT(new JWSHeader(algorithm), claims);
        jwt.sign(new MACSigner(new byte[keyBytes]));
        return jwt.serialize();
    }

    private Cookie expiredAccessCookie(String userId) throws Exception {
        var claims = new JWTClaimsSet.Builder().subject(userId).issuer("place-diary").audience("place-diary-api")
                .jwtID(UUID.randomUUID().toString()).issueTime(Date.from(Instant.now().minusSeconds(960)))
                .expirationTime(Date.from(Instant.now().minusSeconds(60))).build();
        return new Cookie("accessToken", signAccessToken(claims, JWSAlgorithm.HS256, 32));
    }

    private void assertUnauthenticated(ResultActions result) throws Exception {
        result.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
    }

    private String refreshKey(Cookie token) throws NoSuchAlgorithmException {
        return "auth:refresh:" + refreshHash(token.getValue());
    }

    private long redisMillis() {
        return redis.execute(REDIS_MILLIS, List.of());
    }

    private void setRefreshDeadline(Cookie token, long deadline, boolean absolute) throws NoSuchAlgorithmException {
        String key = refreshKey(token);
        String sessionKey = "auth:session:" + redis.opsForValue().get(key);
        if (absolute) {
            // TTL을 유지해 Redis 스크립트가 세션 값의 절대 만료 시각을 직접 검사하는지 확인한다.
            String state = redis.opsForValue().get(sessionKey);
            redis.execute(UPDATE_ABSOLUTE_EXPIRY, List.of(sessionKey),
                    state.substring(0, state.lastIndexOf(':') + 1) + deadline);
        } else {
            Date expiresAt = new Date(deadline);
            redis.expireAt(key, expiresAt);
            redis.expireAt(sessionKey, expiresAt);
        }
    }

    private String refreshHash(String refreshToken) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(refreshToken.getBytes(StandardCharsets.US_ASCII)));
    }

    private ResultActions write(String path, CsrfSession csrf, String identifier, String password) throws Exception {
        return mvc.perform(post(AUTH + path).session(csrf.session()).header("X-CSRF-TOKEN", csrf.token())
                .contentType(MediaType.APPLICATION_JSON).content(credentials(identifier, password)));
    }

    private String credentials(String identifier, String password) throws Exception {
        return mapper.writeValueAsString(new Credentials(identifier, password));
    }

    private String json(MvcResult result, String path) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), path);
    }

    private int userCount() {
        return jdbc.queryForObject("select count(*) from users where email like ?", Integer.class, prefix + "%");
    }

    private void insertSocial(String identifier) {
        jdbc.update("insert into users (id,email,auth_type,provider,provider_user_id) values (?,?,?,?,?)",
                UUID.randomUUID(), identifier, "social", "test", UUID.randomUUID().toString());
    }

    private String cookie(List<String> cookies, String name) {
        return cookies.stream().filter(value -> value.startsWith(name + "=")).findFirst().orElseThrow();
    }

    private String cookieValue(String cookie) {
        return cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
    }

    private long maxAge(String cookie) {
        return java.util.Arrays.stream(cookie.split("; ")).filter(value -> value.startsWith("Max-Age="))
                .map(value -> Long.parseLong(value.substring("Max-Age=".length()))).findFirst().orElseThrow();
    }

    private record CsrfSession(MockHttpSession session, String token) {
    }

    private record Credentials(String identifier, String password) {
    }
}
