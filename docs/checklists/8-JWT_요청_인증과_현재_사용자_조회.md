# #8 JWT 요청 인증과 현재 사용자 조회

- GitHub 이슈 — [#8 JWT 기반 요청 인증 및 현재 사용자 조회 구현](https://github.com/ImJhoon/place-diary/issues/8)
- 관련 명세 — [FR-01](../project/요구사항_명세서.md), [ADR 0003](../adr/0003-jwt-refresh-token.md), [보호된 API 요청 인증](../policies/로그인_정책.md#보호된-api-요청-인증), [현재 사용자 조회](../api/인증_api_명세.md#현재-사용자-조회), [공통 API 규칙](../api/공통_api_규칙.md#인증과-접근-범위)
- 작업 범위 — Spring Security 필터의 요청별 JWT 인증, `GET /api/v1/auth/me`, OpenAPI 명세와 자동화 테스트
- 제외 범위 — 토큰 발급·교체 및 로그아웃 동작 변경, 장소·방문·사진별 소유권 검사

## 완료 기준

| 기준 | 조건과 기대 결과 | 준비 및 구현 | 검증 |
| --- | --- | --- | --- |
| C1 | 허용 알고리즘·서명·발급자·대상·만료 시각·사용자 UUID 검증을 모두 통과한 JWT만 인증 | 1, 2 | 8, 9 |
| C2 | 유효한 쿠키로 현재 사용자 조회 시 Redis 토큰 상태 조회 없이 `200 OK`와 사용자 UUID를 담은 객체 반환 | 2, 3, 6, 7 | 10, 11, 15 |
| C3 | 보호 경로에서 쿠키 누락 또는 JWT 검증 실패 시 `401 UNAUTHENTICATED` 반환 | 2, 4, 7 | 9, 12, 15 |
| C4 | 계정 A, 계정 B, 인증 쿠키 없는 요청 순서로 조회 시 각각 A의 ID, B의 ID, 401 반환 | 3, 4, 6 | 12 |
| C5 | 만료된 Access Token을 포함한 로그인·갱신·로그아웃 허용 및 쓰기 요청의 CSRF 검증 유지 | 4, 5 | 13, 14 |
| C6 | 만료·변조·잘못된 클레임·사용자 분리·Redis 미조회에 대한 자동화 테스트로 결함 감지 | 1, 2, 3, 4, 6 | 8, 9, 10, 11, 12, 16 |
| C7 | 인증된 요청의 오류 처리 시 원래 404·405 유지. 보호 경로의 인증 실패는 401, CSRF 검증 실패는 403 반환 | 20, 21 | 22, 23, 24 |

## 작업 순서

### 준비 및 구현

- [x] 1\. 선행 [#2](https://github.com/ImJhoon/place-diary/issues/2)의 `TokenService` 발급 값과 검증 기준 대조 및 `SecurityConfig`의 공개 경로·기존 인증 테스트 범위 확인
- [x] 2\. 기존 서명 키와 Nimbus를 사용해 HS256 서명, `iss=place-diary`, `aud`의 `place-diary-api` 포함 여부, `exp`, UUID 형식의 `sub`를 검증하고 사용자 UUID를 반환하는 로직 구현
- [x] 3\. `accessToken` 쿠키에서 검증한 UUID로 현재 요청의 Spring Security 인증 정보 구성 및 Redis 토큰 조회와 HTTP 세션 인증 정보 저장 방지
- [x] 4\. 보호 경로 인가 전에 인증 필터 연결 및 쿠키 누락·검증 실패 시 기존 공통 401 오류 처리 적용
- [x] 5\. 기존 공개 경로와 HTTP 메서드별 접근 규칙 유지 및 세션 기반 CSRF 검증 보존
- [x] 6\. `AuthController`에서 요청 본문 없이 현재 인증 주체의 UUID를 `UserResponse.id`로 반환하는 `GET /api/v1/auth/me` 구현
- [x] 7\. OpenAPI에 필수 `accessToken` 쿠키와 200 사용자 응답·401 공통 오류 응답 명시

### 검증

- [x] 8\. 신규 단위 테스트로 고정 시각 기준 만료 직전의 JWT 허용 및 만료 시각과 그 이후의 JWT 거절 확인
- [x] 9\. 신규 통합 테스트로 허용되지 않은 알고리즘, 서명 변조, 파싱 불가 토큰, 필수 클레임 누락, 발급자·대상 불일치, 잘못된 UUID, 만료 각각에 대해 현재 사용자 조회 시 `401 UNAUTHENTICATED` 확인. 클레임 검증 사례에는 유효한 서명 사용
- [x] 10\. 신규 E2E 테스트로 실제 HTTP 클라이언트가 로그인 응답 쿠키를 자동 전송해 현재 사용자 조회 시 `200 OK`와 로그인 응답과 동일한 `id`만 담은 객체 수신 확인
- [x] 11\. 신규 통합 테스트로 토큰 발급 이후 현재 사용자 조회 구간만 Redis 호출을 기록해 토큰 상태 조회 0회 및 정상 사용자 응답 확인
- [x] 12\. 신규 통합 테스트로 같은 HTTP 세션에서 A 쿠키 → B 쿠키 → 인증 쿠키 없이 연속 조회 시 A와 B의 UUID 순차 반환 및 마지막 요청의 `401 UNAUTHENTICATED` 확인
- [x] 13\. 만료된 Access Token과 유효한 CSRF 헤더로 로그인 성공 및 새 쿠키 발급을 확인하는 통합 테스트 추가와 `AuthIntegrationTest`의 기존 갱신·로그아웃 성공 사례 재실행
- [x] 14\. 기존 `SecurityConfigTest`와 `AuthIntegrationTest`로 쓰기 요청의 CSRF 누락·불일치 시 `403 CSRF_INVALID` 및 갱신·로그아웃 거절 시 세션 유지 확인
- [x] 15\. 신규 통합 테스트로 `/v3/api-docs`의 현재 사용자 조회 경로·메서드·필수 쿠키·200 및 401 응답 스키마 대조
- [x] 16\. [테스트 정책](../policies/테스트코드_정책.md#테스트가-결함을-잡는지-확인하는-절차)에 따라 추가·수정한 테스트의 정상 통과, 대상별 임시 결함에서 예상한 검증 실패, 복구 후 재통과 확인

### PR 준비

- [x] 17\. [API 목록](../project/api_명세.md)·인증 명세·OpenAPI와 실제 응답 대조 및 문서 링크 검사
- [x] 18\. [백엔드 실행 방법](../policies/테스트코드_정책.md#백엔드-실행-방법)에 따라 테스트용 PostgreSQL·Redis 환경에서 `.\Backend\gradlew.bat -p Backend test` 실행 및 전체 결과 기록
- [x] 19\. [코드 리뷰 체크리스트](../policies/코드리뷰_체크리스트.md)에 따른 자체 리뷰 및 임시 결함·범위 밖 변경·병합 전 해결할 문제 확인

### PR #33 리뷰 후속 작업 — 인증된 요청의 오류 상태 유지

- [x] 20\. 수정 전 `RANDOM_PORT` E2E 테스트에서 로그인 쿠키로 존재하지 않는 보호 경로에 GET 요청 및 로그인 후 새로 발급한 유효한 CSRF 헤더로 `POST /api/v1/auth/me` 요청. 기대값 404·405와 실제 상태 비교 및 401로 바뀌는 경우의 오류 디스패치 경로 기록
- [x] 21\. 재현된 경로에서 `AccessTokenAuthenticationFilter`와 `SecurityConfig`의 인증 정보 전달 확인 후 같은 요청의 `ERROR` 디스패치에서도 인증을 유지하도록 수정. 요청 속성 저장소 활용 또는 오류 디스패치에서 필터 재실행 검토
- [x] 22\. 20번의 동일한 E2E 테스트로 인증된 요청의 404·405 유지 및 수정 전 실패한 검증의 재통과 확인
- [x] 23\. 인증 쿠키 누락·만료 시 보호 경로의 `401 UNAUTHENTICATED`, 유효한 인증 쿠키와 누락·잘못된 CSRF 헤더로 POST 시 `403 CSRF_INVALID` 확인. 기존 사용자 분리·Redis 미조회 테스트 재실행
- [x] 24\. 변경분 자체 리뷰와 `.\scripts\check-project.ps1 -Base origin/main` 재실행 및 임시 코드 제거 확인

## 구현 이해 순서

| 순서 | 파일 | 확인할 내용 |
| --- | --- | --- |
| 1 | [SecurityConfig.java](../../Backend/src/main/java/com/ImJhoon/placeDiary/global/config/SecurityConfig.java) | CSRF 검증, 인증 필터 순서, 보호 경로의 공통 401 처리 |
| 2 | [AccessTokenAuthenticationFilter.java](../../Backend/src/main/java/com/ImJhoon/placeDiary/global/security/AccessTokenAuthenticationFilter.java) | 쿠키 조회와 현재 요청의 인증 주체 설정과 오류 디스패치를 위한 요청 속성 저장 |
| 3 | [AccessTokenService.java](../../Backend/src/main/java/com/ImJhoon/placeDiary/global/security/AccessTokenService.java) | 발급·검증의 서명 키 공유, JWT 서명과 클레임 검증 |
| 4 | [AuthController.java](../../Backend/src/main/java/com/ImJhoon/placeDiary/domain/auth/controller/AuthController.java) | 인증 주체의 UUID를 `/auth/me` 응답에 사용 |
| 5 | [SecurityConfigTest.java](../../Backend/src/test/java/com/ImJhoon/placeDiary/global/config/SecurityConfigTest.java) | 갱신 경로의 메서드별 인가와 CSRF 회귀 검증 |
| 6 | [AccessTokenServiceTest.java](../../Backend/src/test/java/com/ImJhoon/placeDiary/global/security/AccessTokenServiceTest.java) | JWT 만료 시각 경계 검증 |
| 7 | [AuthIntegrationTest.java](../../Backend/src/test/java/com/ImJhoon/placeDiary/domain/auth/AuthIntegrationTest.java) | 잘못된 JWT, Redis 미조회, 사용자 분리, 기존 인증 흐름과 OpenAPI 검증 |
| 8 | [AuthRefreshE2ETest.java](../../Backend/src/test/java/com/ImJhoon/placeDiary/domain/auth/AuthRefreshE2ETest.java) | 로그인 후 실제 HTTP 쿠키 전송과 현재 사용자 응답, 인증된 요청의 404·405 및 잘못된 CSRF의 403 응답 검증 |

## 검증 기록과 남은 작업

- 계획 작성 — 선행 이슈 #2 완료 및 #29 병합 반영 확인. 기존 갱신·로그아웃 테스트의 만료 쿠키 사례 재사용 예정
- 1번 완료 — 발급 코드의 HS256·발급자·대상·만료 시각·사용자 UUID와 로그인 정책 대조. 공개 경로와 기존 CSRF·갱신·로그아웃 테스트 범위 확인
- 2~7번 완료 — JWT 요청 인증과 현재 사용자 조회 구현을 8~15번의 실행 결과 및 인증 명세와 대조
- 8~15번 완료 — `AccessTokenServiceTest`, `AuthIntegrationTest`, `AuthRefreshE2ETest`, `SecurityConfigTest` 총 68건 통과. 신규 JWT·현재 사용자 조회 검증 및 기존 만료 쿠키·CSRF 회귀 테스트 실행
- 16번 완료 — 격리된 테스트 환경에서 만료 거절 지연, 쿠키 경로 오류, Redis 조회 추가, 로그인 차단, 요청 간 인증 유지, OpenAPI 필수 쿠키 누락을 일시 적용. 18건 중 예상한 7건이 해당 검증문에서 실패했으며 원본 복구 후 `spotlessCheck`와 대상 테스트 68건 재통과
- 17번 완료 — API 목록·인증 명세와 `GET /api/v1/auth/me`의 쿠키 요구 사항, 200 응답의 `id`, 401 응답의 `UNAUTHENTICATED` 대조. 통합·E2E 테스트와 문서 링크 검사 통과
- 18번 완료 — 테스트용 PostgreSQL·Redis에서 `.\scripts\check-project.ps1 -Base origin/main` 실행. 전체 테스트 86건과 빌드·Spotless·문서 링크·스킬 검사 통과
- 19번 완료 — `origin/main`의 `9fab405`를 기준으로 새 파일을 포함한 전체 로컬 변경 자체 리뷰. C1~C6의 완료 근거와 임시 검증용 변경 제거 확인. 병합 전 해결할 결함 없음
- [PR #33 CodeRabbit 의견](https://github.com/ImJhoon/place-diary/pull/33#discussion_r5096186647) — 1~19번은 최초 게시본 `d48d21c` 기준 기록.
- 20~22번 완료 — `RANDOM_PORT`에서 인증된 GET과 유효한 CSRF 헤더를 포함한 POST가 수정 전 각각 기대한 404·405 대신 401을 반환함을 재현. 필터와 보안 설정이 동일한 요청 속성 저장소를 사용하도록 수정하여 오류 디스패치에서도 인증 정보를 유지. 동일 테스트에서 404·405 재확인
- 23번 완료 — `AuthRefreshE2ETest`, `AuthIntegrationTest`, `SecurityConfigTest` 70건 통과. 인증 쿠키 누락·만료 401, 유효한 인증 쿠키의 CSRF 실패 403, 사용자 분리 및 Redis 미조회 확인
- 24번 완료 — `origin/main`의 `9fab405` 기준으로 후속 변경을 자체 리뷰하고 전체 프로젝트 검사 통과. 테스트 89건 통과, 실패·건너뜀 없음
