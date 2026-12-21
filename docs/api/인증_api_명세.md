# 인증 API 명세서

[API 목록](../project/api_명세.md) · [공통 API 규칙](./공통_api_규칙.md) · [회원가입과 로그인 정책](../policies/로그인_정책.md)

로컬 로그인과 소셜 로그인 모두 성공 시 Access Token과 Refresh Token을 각각 쿠키에 담아 발급한다. 두 토큰은 로그인 성공 시각부터 각각 15분과 30일 후에 만료된다. Access Token은 서비스가 서명한 JWT이고, 두 토큰의 유효 상태는 Redis에서 관리한다. [인증 토큰 정책](../policies/로그인_정책.md#인증-토큰)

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
- 가입 가능한 주소에는 일회용 토큰이 포함된 인증 링크를 보낸다. 링크를 열면 로컬 계정 등록 화면으로 이동한다.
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
- 신규 사용자의 검증된 이메일을 받지 못했으면 로그인 화면을 가리키는 `Location`에 `reason=verified_email_required`를 넣어 `302`를 반환한다. 로그인 화면은 이메일을 확인할 수 없다는 메시지와 로컬 회원가입 버튼을 표시한다. 사용자가 버튼을 누르면 [로컬 가입 이메일 인증](#로컬-가입-이메일-인증-요청)부터 진행한다.
- 가입에 사용할 이메일이 이미 등록되어 있으면 가입을 거절하고 `302`로 로그인 화면에 돌아가 기존 로그인 방식 사용을 안내한다. 인증 실패 시에도 로그인 화면으로 이동한다.

## 토큰 갱신

`POST /auth/refresh`

- 요청에는 유효한 Refresh Token 쿠키와 CSRF 토큰이 필요하며 본문은 없다. Access Token이 만료된 상태에서도 갱신할 수 있다.
- 서버는 Refresh Token의 유효 상태를 Redis에서 확인한다. 성공 시 사용한 Refresh Token을 즉시 무효화하고 새 Access Token과 Refresh Token을 각 쿠키에 담아 설정한 뒤 본문 없이 `204 No Content`를 반환한다.
- 새 Access Token은 갱신 성공 시각부터 15분, 새 Refresh Token은 같은 시각부터 30일 후에 만료된다. 각 쿠키의 만료도 해당 토큰의 만료 시각에 맞춘다.
- Refresh Token이 없거나 유효하지 않으면 `401 UNAUTHENTICATED`를 반환한다. 만료된 토큰과 이미 갱신에 사용한 토큰도 이 응답을 받는다.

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
- 인증 메일 발송 서비스와 인증 링크 유효기간
