package com.ImJhoon.placeDiary.domain.user.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ImJhoon.placeDiary.domain.user.entity.User;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String email);

    // 이메일 중복 시 기존 계정을 유지하고 삽입된 행 수 0을 반환한다.
    @Modifying
    @Query(value = """
            INSERT INTO users (id, email, auth_type, password_hash)
            VALUES (:id, :email, 'local', :passwordHash)
            ON CONFLICT ON CONSTRAINT users_email_unique DO NOTHING
            """, nativeQuery = true)
    int insertLocal(@Param("id") UUID id, @Param("email") String email, @Param("passwordHash") String passwordHash);
}
