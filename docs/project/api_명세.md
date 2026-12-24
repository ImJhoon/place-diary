# MVP API 명세서

상태는 초안이다. API 경로의 공통 접두사는 `/api/v1`이다. 아래 표에서 API를 선택하면 요청, 성공 응답, 오류 조건을 확인할 수 있다.

[요구사항 명세서](./요구사항_명세서.md) · [공통 요청·응답 규칙](../api/공통_api_규칙.md)

내 지도의 초기 중심에 사용할 기기 위치는 브라우저의 Geolocation API로 조회한다. 저장된 핀은 장소 API의 `GET /places`로 조회한다. [장소 API 명세](../api/장소_api_명세.md)

## 로컬 Swagger UI 테스트

백엔드가 구현한 API의 OpenAPI 명세는 springdoc으로 생성한다. 새 API를 구현하거나 변경할 때 실제 요청·응답과 Swagger 명세도 대조한다.

저장소 루트에서 로컬 백엔드와 PostgreSQL, Redis를 실행한다.

```powershell
docker compose -f Backend/compose.yml up -d --build --wait backend
```

아래 두 링크는 기본 포트 `8080`을 사용한다. `BACKEND_PORT`를 변경했다면 두 주소의 `8080`을 설정한 포트로 바꿔 접속한다.

- [Swagger UI](http://127.0.0.1:8080/swagger-ui.html)에서 요청을 직접 실행한다.
- [OpenAPI JSON](http://127.0.0.1:8080/v3/api-docs)에서 현재 구현된 명세를 확인한다.

### 로컬 회원가입·로그인 테스트 (#2)

같은 브라우저 탭과 호스트에서 다음 순서로 호출한다.

1. `GET /api/v1/auth/csrf`를 펼치고 **Try it out → Execute**를 누른다. `200` 응답의 `token` 값을 복사한다.
2. `POST /api/v1/auth/register`의 **Try it out**에서 `X-CSRF-TOKEN` 헤더에 복사한 값을 입력한다. 예시 이메일과 비밀번호를 사용하되 이미 가입한 이메일이면 다른 주소를 입력한다. **Execute** 후 `201`과 사용자 ID를 확인한다.
3. `POST /api/v1/auth/login`에서 같은 CSRF 토큰, 가입한 이메일과 비밀번호를 입력한다. `200`과 같은 사용자 ID를 확인한다. 브라우저 개발자 도구의 쿠키 또는 네트워크 응답에서 `accessToken`과 `refreshToken`을 확인할 수 있다.
4. 로그인 성공 후 `GET /api/v1/auth/csrf`를 다시 호출하고 새 토큰을 사용한다.

중복 이메일(409), 잘못된 가입 비밀번호(400), 불일치 로그인 정보(401), 유효하지 않은 CSRF 토큰(403)도 확인할 수 있다. 현재 #2 구현에서는 이메일 인증 없이 가입하며, #7에서 토큰 검증을 연결한다. 아래 API 목록은 최종 계약을 기록한다.

## API 목록

| 도메인 | 메서드 | 경로 | 성공 응답 | API |
| --- | --- | --- | --- | --- |
| 인증 | `GET` | `/auth/csrf` | `200` | [CSRF 토큰 발급](../api/인증_api_명세.md#csrf-토큰-발급) |
| 인증 | `POST` | `/auth/register/email-verification` | `202` | [로컬 가입 이메일 인증 요청](../api/인증_api_명세.md#로컬-가입-이메일-인증-요청) |
| 인증 | `POST` | `/auth/register` | `201` | [로컬 계정 등록](../api/인증_api_명세.md#로컬-계정-등록) |
| 인증 | `POST` | `/auth/login` | `200` | [로컬 로그인](../api/인증_api_명세.md#로컬-로그인) |
| 인증 | `GET` | `/auth/oauth2/{provider}` | `302` | [소셜 로그인 시작](../api/인증_api_명세.md#소셜-로그인-시작) |
| 인증 | `GET` | `/auth/oauth2/{provider}/callback` | `302` | [소셜 로그인 콜백](../api/인증_api_명세.md#소셜-로그인-콜백) |
| 인증 | `POST` | `/auth/refresh` | `204` | [토큰 갱신](../api/인증_api_명세.md#토큰-갱신) |
| 인증 | `GET` | `/auth/me` | `200` | [현재 사용자 조회](../api/인증_api_명세.md#현재-사용자-조회) |
| 인증 | `POST` | `/auth/logout` | `204` | [로그아웃](../api/인증_api_명세.md#로그아웃) |
| 장소 | `GET` | `/places` | `200` | [지도 핀 조회](../api/장소_api_명세.md#지도-핀-조회) |
| 장소 | `POST` | `/places` | `201` | [장소와 첫 방문 등록](../api/장소_api_명세.md#장소와-첫-방문-등록) |
| 장소 | `GET` | `/places/{placeId}` | `200` | [장소 상세 조회](../api/장소_api_명세.md#장소-상세-조회) |
| 장소 | `PATCH` | `/places/{placeId}` | `200` | [장소 수정](../api/장소_api_명세.md#장소-수정) |
| 방문 | `POST` | `/places/{placeId}/visits` | `201` | [방문 추가](../api/방문_api_명세.md#방문-추가) |
| 방문 | `PATCH` | `/places/{placeId}/visits/{visitId}` | `200` | [방문 수정](../api/방문_api_명세.md#방문-수정) |
| 방문 | `DELETE` | `/places/{placeId}/visits/{visitId}` | `200` | [방문 삭제](../api/방문_api_명세.md#방문-삭제) |
| 방문 | `GET` | `/places/{placeId}/visits/{visitId}/photo` | `200` | [방문 사진 조회](../api/방문_api_명세.md#방문-사진-조회) |
