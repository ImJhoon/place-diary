package com.ImJhoon.placeDiary.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.SignedJWT;

import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@MockitoSpyBean(types = TokenStateRepository.class)
class AuthIntegrationTest {

    private static final String AUTH = "/api/v1/auth";
    private static final String PASSWORD = "Example!123";

    private final MockMvc mvc;
    private final ObjectMapper mapper;
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final StringRedisTemplate redis;
    private final TokenStateRepository tokenStates;
    private final String prefix = "it-" + UUID.randomUUID();
    private final String email = prefix + "@example.com";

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
        // 테스트별 이메일 접두사를 기준으로 해당 테스트가 만든 데이터만 정리한다.
        List<String> users = jdbc.queryForList("select id::text from users where email like ?", String.class,
                prefix + "%");
        for (String key : redis.keys("auth:session:*")) {
            String value = redis.opsForValue().get(key);
            if (value == null) {
                continue;
            }
            String[] fields = value.split(":");
            if (users.contains(fields[0])) {
                redis.delete(List.of(key, "auth:refresh:" + fields[1]));
            }
        }
        jdbc.update("delete from users where email like ?", prefix + "%");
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

        String hash = HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(refresh.getBytes(StandardCharsets.US_ASCII)));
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
        return write("/login", csrf, identifier, password);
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
