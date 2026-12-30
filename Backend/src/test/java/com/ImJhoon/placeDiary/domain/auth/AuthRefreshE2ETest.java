package com.ImJhoon.placeDiary.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT;

import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = RANDOM_PORT, properties = "place-diary.auth.secure-cookies=false")
@ActiveProfiles("test")
class AuthRefreshE2ETest {

    private final StringRedisTemplate redis;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final URI server;
    private final String email = "e2e-" + UUID.randomUUID() + "@example.com";
    private final Set<String> issuedKeys = new HashSet<>();

    @Autowired
    AuthRefreshE2ETest(@LocalServerPort int port, StringRedisTemplate redis, JdbcTemplate jdbc, ObjectMapper mapper) {
        this.redis = redis;
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.server = URI.create("http://127.0.0.1:" + port);
    }

    @AfterEach
    void cleanUp() {
        if (!issuedKeys.isEmpty()) {
            redis.delete(issuedKeys);
        }
        jdbc.update("delete from users where email = ?", email);
    }

    @Test
    void clientAutomaticallyUsesReplacementCookiesForTheNextRefresh() throws Exception {
        var cookies = new CookieManager();
        var client = HttpClient.newBuilder().cookieHandler(cookies).connectTimeout(Duration.ofSeconds(5)).build();
        String credentials = mapper.writeValueAsString(new Credentials(email, "Example!123"));
        String beforeLogin = csrf(client);
        assertThat(post(client, "/register", beforeLogin, credentials).statusCode()).isEqualTo(201);
        assertThat(post(client, "/login", beforeLogin, credentials).statusCode()).isEqualTo(200);
        String activeRefresh = cookieValue(cookies, "refreshToken");
        String activeAccess = cookieValue(cookies, "accessToken");
        String afterLogin = csrf(client);

        for (int rotation = 0; rotation < 2; rotation++) {
            HttpResponse<String> response = post(client, "/refresh", afterLogin, null);
            assertThat(response.statusCode()).as("rotation %s", rotation + 1).isEqualTo(204);
            assertThat(response.body()).isEmpty();
            assertThat(response.headers().allValues("Set-Cookie")).hasSize(2);
            String nextRefresh = cookieValue(cookies, "refreshToken");
            String nextAccess = cookieValue(cookies, "accessToken");
            assertThat(nextRefresh.equals(activeRefresh)).as("Refresh Token was replaced").isFalse();
            assertThat(nextAccess.equals(activeAccess)).as("Access Token was replaced").isFalse();
            activeRefresh = nextRefresh;
            activeAccess = nextAccess;
        }
    }

    @Test
    void clientRemovesBothCookiesAfterLogout() throws Exception {
        var cookies = new CookieManager();
        var client = HttpClient.newBuilder().cookieHandler(cookies).connectTimeout(Duration.ofSeconds(5)).build();
        String credentials = mapper.writeValueAsString(new Credentials(email, "Example!123"));
        String beforeLogin = csrf(client);
        assertThat(post(client, "/register", beforeLogin, credentials).statusCode()).isEqualTo(201);
        assertThat(post(client, "/login", beforeLogin, credentials).statusCode()).isEqualTo(200);
        String afterLogin = csrf(client);
        assertThat(post(client, "/refresh", afterLogin, null).statusCode()).isEqualTo(204);
        assertThat(cookieValue(cookies, "accessToken")).isNotEmpty();
        assertThat(cookieValue(cookies, "refreshToken")).isNotEmpty();

        HttpResponse<String> logout = post(client, "/logout", afterLogin, null);
        assertThat(logout.statusCode()).isEqualTo(204);
        assertThat(logout.body()).isEmpty();
        assertThat(cookies.getCookieStore().getCookies()).extracting(HttpCookie::getName).doesNotContain("accessToken",
                "refreshToken");
        HttpResponse<String> rejected = post(client, "/refresh", csrf(client), null);
        assertThat(rejected.statusCode()).isEqualTo(401);
        assertThat(JsonPath.<String>read(rejected.body(), "$.code")).isEqualTo("UNAUTHENTICATED");
    }

