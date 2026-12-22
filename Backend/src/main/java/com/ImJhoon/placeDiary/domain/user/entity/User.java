package com.ImJhoon.placeDiary.domain.user.entity;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "users")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User {

    @Id
    @Getter
    private UUID id;

    @Column(nullable = false)
    @Getter
    private String email;

    @Column(name = "auth_type", nullable = false)
    private String authType;

    @Column(name = "password_hash")
    @Getter
    private String passwordHash;

    private String provider;

    @Column(name = "provider_user_id")
    private String providerUserId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    // 로컬 계정 생성 시 정규화된 이메일과 비어 있지 않은 해시를 요구한다.
    private User(String email, String passwordHash) {
        if (email == null || email.isBlank() || !email.equals(normalizeEmail(email)) || passwordHash == null
                || passwordHash.isBlank()) {
            throw new IllegalArgumentException("Invalid local account");
        }
        this.id = UUID.randomUUID();
        this.email = email;
        this.authType = "local";
        this.passwordHash = passwordHash;
        this.createdAt = Instant.now();
    }

    public static User local(String email, String passwordHash) {
        return new User(email, passwordHash);
    }

    public static String normalizeEmail(String email) {
        // 시스템 언어 설정에 관계없이 동일한 이메일로 비교한다.
        return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
    }

    public boolean isLocal() {
        return "local".equals(authType);
    }
}
