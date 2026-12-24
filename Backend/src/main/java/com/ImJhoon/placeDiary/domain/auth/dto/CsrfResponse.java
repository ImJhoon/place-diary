package com.ImJhoon.placeDiary.domain.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record CsrfResponse(@Schema(description = "쓰기 요청의 X-CSRF-TOKEN 헤더에 사용할 값") String token) {

    @Override
    public String toString() {
        return "CsrfResponse[redacted]";
    }
}
