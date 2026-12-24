package com.ImJhoon.placeDiary.domain.auth.service;

import java.util.Optional;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ImJhoon.placeDiary.domain.auth.dto.LoginRequest;
import com.ImJhoon.placeDiary.domain.auth.dto.RegisterRequest;
import com.ImJhoon.placeDiary.domain.user.entity.User;
import com.ImJhoon.placeDiary.domain.user.repository.UserRepository;
import com.ImJhoon.placeDiary.global.exception.ApiException;
import com.ImJhoon.placeDiary.global.exception.ErrorCode;

@Service
public class LocalAuthService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final String dummyHash;

    public LocalAuthService(UserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        // 미등록·소셜 계정에도 해시 비교 비용을 적용해 응답 시간 차이를 줄인다.
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public UUID register(RegisterRequest request) {
        // 가입마다 무작위 솔트가 포함된 Argon2id 해시를 생성한다.
        User user = User.local(request.identifier(), passwordEncoder.encode(request.password()));

        // 이메일 중복을 원자적으로 처리해 DB 오류 로그에 이메일이 남지 않게 한다.
        int inserted = users.insertLocal(user.getId(), user.getEmail(), user.getPasswordHash());
        if (inserted == 0) {
            throw new ApiException(ErrorCode.IDENTIFIER_ALREADY_EXISTS);
        }
        return user.getId();
    }

    @Transactional(readOnly = true)
    public UUID authenticate(LoginRequest request) {
        if (request.identifier() == null || request.password() == null) {
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS);
        }
        // 소셜 계정은 비밀번호 로그인 대상에서 제외하고 동일한 인증 오류를 반환한다.
        Optional<User> user = users.findByEmail(request.identifier()).filter(User::isLocal);
        String hash = user.map(User::getPasswordHash).orElse(dummyHash);
        boolean matches = passwordEncoder.matches(request.password(), hash);
        if (user.isEmpty() || !matches) {
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS);
        }
        return user.get().getId();
    }
}
