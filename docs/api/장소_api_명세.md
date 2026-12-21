# 장소 API 명세서

[API 목록](../project/api_명세.md) · [공통 API 규칙](./공통_api_규칙.md) · [방문 API 명세서](./방문_api_명세.md)

내 지도의 카카오 지도 초기화와 Geolocation API를 통한 현재 위치 조회는 브라우저에서 처리한다. 장소를 저장할 때는 사용자가 핀으로 선택한 위도·경도를 서버에 보낸다.

## 장소 데이터

| 필드 | 타입 | 규칙 |
| --- | --- | --- |
| `id` | UUID 문자열 | 서버가 발급하는 장소 ID |
| `name` | 문자열 | 장소 등록 시 필수. 앞뒤 공백을 제외하고 한 글자 이상 |
| `latitude` | 숫자 | 장소 등록 시 필수. `-90`부터 `90`까지의 유한한 위도 |
| `longitude` | 숫자 | 장소 등록 시 필수. `-180`부터 `180`까지의 유한한 경도 |
| `latestVisit` | 방문 요약 객체 | 핀 조회 결과에 포함. `id`, `visitDate`, `mood`, `photoUrl`을 반환 |
| `visits` | 방문 객체 배열 | 장소 상세에 포함. [방문 데이터와 정렬 규칙](./방문_api_명세.md#방문-데이터)을 따름 |

## 지도 핀 조회

`GET /places`

요청은 본문이 없다. 성공 시 `200 OK`와 내 지도에 그릴 핀 목록을 반환한다. 핀 미리보기에는 `latestVisit`을 사용한다. 저장한 장소가 없으면 `{"places": []}`을 반환한다.

```json
{
  "places": [
    {
      "id": "8b51b1ff-fe14-436f-9994-fa6de51454ef",
      "name": "동네 카페",
      "latitude": 37.5665,
      "longitude": 126.978,
      "latestVisit": {
        "id": "b024d861-83b9-4a6d-8d3d-f80cc89c7a9b",
        "visitDate": "2026-11-28",
        "mood": "CALM",
        "photoUrl": "/api/v1/places/8b51b1ff-fe14-436f-9994-fa6de51454ef/visits/b024d861-83b9-4a6d-8d3d-f80cc89c7a9b/photo"
      }
    }
  ]
}
```

## 장소와 첫 방문 등록

`POST /places`

요청은 `multipart/form-data`다. 필수 `data` 파트에 장소 이름, 위도·경도, 첫 방문 정보를 담는다. `firstVisit.visitDate`는 필수이며 `mood`와 `memo`는 선택이다. 사진을 첨부할 경우 별도의 `photo` 파트를 보낸다.

```json
{
  "name": "동네 카페",
  "latitude": 37.5665,
  "longitude": 126.978,
  "firstVisit": {
    "visitDate": "2026-11-28",
    "mood": "CALM",
    "memo": "비가 그칠 때까지 창가에 앉아 있었다."
  }
}
```

장소와 첫 방문 저장이 모두 성공하면 `201 Created`와 [장소 상세 객체](#장소-상세-조회)를 반환한다. 어느 단계에서든 실패하면 새 핀이나 첫 방문이 조회 결과에 나타나지 않아야 한다.

## 장소 상세 조회

`GET /places/{placeId}`

요청에는 장소 ID를 경로에 넣으며 본문은 없다. 성공 시 `200 OK`와 장소 상세 객체를 반환한다. 상세 화면은 `visits` 배열 길이를 보고 삭제 확인 화면에서 핀이 함께 사라질지 안내할 수 있다.

```json
{
  "id": "8b51b1ff-fe14-436f-9994-fa6de51454ef",
  "name": "동네 카페",
  "latitude": 37.5665,
  "longitude": 126.978,
  "visits": [
    {
      "id": "b024d861-83b9-4a6d-8d3d-f80cc89c7a9b",
      "visitDate": "2026-11-28",
      "mood": "CALM",
      "memo": "비가 그칠 때까지 창가에 앉아 있었다.",
      "photoUrl": "/api/v1/places/8b51b1ff-fe14-436f-9994-fa6de51454ef/visits/b024d861-83b9-4a6d-8d3d-f80cc89c7a9b/photo"
    }
  ]
}
```

## 장소 수정

`PATCH /places/{placeId}`

요청은 변경할 필드만 JSON으로 보낸다. 핀 위치를 수정할 때는 `latitude`와 `longitude`를 모두 보낸다. 성공 시 `200 OK`와 수정 후 장소 상세 객체를 반환한다.

```json
{
  "name": "비 오는 날의 동네 카페"
}
```

## 구현 전 결정 사항

- 장소 이름의 최대 길이