    @Test
    void clientAutomaticallySendsLoginCookieToCurrentUserEndpoint() throws Exception {
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).connectTimeout(Duration.ofSeconds(5))
                .build();
        String credentials = mapper.writeValueAsString(new Credentials(email, "Example!123"));
        String beforeLogin = csrf(client);
        assertThat(post(client, "/register", beforeLogin, credentials).statusCode()).isEqualTo(201);
        HttpResponse<String> login = post(client, "/login", beforeLogin, credentials);
        assertThat(login.statusCode()).isEqualTo(200);
        String id = JsonPath.read(login.body(), "$.id");

        HttpResponse<String> me = client.send(request("/me").GET().build(), HttpResponse.BodyHandlers.ofString());

        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(me.body()))
                .isEqualTo(mapper.readTree(mapper.writeValueAsString(java.util.Map.of("id", id))));
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 405})
    void authenticatedRequestPreservesOriginalErrorStatus(int expectedStatus) throws Exception {
        HttpClient client = signedInClient();

        HttpResponse<String> failure = expectedStatus == 404
                ? client.send(request("/missing-route").GET().build(), HttpResponse.BodyHandlers.ofString())
                : post(client, "/me", csrf(client), null);

        assertThat(failure.statusCode()).isEqualTo(expectedStatus);
    }

    @Test
    void authenticatedPostWithMissingOrInvalidCsrfIsForbidden() throws Exception {
        HttpClient client = signedInClient();
        csrf(client);

        HttpResponse<String> missing = client.send(request("/me").POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> invalid = post(client, "/me", "invalid", null);

        for (HttpResponse<String> response : java.util.List.of(missing, invalid)) {
            assertThat(response.statusCode()).isEqualTo(403);
            assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo("CSRF_INVALID");
        }
    }

    private HttpClient signedInClient() throws Exception {
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).connectTimeout(Duration.ofSeconds(5))
                .build();
        String credentials = mapper.writeValueAsString(new Credentials(email, "Example!123"));
        String beforeLogin = csrf(client);
        assertThat(post(client, "/register", beforeLogin, credentials).statusCode()).isEqualTo(201);
        assertThat(post(client, "/login", beforeLogin, credentials).statusCode()).isEqualTo(200);
        return client;
    }

    private String csrf(HttpClient client) throws Exception {
        HttpResponse<String> response = client.send(request("/csrf").GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return JsonPath.read(response.body(), "$.token");
    }

    private HttpResponse<String> post(HttpClient client, String path, String csrf, String body) throws Exception {
        HttpRequest.Builder request = request(path).header("X-CSRF-TOKEN", csrf);
        if (body == null) {
            request.POST(HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        }
        HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        for (String header : response.headers().allValues("Set-Cookie")) {
            if (header.startsWith("refreshToken=")) {
                HttpCookie cookie = HttpCookie.parse(header).get(0);
                if (cookie.getMaxAge() != 0) {
                    rememberRefreshKey(cookie.getValue());
                }
            }
        }
        return response;
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(server.resolve("/api/v1/auth" + path)).timeout(Duration.ofSeconds(10));
    }

    private String cookieValue(CookieManager cookies, String name) {
        return cookies.getCookieStore().getCookies().stream().filter(cookie -> cookie.getName().equals(name))
                .map(HttpCookie::getValue).findFirst().orElseThrow();
    }

    private void rememberRefreshKey(String token) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        String key = "auth:refresh:" + HexFormat.of().formatHex(hash);
        issuedKeys.add(key);
        String sessionId = redis.opsForValue().get(key);
        if (sessionId != null) {
            issuedKeys.add("auth:session:" + sessionId);
        }
    }

    private record Credentials(String identifier, String password) {
    }
}
