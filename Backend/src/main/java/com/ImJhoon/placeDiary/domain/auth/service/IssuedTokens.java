package com.ImJhoon.placeDiary.domain.auth.service;

import java.time.Instant;

public record IssuedTokens(String accessToken, Instant accessExpiresAt, String refreshToken, Instant refreshExpiresAt) {

    @Override
    public String toString() {
        return "IssuedTokens[redacted]";
    }
}
