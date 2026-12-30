package com.ImJhoon.placeDiary.global.config;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.servlet.HandlerExceptionResolver;

import com.ImJhoon.placeDiary.global.exception.ApiException;
import com.ImJhoon.placeDiary.global.exception.ErrorCode;
import com.ImJhoon.placeDiary.global.security.AccessTokenAuthenticationFilter;
import com.ImJhoon.placeDiary.global.security.AccessTokenService;

@Configuration
public class SecurityConfig {

    @Bean
    PasswordEncoder passwordEncoder() {
        // 솔트 16B, 해시 32B, 병렬도 1, 메모리 19MiB, 반복 2회
        return new Argon2PasswordEncoder(16, 32, 1, 19 * 1024, 2);
    }

    @Bean
    CsrfTokenRepository csrfTokenRepository() {
        // JSESSIONID로 식별한 서버 세션에 CSRF 토큰을 보관한다.
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, CsrfTokenRepository csrfTokenRepository,
            AccessTokenService accessTokens, @Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver)
            throws Exception {
        var requestContexts = new RequestAttributeSecurityContextRepository();
        // Access Token 없이 호출하는 인증 API에도 CSRF 검사를 적용한다.
        http.csrf(csrf -> csrf.csrfTokenRepository(csrfTokenRepository))
                // CSRF 세션은 유지하되 사용자 인증 정보는 HTTP 요청 범위에서만 처리한다.
                .securityContext(context -> context.securityContextRepository(requestContexts))
                .addFilterBefore(new AccessTokenAuthenticationFilter(accessTokens, requestContexts),
                        AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth.requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/refresh", "/api/v1/auth/logout").permitAll()
                        .requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").permitAll()
                        .anyRequest().authenticated())
                .formLogin(AbstractHttpConfigurer::disable).httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable).requestCache(AbstractHttpConfigurer::disable)
                // 필터 단계의 인증 오류도 공통 API 오류 응답으로 반환한다.
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, exception) -> {
                    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                    resolver.resolveException(request, response, null, new ApiException(ErrorCode.UNAUTHENTICATED));
                }).accessDeniedHandler((request, response, exception) -> {
                    ErrorCode code = exception instanceof CsrfException
                            ? ErrorCode.CSRF_INVALID
                            : ErrorCode.UNAUTHENTICATED;
                    response.setStatus(code.getStatus().value());
                    resolver.resolveException(request, response, null, new ApiException(code));
                }));
        return http.build();
    }
}
