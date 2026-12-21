# Place Diary 기술 스택

MVP에서 사용할 기술과 각 기술의 역할을 정리한다.

| 영역 | 기술 | 역할 |
| --- | --- | --- |
| 백엔드 | Java 17, Spring Boot | 회원가입, 로그인, 장소, 방문 기록, 사진 API를 제공한다. |
| 데이터베이스 | PostgreSQL 17 | 사용자, 장소, 방문 기록과 사진 메타데이터를 저장한다. [ERD](./ERD.md) |
| DB 마이그레이션 | Flyway | 스키마 변경을 버전별 SQL로 관리한다. [마이그레이션 디렉터리](../../Backend/src/main/resources/db/migration) |
| 캐시 및 토큰 상태 | Redis | 서버 데이터 캐시에 사용한다. 인증에서는 Access Token의 식별자와 Refresh Token의 해시를 관리한다. [로그인 정책](../policies/로그인_정책.md#인증-토큰) |
| 인증 및 인가 | Spring Security, JWT | Spring Security로 요청 인증과 접근 제어를 적용한다. 서비스가 서명한 JWT를 Access Token으로 사용하고, 보호된 API에서는 사용자별 접근 권한을 확인한다. [인증 API 명세](../api/인증_api_명세.md) · [공통 API 규칙](../api/공통_api_규칙.md#인증과-접근-범위) |
| 비밀번호 해싱 | Argon2id | 로컬 가입 시 무작위 솔트로 비밀번호를 해싱하고 로그인 시 저장된 해시를 검증한다. [로그인 정책](../policies/로그인_정책.md#로컬-계정) |
| 소셜 로그인 | Kakao, Google | MVP 지원 후보로 검토한다. 서버에서 Spring Security OAuth2 Client로 제공자의 인증 결과를 처리한다. [소셜 계정 정책](../policies/로그인_정책.md#소셜-계정) |
| 로컬 가입 안내 메일 | 발송 서비스 미정 | 신규 주소에는 일회용 인증 링크를, 이미 등록된 주소에는 기존 로그인 방법을 안내한다. [로컬 계정 정책](../policies/로그인_정책.md#로컬-계정) |
| 프론트엔드 | 미정 | 로그인, 지도, 방문 기록을 사용할 수 있는 반응형 웹을 구현한다. |
| 지도 | Kakao 지도 Web API | 브라우저에서 지도를 표시하고 저장한 장소를 핀으로 보여준다. [프로젝트 기획서](./프로젝트_기획서.md) |
| 사진 저장소 | 미정. Supabase Storage 검토 | Supabase에서 PostgreSQL을 호스팅할 경우, 방문 사진은 같은 프로젝트의 Supabase Storage에 저장하는 방안을 검토한다. [Supabase Storage의 S3 호환 API](https://supabase.com/docs/guides/storage/s3/compatibility) |
| 서버 API 문서화 | OpenAPI, Swagger UI | `springdoc-openapi`로 서버 API 명세를 생성하고 Swagger UI에서 조회한다. [API 명세 목록](./api_명세.md) |
| 로컬 개발 환경 | Gradle, Docker Compose | Gradle로 백엔드를 빌드하고 Docker Compose로 백엔드와 PostgreSQL을 실행한다. [빌드 설정](../../Backend/build.gradle) · [Compose 설정](../../Backend/compose.yml) |

## 구현 상태

- Spring Boot, Spring Security, Flyway, `springdoc-openapi`는 백엔드 빌드 설정에 포함돼 있다. PostgreSQL은 로컬 Compose에 정의돼 있고, `users` 테이블의 첫 마이그레이션이 있다. [빌드 설정](../../Backend/build.gradle) · [Compose 설정](../../Backend/compose.yml) · [사용자 마이그레이션](../../Backend/src/main/resources/db/migration/V1__create_users.sql)
- Redis와 소셜 로그인, 사진 저장소는 연동 전이다. 프론트엔드 기술과 서버 캐시 적용 대상은 구현 전에 결정한다.
