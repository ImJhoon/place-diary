package com.ImJhoon.placeDiary.global.exception;

import org.springframework.http.HttpStatus;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "입력값을 확인해 주세요."), INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED,
            "로그인 정보를 확인해 주세요."), UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "인증이 필요합니다."), CSRF_INVALID(
                    HttpStatus.FORBIDDEN, "CSRF 토큰을 확인해 주세요."), IDENTIFIER_ALREADY_EXISTS(HttpStatus.CONFLICT,
                            "이미 등록된 이메일입니다."), UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                                    "지원하지 않는 요청 형식입니다."), INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR,
                                            "요청을 처리할 수 없습니다.");

    private final HttpStatus status;
    private final String message;
}
