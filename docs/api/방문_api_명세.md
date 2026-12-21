# 방문 API 명세서

[API 목록](../project/api_명세.md) · [공통 API 규칙](./공통_api_규칙.md) · [장소 API 명세서](./장소_api_명세.md)

## 방문 데이터

| 필드 | 타입 | 규칙 |
| --- | --- | --- |
| `id` | UUID 문자열 | 서버가 발급하는 방문 ID |
| `visitDate` | 날짜 문자열 | 새 기록에 필수. 실제 날짜를 `YYYY-MM-DD` 형식으로 전송 |
| `mood` | 문자열 또는 `null` | 선택. 허용된 기분 코드 하나 |
| `memo` | 문자열 또는 `null` | 선택. 짧은 메모 |
| `photoUrl` | 문자열 또는 `null` | 사진이 있으면 인증이 필요한 사진 조회 경로 |

새 기록의 날짜 기본값은 프론트엔드에서 사용자 현지 날짜 기준 오늘을 채워 전송한다. 장소 상세의 방문 기록과 핀 미리보기는 방문 날짜 내림차순, 등록 시각 내림차순, 방문 ID 내림차순을 적용한다. 방문 날짜를 수정한 뒤에도 같은 순서로 정렬한다. 아래 `CALM`은 설명용 코드다.

방문 객체의 응답 예시는 다음과 같다.

```json
{
  "id": "b024d861-83b9-4a6d-8d3d-f80cc89c7a9b",
  "visitDate": "2026-11-28",
  "mood": "CALM",
  "memo": "비가 그칠 때까지 창가에 앉아 있었다.",
  "photoUrl": "/api/v1/places/8b51b1ff-fe14-436f-9994-fa6de51454ef/visits/b024d861-83b9-4a6d-8d3d-f80cc89c7a9b/photo"
}
```

## 방문 추가

`POST /places/{placeId}/visits`

요청은 `multipart/form-data`다. `data`에는 `visitDate`, `mood`, `memo`를 보낼 수 있다. 날짜만 있어도 저장할 수 있으며 사진을 첨부할 때는 `photo` 파트를 보낸다. 성공 시 `201 Created`와 새 방문 객체를 반환한다.

```json
{
  "visitDate": "2026-12-01"
}
```

## 방문 수정

`PATCH /places/{placeId}/visits/{visitId}`

요청은 `multipart/form-data`다. `data`에는 변경할 필드만 담는다. 생략한 필드는 기존 값을 유지한다. `mood`나 `memo`를 `null`로 보내면 해당 값을 지운다. 방문 날짜를 변경한다면 유효한 날짜가 필요하다. 성공 시 `200 OK`와 수정 후 방문 객체를 반환한다.

아래 예시는 기분을 지우고 첨부 사진을 제거한다.

```json
{
  "mood": null,
  "photoAction": "REMOVE"
}
```

| `data.photoAction` | `photo` 파트 | 처리 결과 |
| --- | --- | --- |
| `KEEP` 또는 생략 | 생략 | 기존 사진 유지 |
| `REPLACE` | 필수 | 기존 사진 교체 또는 사진 추가 |
| `REMOVE` | 생략 | 기존 사진 제거 |

방문마다 사진 한 장을 첨부할 수 있다. 사진 업로드가 실패하면 입력을 보존한 상태에서 재시도하거나 첨부를 제거한 뒤 다시 저장할 수 있다.

## 방문 삭제

`DELETE /places/{placeId}/visits/{visitId}`

요청은 본문이 없다. 성공 시 `200 OK`와 `placeDeleted`를 반환한다. 다른 방문이 남으면 `false`, 마지막 방문과 장소를 함께 삭제했으면 `true`다.

```json
{
  "placeDeleted": true
}
```

- 최신 방문을 삭제했지만 다른 기록이 남으면 해당 기록 중 정렬상 첫 번째 방문을 핀 미리보기에 표시한다.
- 마지막 방문 삭제 시 장소도 같은 트랜잭션에서 삭제한다. 같은 장소에 방문 추가와 삭제가 동시에 들어와도 방문 없는 핀이 남지 않아야 한다.
- 프론트엔드는 `placeDeleted`로 상세에 머무를지 내 지도로 돌아갈지 결정하고 지도 핀을 다시 조회한다.

## 방문 사진 조회

`GET /places/{placeId}/visits/{visitId}/photo`

요청에는 유효한 Access Token 쿠키와 경로의 장소·방문 ID가 필요하며 본문은 없다. 서버는 소유권을 확인한 뒤 비공개 객체 저장소에서 사진 원본을 읽어 `200 OK`로 반환한다. 응답 헤더에는 이미지의 실제 `Content-Type`과 `Cache-Control: private, no-store`를 보낸다. 사진이 없거나 방문을 삭제한 경우에는 `404 RESOURCE_NOT_FOUND`를 반환한다. [ERD](../project/ERD.md#visits)

## 구현 전 결정 사항

- 허용 이미지 형식과 최대 용량
- 기분 코드와 표시 문구, 메모 최대 길이
