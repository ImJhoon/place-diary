# Place Diary 기술 스택

MVP에서 사용할 기술과 각 기술의 역할을 정리한다.

| 영역 | 기술 | 역할 |
| --- | --- | --- |
| 백엔드 | Java 17, Spring Boot | 회원가입, 로그인, 장소, 방문 기록, 사진 API를 제공한다. |
| 데이터베이스 | PostgreSQL 17 | 사용자, 장소, 방문 기록과 사진 메타데이터를 저장한다. [ERD](./ERD.md) |
| DB 마이그레이션 | Flyway | 스키마 변경을 버전별 SQL로 관리한다. [마이그레이션 디렉터리](../../Backend/src/main/resources/db/migration) |
| 캐시 및 로그인 세션 | Redis | 서버 데이터를 캐시한다. 로그인 세션별로 현재 및 교체된 Refresh Token의 해시를 관리해 토큰 교체, 재사용 탐지와 세션 폐기를 지원한다. [로그인 정책](../policies/로그인_정책.md#토큰-갱신) |
| 인증 및 인가 | Spring Security, JWT | 보호된 API 요청에서 Redis 조회 없이 Access Token의 서명과 클레임을 검증해 사용자를 식별한다. 데이터 소유권은 별도로 확인한다. [ADR 0003](../adr/0003-jwt-refresh-token.md) · [인증 API 명세](../api/인증_api_명세.md) · [공통 API 규칙](../api/공통_api_규칙.md#인증과-접근-범위) |
| 비밀번호 해싱 | Argon2id | 로컬 가입 시 무작위 솔트로 비밀번호를 해싱하고 로그인 시 저장된 해시를 검증한다. [로그인 정책](../policies/로그인_정책.md#로컬-계정) |
| 소셜 로그인 | Kakao, Google | MVP 지원 후보로 검토한다. 서버에서 Spring Security OAuth2 Client로 제공자의 인증 결과를 처리한다. [소셜 계정 정책](../policies/로그인_정책.md#소셜-계정) |
| 로컬 가입 안내 메일 | 발송 서비스 미정 | 신규 주소에는 일회용 인증 링크를, 이미 등록된 주소에는 기존 로그인 방법을 안내한다. [로컬 계정 정책](../policies/로그인_정책.md#로컬-계정) |
| 프론트엔드 | 미정 | 로그인, 지도, 방문 기록을 사용할 수 있는 반응형 웹을 구현한다. |
| 지도 | Kakao 지도 Web API | 브라우저에서 지도를 표시하고 저장한 장소를 핀으로 보여준다. [프로젝트 기획서](./프로젝트_기획서.md) |
| 사진 저장소 | 미정. Supabase Storage 검토 | Supabase에서 PostgreSQL을 호스팅할 경우, 방문 사진은 같은 프로젝트의 Supabase Storage에 저장하는 방안을 검토한다. [Supabase Storage의 S3 호환 API](https://supabase.com/docs/guides/storage/s3/compatibility) |
| 서버 API 문서화 | OpenAPI, Swagger UI | `springdoc-openapi`로 서버 API 명세를 생성하고 Swagger UI에서 조회하고 직접 테스트한다. [로컬 Swagger UI 테스트](./api_명세.md#로컬-swagger-ui-테스트) |
| 로컬 개발 환경 | Gradle, Docker Compose | Gradle로 백엔드를 빌드하고 Docker Compose로 백엔드, PostgreSQL과 Redis를 실행한다. [빌드 설정](../../Backend/build.gradle) · [Compose 설정](../../Backend/compose.yml) |

## 구현 상태

- Spring Boot, Spring Security, Flyway, `springdoc-openapi`는 백엔드 빌드 설정에 포함돼 있다. PostgreSQL은 로컬 Compose에 정의돼 있고, `users` 테이블의 첫 마이그레이션이 있다. [빌드 설정](../../Backend/build.gradle) · [Compose 설정](../../Backend/compose.yml) · [사용자 마이그레이션](../../Backend/src/main/resources/db/migration/V1__create_users.sql)
- 로컬 가입·로그인, CSRF 토큰 발급, Argon2id(Bouncy Castle 1.87) 비밀번호 해싱과 JWT(HS256) 발급을 구현했다.
- 로컬 로그인마다 Redis에 독립된 세션을 만들고 Refresh Token 해시를 연결한다. 최초 발급 시 [비활동 만료 및 절대 만료](../policies/로그인_정책.md#유효기간)를 계산해 세션과 쿠키의 만료 시각을 맞춘다. Access Token과 `jti`는 Redis에 저장하지 않는다.
- 이메일 인증은 #7에서 연계하며, 그 전까지 실제 사용자에게 가입 기능을 공개하지 않는다.
- 로컬 Compose에서는 HTTP 개발용 쿠키와 임시 JWT 서명 키를 사용한다. 백엔드 재시작 후에도 키를 유지하려면 [환경 변수 예시](../../Backend/.env.example)를 `Backend/.env`로 복사하고 Base64로 인코딩한 32바이트 이상의 무작위 키를 `PLACE_DIARY_AUTH_JWT_SECRET`에 설정한다. 운영 환경에서는 서명 키를 반드시 설정하고 HTTPS와 Secure 쿠키를 사용한다. [Compose 설정](../../Backend/compose.yml)
- 토큰 갱신과 로그아웃을 구현했다. 보호 API 인증, 소셜 로그인, 사진 저장소는 연동 전이다. 프론트엔드 기술과 서버 캐시 적용 대상은 구현 전에 결정한다.
