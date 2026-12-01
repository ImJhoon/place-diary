# 장소 일기 MVP ERD 초안

PostgreSQL 17을 기준으로 사용자, 로그인 정보, 장소, 방문 기록, 방문 사진을 정의한다. [요구사항 명세서](./요구사항_명세서.md) · [API 명세](./api_명세.md)

## 1. 테이블 관계

```mermaid
erDiagram
    users ||--o| local_credentials : "로컬 로그인"
    users ||..o{ social_accounts : "소셜 로그인"
    users ||..o{ places : "장소 소유"
    places ||..|{ visits : "방문 기록"
    visits ||--o| visit_photos : "사진 첨부"

    users {
        uuid id PK
        timestamptz created_at
    }
    local_credentials {
        uuid user_id PK, FK
        text identifier UK
        text password_hash
    }
    social_accounts {
        text provider PK
        text provider_user_id PK
        uuid user_id FK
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
    }
    visit_photos {
        uuid visit_id PK, FK
        text content_type
    }
```

## 2. 테이블과 컬럼

### `users`

로컬 로그인과 소셜 로그인에서 공통으로 사용하는 사용자다. 로그인에 성공하면 세션에서 이 사용자 ID를 사용한다.

| 컬럼 | PostgreSQL 타입 | 필수 여부와 제약 | 설명 |
| --- | --- | --- | --- |
| `id` | `uuid` | 필수 · PK | 서버가 발급하는 사용자 ID |
| `created_at` | `timestamptz` | 필수 · 기본값 `CURRENT_TIMESTAMP` | 로컬 가입이나 첫 소셜 로그인으로 서비스 계정이 처음 생성된 시각 |

프로필이나 계정 설정을 수정하는 기능을 추가할 때, 변경되는 데이터가 속한 테이블에 `updated_at`을 둘지 결정한다.

### `local_credentials`

사용자의 로컬 로그인 정보다. 사용자당 최대 한 행을 갖는다.

| 컬럼 | PostgreSQL 타입 | 필수 여부와 제약 | 설명 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | 필수 · PK, FK → `users.id` | 자격 증명이 속한 사용자 |
| `identifier` | `text` | 필수 · `UNIQUE` | 로컬 로그인 식별자. 이메일 또는 아이디 중 결정 예정 |
| `password_hash` | `text` | 필수 | 비밀번호 해시 |

### `social_accounts`

외부 로그인 계정과 내부 사용자를 연결한다. 로그인할 때 제공자와 제공자가 발급한 사용자 식별자의 조합으로 기존 연결을 찾는다.

| 컬럼 | PostgreSQL 타입 | 필수 여부와 제약 | 설명 |
| --- | --- | --- | --- |
| `provider` | `text` | 필수 · 복합 PK | 소셜 로그인 제공자 코드 |
| `provider_user_id` | `text` | 필수 · 복합 PK | 제공자가 발급한 사용자 고유 식별자 |
| `user_id` | `uuid` | 필수 · FK → `users.id` | 연결된 내부 사용자 |

기본 키는 `(provider, provider_user_id)`다. 사용자 생성 시 로컬 자격 증명 또는 소셜 계정 연결을 같은 트랜잭션에서 저장한다. [인증 API 명세](./api/인증_api_명세.md)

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

### `visit_photos`

사진이 첨부된 방문에만 행을 생성한다. `visit_id`를 기본 키와 외래 키로 사용해 방문당 최대 한 장을 보장한다.

| 공통 컬럼 | PostgreSQL 타입 | 필수 여부와 제약 | 설명 |
| --- | --- | --- | --- |
| `visit_id` | `uuid` | 필수 · PK, FK → `visits.id` | 사진이 첨부된 방문. 방문 삭제 시 사진 행 삭제(`ON DELETE CASCADE`) |
| `content_type` | `text` | 필수 | 사진 응답에 사용하는 실제 이미지의 MIME 타입 |

사진 저장 방식에 따라 아래 컬럼 중 하나를 추가한다.

| 저장 방식 | 추가할 필수 컬럼 | 설명 |
| --- | --- | --- |
| PostgreSQL에 원본 저장 | `content bytea` | 이미지 바이너리 |
| 파일 또는 객체 저장소 사용 | `storage_key text` | 비공개 저장소에서 원본을 찾는 키 |

## 3. 저장·조회 규칙

- **소유권.** `places.user_id`로 로그인 사용자의 소유권을 확인한다. 방문과 사진에도 연결된 장소의 소유권을 적용한다. 사진 경로에 포함된 방문 ID가 해당 장소의 방문인지 함께 확인한다.
- **장소와 방문의 생명주기.** 장소와 첫 방문을 같은 트랜잭션에서 저장한다. 마지막 방문을 삭제할 때는 장소도 같은 트랜잭션에서 삭제한다. 같은 장소의 방문 추가와 삭제는 해당 장소 행을 잠근 뒤 처리해, 다른 요청과 겹쳐도 방문이 없는 장소가 남지 않도록 한다. [방문 삭제 API](./api/방문_api_명세.md#방문-삭제) · [PostgreSQL 행 잠금](https://www.postgresql.org/docs/17/explicit-locking.html#LOCKING-ROWS)
- **조회 결과.** 방문은 `visit_date DESC, created_at DESC, id DESC` 순서로 조회한다. 핀 미리보기의 `latestVisit`은 이 순서의 첫 기록으로 구성한다. `photoUrl`은 사진이 있는 방문에 대해 인증이 필요한 API 경로로 구성한다. [방문 API 명세](./api/방문_api_명세.md)
- **초기 조회 인덱스.** `places (user_id)`는 계정별 핀 목록에, `visits (place_id, visit_date DESC, created_at DESC, id DESC)`는 장소별 방문 목록과 최근 방문 조회에 사용한다.

## 4. 미결정 항목

- 로컬 로그인 식별자 종류와 중복 비교 규칙, 소셜 로그인 제공자와 계정 연결 정책
- 사진 원본 저장 방식, 허용 형식과 최대 용량
- 장소 이름·메모 최대 길이, 기분 코드와 표시 문구
