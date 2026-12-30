package com.ImJhoon.placeDiary.global.security;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;

public class AccessTokenAuthenticationFilter extends OncePerRequestFilter {

    private final AccessTokenService accessTokens;
    private final RequestAttributeSecurityContextRepository requestContexts;

    public AccessTokenAuthenticationFilter(AccessTokenService accessTokens,
            RequestAttributeSecurityContextRepository requestContexts) {
        this.accessTokens = accessTokens;
        this.requestContexts = requestContexts;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Cookie cookie = WebUtils.getCookie(request, "accessToken");
        if (cookie != null) {
            accessTokens.authenticate(cookie.getValue(), Instant.now())
                    .ifPresent(userId -> setAuthentication(userId, request, response));
        }
        // 공개 경로에서는 만료된 쿠키가 요청을 막지 않도록 허용 여부를 인가 규칙에 맡긴다.
        chain.doFilter(request, response);
    }

    private void setAuthentication(UUID userId, HttpServletRequest request, HttpServletResponse response) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(userId, null, List.of()));
        SecurityContextHolder.setContext(context);
        // 같은 요청의 ERROR 디스패치에서도 JWT 검증 결과를 읽을 수 있게 한다.
        requestContexts.saveContext(context, request, response);
    }
}
