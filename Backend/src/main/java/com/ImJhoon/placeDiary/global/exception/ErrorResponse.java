package com.ImJhoon.placeDiary.global.exception;

import java.util.List;

public record ErrorResponse(String code, String message, List<FieldError> fieldErrors) {

    public static ErrorResponse from(ErrorCode code) {
        // 필드별 검증 오류가 없는 응답에도 빈 배열을 제공한다.
        return new ErrorResponse(code.name(), code.getMessage(), List.of());
    }

    public record FieldError(String field, String message) {
    }
}
