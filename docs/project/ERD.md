# 장소 일기 MVP ERD 초안

PostgreSQL 17을 기준으로 사용자와 로그인 정보, 장소, 방문 기록, 방문 사진을 정의한다. [요구사항 명세서](./요구사항_명세서.md) · [API 명세](./api_명세.md)

## 1. 테이블 관계

```mermaid
erDiagram
    users ||..o{ places : "장소 소유"
    places ||..|{ visits : "방문 기록"

    users {
        uuid id PK
        text email UK
        text auth_type
        text password_hash
        text provider
        text provider_user_id
        timestamptz created_at
    }
    places {
        uuid id PK
        uuid user_id FK
        text name
        float8 latitude
        float8 longitude
    }
    visits {
        uuid id PK
        uuid place_id FK
        date visit_date
        timestamptz created_at
        text mood
        text memo
        text photo_storage_key
        text photo_content_type
    }
```

## 2. 테이블과 컬럼

### `users`

사용자와 가입 시 선택한 로그인 수단을 함께 저장한다. Access Token의 `sub`에 이 사용자 ID를 담는다. [회원가입과 로그인 정책](../policies/로그인_정책.md)

| 컬럼 | PostgreSQL 타입 | 필수 여부와 제약 | 설명 |
| --- | --- | --- | --- |
| `id` | `uuid` | 필수 · PK | 서버가 발급하는 사용자 ID |
| `email` | `text` | 필수 · `UNIQUE`, `CHECK` | 가입 시 소유를 확인한 이메일. 양끝 공백을 제거하고 소문자로 변환해 저장하며 로그인 방식에 관계없이 계정 간 중복을 차단 |
| `auth_type` | `text` | 필수 · `CHECK` | 가입 방식. `local` 또는 `social` |
| `password_hash` | `text` | 로컬 필수 · 소셜 `NULL` | 무작위 솔트와 파라미터를 포함한 Argon2id 인코딩 결과 |
| `provider` | `text` | 소셜 필수 · 로컬 `NULL` | 소셜 로그인 제공자 코드 |
| `provider_user_id` | `text` | 소셜 필수 · 로컬 `NULL` | 제공자가 발급한 사용자 고유 식별자 |
| `created_at` | `timestamptz` | 필수 · 기본값 `CURRENT_TIMESTAMP` | 로컬 가입이나 첫 소셜 로그인으로 서비스 계정이 처음 생성된 시각 |

`CHECK`로 가입 방식에 해당하는 자격 증명만 채우도록 강제한다. 소셜 로그인은 `(provider, provider_user_id)`에 복합 `UNIQUE`를 적용한 뒤 이 조합으로 기존 계정을 조회한다.

프로필이나 계정 설정을 수정하는 기능을 추가할 때, 변경되는 데이터가 속한 테이블에 `updated_at`을 둘지 결정한다.

### `places`

사용자가 저장한 장소다. 행 하나가 지도 핀 하나에 해당하며, 장소 위치는 사용자가 지도에서 선택한 좌표다.

| 컬럼 | PostgreSQL 타입 | 필수 여부와 제약 | 설명 |
| --- | --- | --- | --- |
| `id` | `uuid` | 필수 · PK | 장소 ID이자 지도 핀의 식별자 |
| `user_id` | `uuid` | 필수 · FK → `users.id` | 장소 소유자 |
| `name` | `text` | 필수 | 앞뒤 공백을 제외하고 한 글자 이상 |
| `latitude` | `double precision` | 필수 · `CHECK` | 위도 `-90` 이상 `90` 이하 |
| `longitude` | `double precision` | 필수 · `CHECK` | 경도 `-180` 이상 `180` 이하 |

### `visits`

한 장소에 여러 번의 방문을 기록할 수 있다. 날짜는 사용자가 선택한 달력 날짜로 저장한다.

| 컬럼 | PostgreSQL 타입 | 필수 여부와 제약 | 설명 |
| --- | --- | --- | --- |
| `id` | `uuid` | 필수 · PK | 방문 기록 ID |
| `place_id` | `uuid` | 필수 · FK → `places.id` | 방문한 장소 |
| `visit_date` | `date` | 필수 | 사용자가 선택한 방문 날짜 |
| `created_at` | `timestamptz` | 필수 | 최초 등록 시각. 방문 날짜가 같은 기록의 정렬에 사용 |
| `mood` | `text` | 선택 | 기분 코드 한 개 |
| `memo` | `text` | 선택 | 방문 메모 |
| `photo_storage_key` | `text` | 사진 첨부 시 필수 · `CHECK` | 비공개 객체 저장소에서 사진 원본을 찾는 객체 키 |
| `photo_content_type` | `text` | 사진 첨부 시 필수 · `CHECK` | 사진 응답에 사용하는 실제 이미지의 MIME 타입 |

방문당 사진은 최대 한 장이다. 사진 원본은 비공개 S3 호환 객체 저장소에 저장하고, PostgreSQL에는 객체 키와 MIME 타입만 저장한다. 사진이 없으면 두 컬럼을 모두 `NULL`로 두며, `CHECK ((photo_storage_key IS NULL) = (photo_content_type IS NULL))`로 두 값의 존재 여부를 일치시킨다.

## 3. 저장·조회 규칙

- **소유권.** `places.user_id`로 로그인 사용자의 소유권을 확인한다. 방문과 사진에도 연결된 장소의 소유권을 적용한다. 사진 경로에 포함된 방문 ID가 해당 장소의 방문인지 함께 확인한다.
- **장소와 방문의 생명주기.** 장소와 첫 방문을 같은 트랜잭션에서 저장한다. 마지막 방문을 삭제할 때는 장소도 같은 트랜잭션에서 삭제한다. 같은 장소의 방문 추가와 삭제는 해당 장소 행을 잠근 뒤 처리해, 다른 요청과 겹쳐도 방문이 없는 장소가 남지 않도록 한다. [방문 삭제 API](../api/방문_api_명세.md#방문-삭제) · [PostgreSQL 행 잠금](https://www.postgresql.org/docs/17/explicit-locking.html#LOCKING-ROWS)
- **사진 정리.** 사진을 교체하거나 제거할 때와 사진이 첨부된 방문을 삭제할 때는 객체 저장소의 기존 사진도 정리한다.
- **조회 결과.** 방문은 `visit_date DESC, created_at DESC, id DESC` 순서로 조회한다. 핀 미리보기의 `latestVisit`은 이 순서의 첫 기록으로 구성한다. `photo_storage_key`가 있는 방문의 `photoUrl`은 인증이 필요한 API 경로로 구성한다. [방문 API 명세](../api/방문_api_명세.md)
- **초기 조회 인덱스.** `places (user_id)`는 계정별 핀 목록에, `visits (place_id, visit_date DESC, created_at DESC, id DESC)`는 장소별 방문 목록과 최근 방문 조회에 사용한다.

## 4. 미결정 항목

- 지원할 소셜 로그인 제공자
- 사진 저장소 제공자와 사진 허용 형식 및 최대 용량. 저장소 후보는 [기술 스택](./Techstack.md)에서 확인한다.
- 장소 이름·메모 최대 길이, 기분 코드와 표시 문구
