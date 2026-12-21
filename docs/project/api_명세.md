# MVP API 명세서

상태는 초안이다. API 경로의 공통 접두사는 `/api/v1`이다. 아래 표에서 API를 선택하면 요청, 성공 응답, 오류 조건을 확인할 수 있다.

[요구사항 명세서](./요구사항_명세서.md) · [공통 요청·응답 규칙](../api/공통_api_규칙.md)

내 지도의 초기 중심에 사용할 기기 위치는 브라우저의 Geolocation API로 조회한다. 저장된 핀은 장소 API의 `GET /places`로 조회한다. [장소 API 명세](../api/장소_api_명세.md)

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
