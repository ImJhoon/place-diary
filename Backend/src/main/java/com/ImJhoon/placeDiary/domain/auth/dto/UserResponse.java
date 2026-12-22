package com.ImJhoon.placeDiary.domain.auth.dto;

import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

public record UserResponse(@Schema(description = "사용자 ID", example = "0f406827-d8ae-487e-aeab-4b1a179d7754") UUID id) {
}
