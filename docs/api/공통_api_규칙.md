# 공통 API 규칙

[API 목록](../project/api_명세.md)

## 요청과 응답

- 기본 경로는 `/api/v1`이다. 로컬 Docker 환경에서는 `http://127.0.0.1:8080/api/v1`을 사용한다.
- 일반 JSON 요청과 응답은 `application/json`을 사용한다.
- 장소 등록, 방문 추가, 방문 수정은 사진 첨부 여부와 관계없이 `multipart/form-data`를 사용한다. 필수 `data` 파트는 `application/json`이다. 선택 `photo` 파트에는 이미지 파일 한 개와 해당 이미지의 `Content-Type`을 보낸다.
- API 식별자는 서버가 발급하는 UUID 문자열이다. 응답에 값이 없는 `photoUrl`, `mood`, `memo`는 `null`로 반환한다. 화면에서는 해당 항목을 생략한다.

## 인증과 접근 범위

장소, 방문, 사진 API에는 유효한 Access Token 쿠키가 필요하다. 서버는 인증한 사용자의 소유 범위에서만 데이터를 조회하거나 변경한다. 데이터가 없거나 사용자 소유가 아니면 같은 `404`를 반환한다. 방문 ID가 요청 경로의 장소에 속하지 않는 경우도 `404`다. [인증 토큰 정책](../policies/로그인_정책.md#인증-토큰)

`POST`, `PATCH`, `DELETE` 요청에는 [발급받은 CSRF 토큰](./인증_api_명세.md#csrf-토큰-발급)을 `X-CSRF-TOKEN` 헤더에 보낸다.

## 오류 응답

JSON 오류 응답의 `code`는 프론트엔드에서 오류를 분기하는 데 사용한다. 필드 검증 오류는 `fieldErrors`에 담고, 필드별 오류가 없으면 빈 배열을 반환한다.

```json
{
  "code": "VALIDATION_FAILED",
  "message": "입력값을 확인해 주세요.",
  "fieldErrors": [
    { "field": "firstVisit.visitDate", "message": "방문 날짜를 입력해 주세요." }
  ]
}
```

| HTTP 상태 | 오류 코드 | 상황 |
| --- | --- | --- |
| `400` | `VALIDATION_FAILED` | 입력값, 필수 파트 또는 사진 수정 옵션이 잘못됨 |
| `401` | `UNAUTHENTICATED` | 요청에 필요한 Access Token 또는 Refresh Token의 누락이나 검증 실패 |
| `401` | `INVALID_CREDENTIALS` | 로그인 정보 불일치 |
| `403` | `CSRF_INVALID` | 쓰기 요청의 CSRF 토큰이 없거나 유효하지 않음 |
| `404` | `RESOURCE_NOT_FOUND` | 데이터가 없거나 현재 사용자가 소유하지 않음 |
| `409` | `IDENTIFIER_ALREADY_EXISTS` | 유효한 토큰으로 로컬 계정 등록을 요청했으며 인증 링크 발급 뒤 같은 이메일이 먼저 등록됨 |
| `413` | `PHOTO_TOO_LARGE` | 첨부 사진이 허용 용량을 초과함 |
| `415` | `UNSUPPORTED_MEDIA_TYPE` | 요청 또는 첨부 사진의 매체 형식을 지원하지 않음 |
| `503` | `PHOTO_STORAGE_UNAVAILABLE` | 사진을 일시적으로 저장할 수 없음 |
| `500` | `INTERNAL_ERROR` | 서버에서 요청을 완료할 수 없음 |
