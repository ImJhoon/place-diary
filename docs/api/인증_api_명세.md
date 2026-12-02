# 인증 API 명세서

[API 목록](../api_명세.md) · [공통 API 규칙](./공통_api_규칙.md) · [회원가입과 로그인 정책](../policies/로그인_정책.md)

로컬 로그인과 소셜 로그인 모두 성공 시 Access Token과 Refresh Token을 각각 쿠키에 담아 발급한다. Access Token은 서비스가 서명한 JWT이고, 두 토큰의 유효 상태는 Redis에서 관리한다. [인증 토큰 정책](../policies/로그인_정책.md#인증-토큰)

## 인증 데이터

| 객체 | 필드 | 타입 | 설명 |
| --- | --- | --- | --- |
| 자격 증명 | `identifier` | 이메일 문자열 | 필수. 로컬 가입과 로그인에 사용하는 이메일 |
| 자격 증명 | `password` | 문자열 | 필수. 로컬 계정 비밀번호 |
| 사용자 | `id` | UUID 문자열 | 로그인하거나 등록한 사용자 ID |
| CSRF 토큰 | `token` | 문자열 | 쓰기 요청에 사용할 토큰 |

## CSRF 토큰 발급

`GET /auth/csrf`

- 요청은 본문이 없으며 로그인 전에도 호출할 수 있다.
- 성공 응답은 `200 OK`와 `{"token": "..."}`이다.
- 로그인 또는 로그아웃 후에는 CSRF 토큰을 다시 조회한다.

## 로컬 계정 등록

`POST /auth/register`

- 요청은 로그인 전에 호출하며 CSRF 토큰과 JSON 자격 증명을 보낸다.
- 성공 응답은 `201 Created`와 사용자 객체다. 등록한 사용자는 별도 로그인 요청으로 두 토큰을 발급받는다.
- 정규화한 이메일이 기존 로컬 또는 소셜 계정에 등록되어 있으면 `409 IDENTIFIER_ALREADY_EXISTS`를 반환한다.

## 로컬 로그인

`POST /auth/login`

요청은 CSRF 토큰과 JSON 자격 증명을 보낸다.

```json
{
  "identifier": "demo@example.com",
  "password": "example-password"
}
```

성공 시 두 토큰 쿠키를 설정하고 `200 OK`와 사용자 객체를 반환한다. 자격 증명이 유효하지 않으면 `401 INVALID_CREDENTIALS`를 반환한다.

```json
{
  "id": "0f406827-d8ae-487e-aeab-4b1a179d7754"
}
```

## 소셜 로그인 시작

`GET /auth/oauth2/{provider}`

- 요청은 경로에 허용된 인증 제공자의 식별자를 넣는다. 본문은 없으며 로그인 전에도 호출할 수 있다.
- 성공 시 `302`와 인증 제공자 페이지를 가리키는 `Location` 헤더를 반환한다.

## 소셜 로그인 콜백

`GET /auth/oauth2/{provider}/callback`

- 요청에는 인증 제공자가 리다이렉트하면서 전달한 인증 결과가 들어 있다. 서버에서 결과를 검증하고 제공자와 사용자 ID로 기존 소셜 계정을 조회한다.
- 기존 소셜 계정으로 로그인하거나 검증된 이메일로 가입을 완료하면 두 토큰 쿠키를 설정하고 `302`로 내 지도로 이동한다.
- 가입에 사용할 이메일이 이미 등록되어 있으면 가입을 거절하고 `302`로 로그인 화면에 돌아가 기존 로그인 방식 사용을 안내한다. 인증 실패 시에도 로그인 화면으로 이동한다.

## 토큰 갱신

`POST /auth/refresh`

- 요청에는 유효한 Refresh Token 쿠키와 CSRF 토큰이 필요하며 본문은 없다. Access Token이 만료된 상태에서도 갱신할 수 있다.
- 서버는 Refresh Token의 유효 상태를 Redis에서 확인한다. 성공 시 사용한 Refresh Token을 무효화하고 새 Access Token과 Refresh Token을 각 쿠키에 담아 설정한 뒤 본문 없이 `204 No Content`를 반환한다.
- Refresh Token이 없거나 유효하지 않으면 `401 UNAUTHENTICATED`를 반환한다.

## 현재 사용자 조회

`GET /auth/me`

- 요청에는 유효한 Access Token 쿠키가 필요하고 본문은 없다.
- 성공 응답은 `200 OK`와 사용자 객체다. Access Token이 없거나 검증에 실패하면 `401 UNAUTHENTICATED`를 반환한다.

## 로그아웃

`POST /auth/logout`

- 요청에는 유효한 Access Token 또는 Refresh Token과 CSRF 토큰이 필요하고 본문은 없다.
- 성공 시 현재 로그인에 속한 토큰을 Redis에서 즉시 무효화하고 두 쿠키를 지운 뒤 본문 없이 `204 No Content`를 반환한다.

## 구현 전 결정 사항

- 지원할 소셜 로그인 제공자
