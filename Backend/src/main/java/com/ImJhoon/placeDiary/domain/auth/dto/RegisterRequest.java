package com.ImJhoon.placeDiary.domain.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import com.ImJhoon.placeDiary.domain.user.entity.User;

import io.swagger.v3.oas.annotations.media.Schema;

public record RegisterRequest(
        @Schema(description = "가입 이메일. 양끝 공백 제거 및 소문자 변환", example = "demo@example.com", requiredMode = Schema.RequiredMode.REQUIRED) @NotBlank @Email String identifier,
        @Schema(description = "ASCII U+0021~U+007E로 구성된 8~64자 비밀번호", example = "example-password", minLength = 8, maxLength = 64, pattern = "[!-~]{8,64}", requiredMode = Schema.RequiredMode.REQUIRED) @NotNull @Pattern(regexp = "[\\x21-\\x7E]{8,64}") String password) {

    public RegisterRequest {
        // Bean Validation이 실행되기 전에 가입 이메일을 정규화한다.
        identifier = User.normalizeEmail(identifier);
    }

    // record의 기본 문자열 표현으로 자격 증명이 노출되는 것을 방지한다.
    @Override
    public String toString() {
        return "RegisterRequest[redacted]";
    }
}
