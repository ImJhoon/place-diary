package com.ImJhoon.placeDiary.domain.auth.dto;

import com.ImJhoon.placeDiary.domain.user.entity.User;

import io.swagger.v3.oas.annotations.media.Schema;

public record LoginRequest(
        @Schema(description = "가입한 이메일", example = "demo@example.com", requiredMode = Schema.RequiredMode.REQUIRED) String identifier,
        @Schema(description = "가입한 비밀번호 원문", example = "example-password", requiredMode = Schema.RequiredMode.REQUIRED) String password) {

    public LoginRequest {
        // 이메일만 정규화하고 비밀번호는 입력 원문을 유지한다.
        identifier = User.normalizeEmail(identifier);
    }

    @Override
    public String toString() {
        return "LoginRequest[redacted]";
    }
}
