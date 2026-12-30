# 인증 API 명세서

[API 목록](../project/api_명세.md) · [공통 API 규칙](./공통_api_규칙.md) · [회원가입과 로그인 정책](../policies/로그인_정책.md)

## 인증 쿠키와 요청 규칙

- 아래 경로의 공통 접두사는 `/api/v1`이다.
- 로컬 로그인, 소셜 로그인 콜백 또는 토큰 갱신이 성공하면 서버는 두 인증 쿠키를 각각 `Set-Cookie`로 설정한다.
- 두 쿠키에는 `HttpOnly`, `SameSite=Lax`를 적용하고 운영 환경에서는 HTTPS와 `Secure`를 사용한다.
- 모든 `POST` 요청은 같은 브라우저 세션에서 [발급받은 CSRF 토큰](#csrf-토큰-발급)을 `X-CSRF-TOKEN` 헤더로 보낸다. 누락되거나 유효하지 않으면 `403 CSRF_INVALID`를 반환한다.

| 쿠키 | 용도 | 경로 | 쿠키 만료 시각 |
| --- | --- | --- | --- |
| `accessToken` | 보호된 API 요청에 사용하는 서명된 JWT | `/api/v1` | 해당 토큰 발급 시각부터 15분 후 |
| `refreshToken` | 갱신과 로그아웃에 사용하는 난수 토큰 | `/api/v1/auth` | 발급 시각부터 14일 후와 최초 로그인 시각부터 30일 후 중 이른 시각 |

Access Token은 JWT 자체로 검증한다. Redis에서는 Refresh Token 세션을 관리한다. 세부 기준은 [인증 토큰 정책](../policies/로그인_정책.md#인증-토큰)을 따른다.

## 인증 데이터

| 객체 | 필드 | 타입 | 설명 |
| --- | --- | --- | --- |
| 자격 증명 | `identifier` | 이메일 문자열 | 필수. 로컬 가입과 로그인에 사용하는 이메일 |
| 자격 증명 | `password` | 문자열 | 필수. 로컬 계정 비밀번호 |
| 이메일 인증 | `emailVerificationToken` | 문자열 | 로컬 계정 등록에 필수. 이메일 인증 링크에 포함된 일회용 토큰 |
| 사용자 | `id` | UUID 문자열 | 로그인하거나 등록한 사용자 ID |
| CSRF 토큰 | `token` | 문자열 | 쓰기 요청에 사용할 토큰 |

## CSRF 토큰 발급

`GET /auth/csrf`

- 요청은 본문이 없으며 로그인 전에도 호출할 수 있다.
- 성공 응답은 `200 OK`와 `{"token": "..."}`이다.
- 로그인 또는 로그아웃 후에는 CSRF 토큰을 다시 조회한다.

## 로컬 가입 이메일 인증 요청

`POST /auth/register/email-verification`

- 로그인 전에 CSRF 토큰과 JSON 본문을 보낸다. 본문에는 가입에 사용할 `identifier` 이메일을 담는다.
- 이메일 형식이 유효하면 메일 발송을 접수하고 등록 여부와 관계없이 본문 없이 `202 Accepted`를 반환한다. 화면에는 공통으로 “메일함에서 가입 또는 로그인 안내를 확인해 주세요.”라는 문구와 **로그인으로 돌아가기** 버튼을 표시한다.
- 가입 가능한 주소에는 발급 후 10분간 유효한 일회용 토큰이 포함된 인증 링크를 보낸다. 링크를 열면 로컬 계정 등록 화면으로 이동하며, 서버는 계정 등록 요청 시 토큰의 만료 여부를 확인한다.
- 이미 등록된 주소에는 가입 시 선택한 로그인 방법과 로그인 화면 링크를 이메일로 안내한다. 로컬 계정에는 이메일과 비밀번호로 로그인하는 방법을, 소셜 계정에는 가입에 사용한 제공자로 로그인하는 방법을 안내한다.
- 이메일이 누락되었거나 형식이 잘못되면 `400 VALIDATION_FAILED`와 `fieldErrors`의 `identifier` 필드 오류를 반환한다.

```json
{
  "identifier": "demo@example.com"
}
```

## 로컬 계정 등록

`POST /auth/register`

- 로그인 전에 CSRF 토큰과 JSON 본문을 보낸다. 본문에는 `identifier`, `password`, 인증 링크의 `emailVerificationToken`을 담는다.
- `password`는 영문 대소문자, 숫자, ASCII 특수기호(`U+0021`~`U+007E`)로 구성된 8자 이상 64자 이하의 문자열이다. 허용 문자 하나를 1자로 센다. 값이 누락됐거나 빈 문자열이거나 문자·길이 기준을 위반하면 `400 VALIDATION_FAILED`와 `fieldErrors`의 `password` 필드 오류를 반환한다. [로컬 계정 정책](../policies/로그인_정책.md#로컬-계정)
- 정규화한 이메일에 대해 발급한 유효한 토큰을 확인한 뒤 계정을 생성한다. 등록에 사용한 토큰은 무효화하고 `201 Created`와 사용자 객체를 반환한다. 등록한 사용자는 별도 로그인 요청으로 두 토큰을 발급받는다.
- 토큰이 없거나 유효하지 않으면 `400 VALIDATION_FAILED`와 `fieldErrors`의 `emailVerificationToken` 필드 오류를 반환한다. 만료되거나 이미 사용된 토큰, 다른 이메일로 발급된 토큰도 유효하지 않다. 사용자는 인증 메일을 다시 요청할 수 있다.
- 등록 요청의 이메일 인증 토큰이 유효하고, 링크를 발급한 뒤 같은 이메일이 먼저 등록됐으면 `409 IDENTIFIER_ALREADY_EXISTS`를 반환한다. 화면에서는 기존 로그인 방법을 이메일로 받으려면 [가입 이메일 인증 요청](#로컬-가입-이메일-인증-요청)을 다시 진행하도록 안내한다.

```json
{
  "identifier": "demo@example.com",
  "password": "example-password",
  "emailVerificationToken": "example-email-verification-token"
}
```

## 로컬 로그인

`POST /auth/login`

- 요청 본문에 `identifier`와 `password`를 JSON으로 보낸다.
- 가입 시 선택한 로그인 방식이 로컬인 계정에 [로컬 계정 정책](../policies/로그인_정책.md#로컬-계정)을 적용한다.

```json
{
  "identifier": "demo@example.com",
  "password": "example-password"
}
```

| 결과 | 응답 |
| --- | --- |
| 로그인 성공 | `200 OK`, 사용자 객체와 [인증 쿠키 두 개](#인증-쿠키와-요청-규칙) |
| 로그인 정보 불일치 | `401 INVALID_CREDENTIALS` |

성공 응답 본문 예시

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

- 인증 제공자가 리다이렉트로 전달한 인증 결과를 [소셜 계정 정책](../policies/로그인_정책.md#소셜-계정)에 따라 검증한다.
- 서버는 `302`와 함께 `Location` 헤더로 이동할 화면을 지정한다.

| 결과 | 이동할 화면과 처리 |
| --- | --- |
| 기존 계정 로그인 또는 신규 가입 성공 | [인증 쿠키 두 개](#인증-쿠키와-요청-규칙)를 설정하고 내 지도로 이동 |
| 신규 가입에 필요한 검증된 이메일 없음 | 로그인 화면으로 이동하며 `Location`의 쿼리에 `reason=verified_email_required` 포함 |
| 가입하려는 이메일이 이미 등록됨 | 가입을 거절하고 로그인 화면에서 기존 로그인 방식 안내 |
| 제공자 인증 실패 | 로그인 화면으로 이동 |

`reason=verified_email_required`를 받은 로그인 화면은 이메일을 확인할 수 없다는 메시지와 로컬 회원가입 버튼을 표시한다. 버튼을 누르면 [로컬 가입 이메일 인증](#로컬-가입-이메일-인증-요청)부터 진행한다.

## 토큰 갱신

`POST /auth/refresh`

- `refreshToken` 쿠키가 필요하며 요청 본문은 없다.
- 같은 HTTP 세션에서 발급한 CSRF 토큰을 `X-CSRF-TOKEN` 헤더에 보낸다. 로그인 직후에는 [CSRF 토큰을 다시 발급](#csrf-토큰-발급)받는다.
- `accessToken` 쿠키가 없거나 만료된 경우에도 갱신할 수 있다.
- 갱신해도 최초 로그인 기준의 절대 만료 시각은 연장되지 않는다. [토큰 유효기간](../policies/로그인_정책.md#유효기간)

| 결과 | 응답과 처리 |
| --- | --- |
| 갱신 성공 | 사용한 Refresh Token을 무효화하고 [두 인증 쿠키](#인증-쿠키와-요청-규칙)를 교체한 뒤 본문 없이 `204 No Content` 반환 |
| Refresh Token 누락·만료 또는 유효하지 않은 값 | `401 UNAUTHENTICATED` |
| 이미 교체된 Refresh Token 재사용 | 해당 로그인 세션 전체를 폐기하고 `401 UNAUTHENTICATED` 반환 |
| CSRF 토큰 누락 또는 불일치 | 토큰을 교체하지 않고 `403 CSRF_INVALID` 반환 |

같은 Refresh Token으로 여러 요청을 동시에 보내면 첫 갱신이 성공한 뒤 후속 요청이 [재사용으로 처리](../policies/로그인_정책.md#refresh-token-재사용-탐지)된다. 이때 첫 응답에서 받은 새 Refresh Token도 사용할 수 없으므로 클라이언트는 갱신 요청을 한 번에 하나만 보낸다.

## 현재 사용자 조회

`GET /auth/me`

- `accessToken` 쿠키가 필요하며 요청 본문은 없다.
- [JWT 검증](../policies/로그인_정책.md#보호된-api-요청-인증)에 성공하면 `200 OK`와 사용자 객체를 반환한다.
- 쿠키가 없거나 JWT 검증에 실패하면 `401 UNAUTHENTICATED`를 반환한다.

## 로그아웃

`POST /auth/logout`

- 요청 본문은 없다. `accessToken`과 `refreshToken` 쿠키는 모두 선택 사항이다.
- 서버는 [로그아웃 정책](../policies/로그인_정책.md#로그아웃)에 따라 식별 가능한 현재 로그인 세션을 폐기한다.

| 처리 결과 | 응답 |
| --- | --- |
| 로그아웃 성공 (Refresh Token 누락·만료 포함) | 두 인증 쿠키를 만료시키고 본문 없이 `204 No Content` 반환 |
| Redis 오류로 세션 조회 또는 폐기 실패 | `500 INTERNAL_ERROR` |

성공하면 `accessToken`은 `/api/v1`, `refreshToken`은 `/api/v1/auth` 경로에서 각각 `Max-Age=0`으로 만료시킨다.

로그아웃 전에 복사된 Access Token은 만료 시각까지 유효할 수 있다. Refresh Token이 없어 식별할 수 없는 세션은 서버에 남을 수 있다.

## 구현 전 결정 사항

- 지원할 소셜 로그인 제공자
