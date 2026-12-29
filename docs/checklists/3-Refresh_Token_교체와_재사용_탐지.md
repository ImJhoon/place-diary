# #3 Refresh Token 교체와 재사용 탐지

- GitHub 이슈 — [#3 Refresh Token Rotation 및 재사용 탐지 구현](https://github.com/ImJhoon/place-diary/issues/3)
- 관련 명세 — [FR-01](../project/요구사항_명세서.md), [인증 API](../api/인증_api_명세.md#토큰-갱신), [공통 API 규칙](../api/공통_api_규칙.md), [로그인 정책](../policies/로그인_정책.md#토큰-갱신), [ADR 0003](../adr/0003-jwt-refresh-token.md)
- 작업 범위 — [#2](https://github.com/ImJhoon/place-diary/issues/2)에서 발급한 세션을 사용해 `POST /api/v1/auth/refresh`와 Redis 토큰 교체 처리 구현, OpenAPI 설명 및 통합 테스트 추가
- 제외 범위 — [#8 보호 API의 JWT 인증](https://github.com/ImJhoon/place-diary/issues/8), [#29 로그아웃](https://github.com/ImJhoon/place-diary/issues/29), 프론트엔드 동시 갱신 제어

## 완료 기준

| 기준 | 조건과 기대 결과 | 준비 및 구현 | 검증 |
| --- | --- | --- | --- |
| C1 | Access Token 누락·만료 시에도 유효한 Refresh Token과 CSRF 헤더로 갱신 성공, 두 인증 쿠키 교체 및 본문 없는 `204 No Content` 반환 | 5, 6, 7, 8 | 10, 18, 19 |
| C2 | 새 Access Token 수명 15분, Refresh Token 쿠키와 Redis TTL에 갱신 후 14일과 최초 로그인 후 30일 중 이른 만료 시각 적용 | 1, 5 | 10, 11, 12, 21 |
| C3 | Refresh Token 누락·만료·무효 시 `401 UNAUTHENTICATED` 반환, CSRF 검증 실패 시 토큰 교체 없이 `403 CSRF_INVALID` 반환 | 6, 7, 8 | 13, 14, 18 |
| C4 | 기존 토큰 검증·무효화와 새 토큰 등록의 원자적 처리, 세션 유효 기간 동안 교체된 모든 토큰 해시와 세션의 연결 유지 | 1, 2, 3 | 12, 15, 17, 19, 20 |
| C5 | 교체된 토큰 재사용 시 `401 UNAUTHENTICATED` 반환 및 해당 세션의 최신 토큰까지 폐기, 다른 로그인 세션 유지 | 2, 4, 7 | 15, 16, 20 |
| C6 | 동일 토큰으로 동시 요청 시 한 건만 성공, 후속 요청은 유예 없이 재사용으로 처리해 성공 응답의 새 Refresh Token도 무효화 | 3, 4, 8 | 17 |
| C7 | 만료 경계, 동시 요청, 재사용 후 세션별 갱신 가능 여부에 대한 자동화 테스트 통과 | 9 | 11, 12, 15, 16, 17, 19, 20, 21, 22 |

## 작업 순서

### 준비 및 구현

- [x] 1\. 기존 Redis 키(`auth:session:`, `auth:refresh:`)에서 사용자·현재 해시·세션 ID·절대 만료 시각 조회 방식 확인
- [x] 2\. `TokenStateRepository`에서 세션 연장 시 이전 토큰 해시와 세션의 연결을 유지하도록 만료 처리 구현
- [x] 3\. Redis 스크립트로 세션 유효성 확인, 현재 해시 대조, 기존 토큰 무효화와 새 해시 등록을 원자적으로 처리
- [x] 4\. 같은 스크립트에서 교체된 해시 재사용 탐지 시 최신 토큰을 포함한 해당 세션 폐기
- [x] 5\. `TokenService`의 발급 로직과 `refreshExpiresAt`을 재사용해 사용자와 절대 만료 시각을 유지하고 쿠키와 Redis에 동일한 갱신 만료 시각 적용
- [x] 6\. `SecurityConfig`에서 Access Token 없이 갱신 POST 요청 허용 및 기존 CSRF 검증 유지
- [x] 7\. `AuthController`에서 본문 없는 쿠키 요청 처리, 교체 성공 시에만 두 쿠키와 빈 204 응답 반환, 무효·재사용 시 공통 인증 오류 반환
- [x] 8\. OpenAPI에 필수 쿠키, `X-CSRF-TOKEN`, 204·401·403 응답 및 동시 요청 시 세션 폐기 동작 명시
- [x] 9\. 기존 로그인·CSRF 테스트 준비 절차 재사용 및 세션 폐기 후에도 테스트용 이전 해시 키를 정리하도록 구성

### 검증

- [x] 10\. `AuthIntegrationTest`에서 Access Token 누락·만료 각각에 대해 빈 204 응답, 두 쿠키의 새 값과 속성, 새 JWT의 사용자와 15분 수명 확인
- [x] 11\. 속성 기반 테스트 — `TokenServiceTest`에서 최초 로그인 후 30일 이내의 갱신 시각을 고정 시드로 생성하고 모든 결과가 갱신 후 14일과 절대 만료 시각 중 이른 값인지 확인. 두 만료 시각이 같아지는 로그인 후 16일째와 전후 1ms를 포함하고, 12일째와 24일째 갱신의 남은 기간이 각각 14일과 6일인지 확인
- [x] 12\. 실제 Redis에서 비활동·절대 만료 직전 갱신 성공과 만료 시점부터 갱신 거절 확인, 성공 시 세션·새 해시·쿠키 만료 시각 대조
- [x] 13\. 유효한 CSRF와 누락·만료·미등록 Refresh Token으로 요청 시 `401 UNAUTHENTICATED` 응답 및 새 인증 쿠키 미발급 확인
- [x] 14\. CSRF 헤더 누락·오류 시 `403 CSRF_INVALID` 응답 확인 후 같은 토큰과 올바른 헤더로 갱신 성공 확인
- [x] 15\. A → B → C 갱신 후 세션은 유효하고 A의 원래 비활동 만료 시각이 지난 상태에서 A 재사용과 이후 C 갱신 모두 401 응답 확인
- [x] 16\. 재사용 탐지 후 같은 계정의 다른 로그인 세션에서 갱신 성공 확인
- [x] 17\. 동시성 테스트 — 실제 Redis를 사용하는 API에 동일 토큰으로 두 건 동시 요청 시 204·401 각 한 건, 두 요청 종료 후 성공 응답의 새 토큰으로 갱신 시 401 확인
- [x] 18\. `/v3/api-docs`의 갱신 경로, 쿠키, 헤더, 응답 코드와 명세 일치 여부 확인
- [x] 19\. E2E 테스트 — 실제 포트에서 실행한 백엔드와 테스트용 PostgreSQL·Redis에 쿠키를 자동 관리하는 HTTP 클라이언트로 가입 → 로그인 → CSRF 재발급 → 갱신 → 재갱신 요청. 갱신 응답마다 두 인증 쿠키가 교체되고, 자동 저장된 새 Refresh Token으로 다음 갱신에서 빈 204를 반환하는지 확인
- [x] 20\. 속성 기반 테스트 — 실제 Redis에서 같은 계정의 두 세션을 번갈아 갱신하고, 이전 토큰 중 하나를 다시 제출하는 순서를 고정 시드로 생성. 세션마다 최신 토큰만 갱신에 성공하며, 재사용이 발생한 세션의 최신 토큰은 거절되고 다른 세션의 최신 토큰은 계속 유효함을 확인
- [x] 21\. 차등 테스트 — 동일한 갱신 기준 시각과 최초 로그인 기준 절대 만료 시각을 Java 계산과 Redis 교체에 적용. 비활동 만료가 먼저인 경우와 절대 만료가 먼저인 경우에 Java 결과, Redis 교체 결과, 세션·현재 해시 조회 키의 `PEXPIRETIME`을 밀리초 단위로 대조
- [x] 22\. [테스트 코드 정책](../policies/테스트코드_정책.md#테스트가-결함을-잡는지-확인하는-절차)에 따라 신규·변경 테스트 정상 통과, 갱신 쿠키 누락·만료 상한 누락·세션 폐기 누락 등 대상 결함에서 예상한 검증 실패, 복구 후 재통과 결과 기록. 생성 입력 실패 시 시드와 재현 입력 기록

### PR 준비

- [x] 23\. [API 목록](../project/api_명세.md)과 인증 명세를 구현 및 OpenAPI와 대조하고 문서 링크 검사
- [x] 24\. 테스트용 PostgreSQL과 Redis에서 백엔드 전체 테스트 실행 및 빌드·`spotlessCheck` 결과 기록
- [x] 25\. [코드 리뷰 체크리스트](../policies/코드리뷰_체크리스트.md)에 따라 동시성, 세션 격리, 토큰 원문 노출 및 임시 결함 잔여 여부 검토
- [ ] 26\. PR 본문에 `Closes #3`을 넣어 이슈 연결

## 구현 이해 순서

| 순서 | 파일 | 확인할 내용 |
| --- | --- | --- |
| 1 | [SecurityConfig](../../Backend/src/main/java/com/ImJhoon/placeDiary/global/config/SecurityConfig.java) | 갱신 POST 접근 허용 및 CSRF 검증 |
| 2 | [AuthController](../../Backend/src/main/java/com/ImJhoon/placeDiary/domain/auth/controller/AuthController.java) | `refresh`의 쿠키 입력과 성공 응답 |
| 3 | [TokenService](../../Backend/src/main/java/com/ImJhoon/placeDiary/domain/auth/service/TokenService.java) | `refresh`의 해시 계산, JWT 발급 및 Redis 만료 시각 사용 |
| 4 | [TokenStateRepository](../../Backend/src/main/java/com/ImJhoon/placeDiary/domain/auth/repository/TokenStateRepository.java) | `rotate`의 원자적 해시 교체와 재사용 시 세션 폐기 |
| 5 | [AuthIntegrationTest](../../Backend/src/test/java/com/ImJhoon/placeDiary/domain/auth/AuthIntegrationTest.java), [AuthRefreshE2ETest](../../Backend/src/test/java/com/ImJhoon/placeDiary/domain/auth/AuthRefreshE2ETest.java) | 만료 경계, 동시 요청, 실제 HTTP의 쿠키 자동 저장과 재갱신 |
| 6 | [TokenServiceTest](../../Backend/src/test/java/com/ImJhoon/placeDiary/domain/auth/service/TokenServiceTest.java), [TokenServiceIntegrationTest](../../Backend/src/test/java/com/ImJhoon/placeDiary/domain/auth/service/TokenServiceIntegrationTest.java), [TokenStateRepositoryIntegrationTest](../../Backend/src/test/java/com/ImJhoon/placeDiary/domain/auth/repository/TokenStateRepositoryIntegrationTest.java) | 생성한 만료 시각·재사용 순서와 Java·Redis의 만료 시각 대조 |

## 검증 기록과 남은 작업

- 선행 작업 — [PR #30](https://github.com/ImJhoon/place-diary/pull/30) 병합 확인
- 1번 Redis 조회 경로 — `TokenService`와 동일한 방식으로 쿠키의 원문을 SHA-256으로 해시해 `auth:refresh:<해시>`에서 세션 UUID 조회. `auth:session:<세션 UUID>`에서 `사용자UUID:현재해시:절대만료epochMillis` 조회 후 제출한 토큰의 해시와 현재 해시 대조. 갱신 만료 계산에는 세션에 저장된 절대 만료 시각 사용
- 1번 확인 근거 — `TokenStateRepository.register`의 두 키 저장 형식과 `PXAT` 만료 시각 확인. `AuthIntegrationTest.loginAndCheckSession`의 토큰 해시 → 세션 UUID → 세션 값 조회 및 두 키의 동일 만료 시각 검증 코드 대조
- 2번 Redis 만료 처리 — `TokenStateRepository`의 세션 저장 Lua 함수에서 교체된 해시의 조회 키를 최초 로그인 기준 절대 만료까지 유지. 세션과 현재 해시 조회 키에는 갱신 만료 시각 적용. 이전 해시가 가리키는 세션의 유효성 확인은 3번 갱신 스크립트에서 처리
- 2번 결함 검증 — `TokenStateRepositoryIntegrationTest`에서 이전 해시의 TTL을 갱신 만료 시각으로 잘못 설정했을 때 첫 번째 이전 해시의 절대 만료 시각 검증 실패 확인
- 2번 복구 검증 — `./scripts/check-project.ps1 -Base origin/main`에서 신규 Redis 통합 테스트, 전체 백엔드 테스트, 빌드, Spotless 통과
- 3번 Redis 교체 — `TokenStateRepository.rotate`의 Lua 스크립트에서 제출 해시와 세션의 연결, 유효기간, 현재 해시 일치를 재확인하고 세션의 현재 해시와 새 조회 키를 한 번에 교체. 갱신 만료 시각에 최초 로그인 기준 절대 만료 상한 적용
- 3번 결함 검증 — 현재 해시 대조 제거 시 두 요청 모두 교체에 성공해 `onlyOneConcurrentRotationCanReplaceTheCurrentHash` 실패 확인
- 3번 복구 검증 — `./scripts/check-project.ps1 -Base origin/main`에서 동일 토큰 동시 교체 한 건 성공, 세션이 없는 해시 거부, 절대 만료 상한 검증을 포함한 전체 백엔드 테스트·빌드·Spotless 통과
- 4번 세션 폐기 — 유효한 세션의 현재 해시와 제출한 해시가 다르면 같은 Redis 스크립트에서 해당 세션 키 삭제. 연결된 해시 조회 키에는 기존 TTL 적용, 세션이 없어 최신 토큰으로도 갱신 불가
- 4번 수정 전 검증 — 순차 재사용과 동시 재사용 모두에서 세션이 남아 통합 테스트 2건 실패 확인
- 4번 수정 후 검증 — `./scripts/check-project.ps1 -Base origin/main`에서 최신 토큰 갱신 거부와 같은 계정의 다른 세션 갱신 성공을 포함한 전체 백엔드 테스트·빌드·Spotless 통과
- 5번 토큰 발급 — `TokenService.refresh`에서 Redis 교체 결과의 사용자 ID로 15분짜리 JWT 서명. 로그인과 서명·난수 생성·비활동 만료 계산 공유, Redis에서 확정한 갱신 만료 시각을 쿠키 발급용 `IssuedTokens`에 전달
- 5번 결함 검증 — 절대 만료까지 6일 남은 세션에서 Redis 만료 시각 대신 비활동 만료 14일을 반환하면 `TokenServiceIntegrationTest`의 만료 시각 검증 실패 확인
- 5번 복구 검증 — `./scripts/check-project.ps1 -Base origin/main`에서 JWT 서명·수명, Redis 키와 발급 결과의 만료 시각 일치, 누락·미등록 토큰 거절을 포함한 전체 백엔드 테스트·빌드·Spotless 통과
- 6번 보안 설정 — `POST /api/v1/auth/refresh`를 Access Token 없이 허용하고 HTTP 세션 기반 CSRF 검증 유지
- 6번 검증 — `SecurityConfigTest`에서 허용 설정 전 정상 CSRF 요청의 401 응답 확인. 변경 후 같은 요청의 처리 진입, CSRF 누락·오류 시 403, 같은 경로의 GET 요청 시 401 확인
- 7번 갱신 응답 — `AuthController.refresh`에서 본문 없이 `refreshToken` 쿠키를 받아 처리. 성공 시 로그인과 같은 속성의 인증 쿠키 두 개와 빈 204 응답, 누락·무효·재사용 시 공통 401 응답
- 8번 OpenAPI — 필수 `refreshToken` 쿠키와 `X-CSRF-TOKEN` 헤더, 빈 204 응답과 `Set-Cookie`, 401·403 응답, 동시 재사용에 따른 세션 폐기 명시
- 9번 테스트 준비와 정리 — 기존 가입·로그인·CSRF 준비 절차 활용. 발급 응답에서 수집한 Redis 키로 세션 폐기 후 남은 해시 조회 키까지 정리
- 7·8번 결함 검증 — 갱신 성공 응답에서 Access Token 쿠키를 빼고 OpenAPI에서 403 응답을 누락했을 때 각각의 통합 테스트 실패 확인
- 6~9번 전체 검증 — `./scripts/check-project.ps1 -Base origin/main`에서 백엔드 전체 테스트·빌드·Spotless 통과. 전체 테스트 종료 후 테스트용 Redis `DBSIZE`가 0임을 확인
- 기존 검증 활용 — `AuthIntegrationTest`의 갱신 응답·오류·OpenAPI, `TokenServiceIntegrationTest`의 JWT와 Redis 만료 시각, `TokenStateRepositoryIntegrationTest`의 Redis 교체·재사용·세션 격리·동시 요청 검증을 해당 조건의 근거로 재사용
- 10·13·14번 — 서명은 유효하지만 만료된 Access Token과 Access Token 누락을 각각 검증. 빈 204, 두 쿠키와 새 JWT의 사용자·15분 수명, Refresh Token 누락·만료·미등록 시 401, CSRF 누락·오류 시 403 및 같은 토큰으로 이후 갱신 성공 확인
- 11번 — 시드 `30311`로 갱신 시각 512개 생성. 16일째 전후 1ms와 12일째·24일째 갱신 예시 포함, 비활동·절대 만료 중 이른 시각 적용 확인
- 12번 — Redis 기준으로 비활동·절대 만료 전후의 세션을 구성해 만료 직전 204와 만료 도달 후 401 확인. 성공 시 세션·새 해시의 `PEXPIRETIME` 일치, 쿠키 `Max-Age`와 초 단위 대조
- 15·16·17번 — 최초 해시의 비활동 기한 경과 후 재사용이 연결 세션만 폐기하는지 확인. 실제 Redis를 사용하는 동시 HTTP 요청 두 건에서 204·401 각 한 건과 새 토큰 갱신 거절 확인
- 18·19번 — `/v3/api-docs`에서 쿠키·CSRF·응답 계약 확인. 테스트용 로컬 HTTP 서버에서 Java HTTP 클라이언트가 쿠키를 자동 저장해 가입·로그인·CSRF 재발급·두 차례 갱신에 성공함을 확인
- 20·21번 — 시드 `30420`으로 같은 계정의 두 세션에 대한 갱신·재사용 순서 24개 생성 및 세션 격리 확인. Java 계산과 실제 Redis 만료 시각을 비활동·절대 만료 우선 조건에서 밀리초 단위로 대조
- 22번 — 갱신 Access Token 쿠키 누락, Java 절대 만료 상한 누락, Redis 절대 만료 상한 누락, 세션 폐기 누락을 각각 적용해 테스트 실패 확인. Redis 상한 누락은 절대 만료까지 6일 남은 입력, 세션 폐기 누락은 시드 `30420`의 첫 번째 시나리오에서 재현. 원상 복구 후 `./scripts/check-project.ps1 -Base origin/main`에서 테스트 56개, 빌드, Spotless 통과 및 테스트용 Redis 잔여 키 0개 확인
- 23~25번 PR 준비 — `main`의 커밋 `8861062` 기준으로 API 목록·인증 명세·OpenAPI 대조, 전체 검증 결과 확인. Redis 원자적 갱신과 세션 격리, 해시 저장, 임시 결함 복구 상태 검토
- 남은 작업 — 26번 GitHub PR 생성 시 본문에 `Closes #3`과 작업 기록 링크 추가
