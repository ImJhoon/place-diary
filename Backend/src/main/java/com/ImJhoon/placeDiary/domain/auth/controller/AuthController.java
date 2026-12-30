package com.ImJhoon.placeDiary.domain.auth.controller;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ImJhoon.placeDiary.domain.auth.dto.CsrfResponse;
import com.ImJhoon.placeDiary.domain.auth.dto.LoginRequest;
import com.ImJhoon.placeDiary.domain.auth.dto.RegisterRequest;
import com.ImJhoon.placeDiary.domain.auth.dto.UserResponse;
import com.ImJhoon.placeDiary.domain.auth.service.IssuedTokens;
import com.ImJhoon.placeDiary.domain.auth.service.LocalAuthService;
import com.ImJhoon.placeDiary.domain.auth.service.TokenService;
import com.ImJhoon.placeDiary.global.exception.ErrorResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "인증", description = "CSRF 토큰 발급, 로컬 회원가입, 로그인 및 토큰 갱신")
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final LocalAuthService localAuthService;
    private final TokenService tokenService;
    private final CsrfTokenRepository csrfTokenRepository;
    private final boolean secureCookies;

    public AuthController(LocalAuthService localAuthService, TokenService tokenService,
            CsrfTokenRepository csrfTokenRepository,
            @Value("${place-diary.auth.secure-cookies:true}") boolean secureCookies) {
        this.localAuthService = localAuthService;
        this.tokenService = tokenService;
        this.csrfTokenRepository = csrfTokenRepository;
        this.secureCookies = secureCookies;
    }

    @Operation(summary = "CSRF 토큰 발급", description = "로그인 전에도 호출할 수 있습니다. 응답의 token을 같은 브라우저 세션에서 "
            + "회원가입·로그인·갱신의 X-CSRF-TOKEN 헤더에 입력하세요. 로그인 성공 후에는 다시 발급받습니다.")
    @ApiResponse(responseCode = "200", description = "발급 성공", content = @Content(mediaType = "application/json", schema = @Schema(implementation = CsrfResponse.class)))
    @GetMapping("/csrf")
    public CsrfResponse csrf(@Parameter(hidden = true) CsrfToken token) {
        // 클라이언트는 응답 토큰을 X-CSRF-TOKEN 헤더에 사용한다.
        return new CsrfResponse(token.getToken());
    }

    @Operation(summary = "로컬 회원가입", description = "현재 개발 단계(#2)에서는 이메일과 비밀번호로 가입합니다. 이메일 인증 토큰 검증은 #7에서 연결합니다. "
            + "가입 성공 후 별도로 로그인하세요.", parameters = @Parameter(name = "X-CSRF-TOKEN", in = ParameterIn.HEADER, required = true, description = "같은 브라우저 세션에서 GET /api/v1/auth/csrf로 발급받은 token", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "201", description = "가입 성공", content = @Content(mediaType = "application/json", schema = @Schema(implementation = UserResponse.class)))
    @ApiResponse(responseCode = "400", description = "입력값 검증 실패", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class), examples = @ExampleObject(value = """
            {"code":"VALIDATION_FAILED","message":"입력값을 확인해 주세요.",
             "fieldErrors":[{"field":"password","message":"입력값을 확인해 주세요."}]}
            """)))
    @ApiResponse(responseCode = "403", description = "CSRF 토큰 누락 또는 불일치 (CSRF_INVALID)", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class), examples = @ExampleObject(value = """
            {"code":"CSRF_INVALID","message":"CSRF 토큰을 확인해 주세요.","fieldErrors":[]}
            """)))
    @ApiResponse(responseCode = "409", description = "정규화한 이메일 중복 (IDENTIFIER_ALREADY_EXISTS)", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class), examples = @ExampleObject(value = """
            {"code":"IDENTIFIER_ALREADY_EXISTS","message":"이미 등록된 이메일입니다.","fieldErrors":[]}
            """)))
    @ApiResponse(responseCode = "415", description = "지원하지 않는 요청 형식 (UNSUPPORTED_MEDIA_TYPE)", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "500", description = "서버 오류 (INTERNAL_ERROR)", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @PostMapping("/register")
    public ResponseEntity<UserResponse> register(@Valid @RequestBody RegisterRequest request) {
        // 가입은 계정 생성까지 담당하고 인증 쿠키는 로그인 시 발급한다.
        UUID userId = localAuthService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(new UserResponse(userId));
    }

    @Operation(summary = "로컬 로그인", description = "가입한 이메일과 비밀번호로 로그인합니다. 성공 시 Access Token(15분)과 Refresh Token(비활동 14일, 최초 로그인부터 최대 30일)을 "
            + "HttpOnly 쿠키로 발급합니다. 브라우저에서 쿠키를 저장하며 로그인 후 CSRF 토큰을 다시 발급받아야 합니다.", parameters = @Parameter(name = "X-CSRF-TOKEN", in = ParameterIn.HEADER, required = true, description = "같은 브라우저 세션에서 GET /api/v1/auth/csrf로 발급받은 token", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "로그인 성공", headers = @Header(name = "Set-Cookie", description = "accessToken과 refreshToken 각각의 Set-Cookie 헤더. "
            + "HttpOnly, SameSite=Lax, 운영 HTTPS에서 Secure. Refresh Token 경로는 /api/v1/auth.", schema = @Schema(type = "string")), content = @Content(mediaType = "application/json", schema = @Schema(implementation = UserResponse.class)))
    @ApiResponse(responseCode = "400", description = "JSON 요청 본문 오류 (VALIDATION_FAILED)", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "401", description = "자격 증명 불일치 (INVALID_CREDENTIALS)", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class), examples = @ExampleObject(value = """
            {"code":"INVALID_CREDENTIALS","message":"로그인 정보를 확인해 주세요.","fieldErrors":[]}
            """)))
    @ApiResponse(responseCode = "403", description = "CSRF 토큰 누락 또는 불일치 (CSRF_INVALID)", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class), examples = @ExampleObject(value = """
            {"code":"CSRF_INVALID","message":"CSRF 토큰을 확인해 주세요.","fieldErrors":[]}
            """)))
    @ApiResponse(responseCode = "415", description = "지원하지 않는 요청 형식 (UNSUPPORTED_MEDIA_TYPE)", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "500", description = "서버 또는 토큰 상태 저장 오류 (INTERNAL_ERROR)", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @PostMapping("/login")
    public ResponseEntity<UserResponse> login(@RequestBody LoginRequest credentials, HttpServletRequest request,
            HttpServletResponse response) {
        UUID userId = localAuthService.authenticate(credentials);
        // Redis에 토큰 상태가 등록된 뒤에만 인증 쿠키를 발급한다.
        IssuedTokens tokens = tokenService.issue(userId);
        // CSRF 가 필요한 이유 -> 브라우저 요청에 쿠키가 자동으로 같이 전달되는 것을 악용한 공격을 방지하기 위해
        // 로그인 성공 후 기존 CSRF 토큰을 무효화한다. -> 사용자의 인증 상태가 변경되기 때문
        csrfTokenRepository.saveToken(null, request, response);
        return ResponseEntity.ok().headers(authCookies(tokens)).body(new UserResponse(userId));
    }

    @Operation(summary = "토큰 갱신", description = "Access Token이 없거나 만료된 경우에도 유효한 Refresh Token으로 갱신할 수 있습니다. "
            + "같은 토큰으로 동시에 요청하면 한 번만 성공하고, 후속 요청은 세션을 폐기합니다. 첫 성공 응답의 새 Refresh Token도 무효화됩니다.", parameters = @Parameter(name = "X-CSRF-TOKEN", in = ParameterIn.HEADER, required = true, description = "같은 브라우저 세션에서 GET /api/v1/auth/csrf로 발급받은 token", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "204", description = "갱신 성공", headers = @Header(name = "Set-Cookie", description = "새 accessToken과 refreshToken 각각의 Set-Cookie 헤더", schema = @Schema(type = "string")), content = @Content)
    @ApiResponse(responseCode = "401", description = "Refresh Token 누락·만료·무효 또는 재사용 (UNAUTHENTICATED)", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "403", description = "CSRF 토큰 누락 또는 불일치 (CSRF_INVALID)", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "500", description = "서버 또는 토큰 상태 저장 오류 (INTERNAL_ERROR)", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @PostMapping("/refresh")
    public ResponseEntity<Void> refresh(
            @Parameter(name = "refreshToken", in = ParameterIn.COOKIE, required = true, description = "현재 로그인 세션의 갱신 토큰", schema = @Schema(type = "string")) @CookieValue(name = "refreshToken", required = false) String refreshToken) {
        IssuedTokens tokens = tokenService.refresh(refreshToken);
        return ResponseEntity.noContent().headers(authCookies(tokens)).build();
    }

    @Operation(summary = "로그아웃", description = "Refresh Token으로 식별한 현재 로그인 세션을 폐기합니다. Access Token과 Refresh Token 쿠키는 모두 선택 사항입니다. "
            + "성공 후 CSRF 토큰을 다시 발급받아야 합니다.", parameters = {
                    @Parameter(name = "X-CSRF-TOKEN", in = ParameterIn.HEADER, required = true, description = "같은 브라우저 세션에서 GET /api/v1/auth/csrf로 발급받은 token", schema = @Schema(type = "string")),
                    @Parameter(name = "accessToken", in = ParameterIn.COOKIE, schema = @Schema(type = "string"))})
    @ApiResponse(responseCode = "204", description = "로그아웃 성공 (Refresh Token 누락·만료 포함)", headers = @Header(name = "Set-Cookie", description = "accessToken(Path=/api/v1)과 refreshToken(Path=/api/v1/auth) 각각의 만료 헤더. Max-Age=0.", schema = @Schema(type = "string")), content = @Content)
    @ApiResponse(responseCode = "403", description = "CSRF 토큰 누락 또는 불일치 (CSRF_INVALID)", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "500", description = "세션 조회 또는 폐기 오류 (INTERNAL_ERROR)", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @Parameter(name = "refreshToken", in = ParameterIn.COOKIE, description = "현재 로그인 세션의 갱신 토큰") @CookieValue(name = "refreshToken", required = false) String refreshToken,
            HttpServletRequest request, HttpServletResponse response) {
        tokenService.revokeSession(refreshToken);
        csrfTokenRepository.saveToken(null, request, response);
        return ResponseEntity.noContent().headers(authCookies("", Duration.ZERO, "", Duration.ZERO)).build();
    }

    @Operation(summary = "현재 사용자 조회", parameters = @Parameter(name = "accessToken", in = ParameterIn.COOKIE, required = true, description = "서명된 Access Token", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "현재 사용자 조회 성공", content = @Content(mediaType = "application/json", schema = @Schema(implementation = UserResponse.class)))
    @ApiResponse(responseCode = "401", description = "Access Token 누락 또는 검증 실패 (UNAUTHENTICATED)", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @GetMapping("/me")
    public UserResponse me(@Parameter(hidden = true) @AuthenticationPrincipal UUID userId) {
        return new UserResponse(userId);
    }

    private HttpHeaders authCookies(IssuedTokens tokens) {
        Instant now = Instant.now();
        return authCookies(tokens.accessToken(), remainingLifetime(tokens.accessExpiresAt(), now),
                tokens.refreshToken(), remainingLifetime(tokens.refreshExpiresAt(), now));
    }

    private HttpHeaders authCookies(String accessToken, Duration accessMaxAge, String refreshToken,
            Duration refreshMaxAge) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.SET_COOKIE, cookie("accessToken", accessToken, "/api/v1", accessMaxAge));
        // Refresh Token은 인증 API 경로에서만 전송되도록 제한한다.
        headers.add(HttpHeaders.SET_COOKIE, cookie("refreshToken", refreshToken, "/api/v1/auth", refreshMaxAge));
        return headers;
    }

    private Duration remainingLifetime(Instant expiresAt, Instant now) {
        return Duration.ofSeconds(Math.max(0, expiresAt.getEpochSecond() - now.getEpochSecond()));
    }

    private String cookie(String name, String value, String path, Duration maxAge) {
        return ResponseCookie.from(name, value).path(path).httpOnly(true).secure(secureCookies).sameSite("Lax")
                .maxAge(maxAge).build().toString();
    }
}
