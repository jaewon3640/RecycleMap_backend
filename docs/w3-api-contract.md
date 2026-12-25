# W3 API 계약 — 전자인계서 + 역할 권한 + 계근

작성: [개발] PM, 2026-12-25. 근거: `implementation-plan.md` §4 (P1), §9 (프론트).
백엔드·프론트 봇은 이 문서를 같은 스펙으로 쓴다. 바꿔야 하면 코드보다 이 문서를 먼저 고치고 PM에게 알린다.

## 1. enum

| 이름 | 값 |
|---|---|
| `CompanyRole` | `EMITTER`(배출자), `TRANSPORTER`(운반자), `PROCESSOR`(처리자) |
| `UserRole` | `EMITTER_STAFF`, `TRANSPORTER_STAFF`, `PROCESSOR_STAFF`, `ADMIN` |
| `ManifestStatus` | `REQUESTED`, `ASSIGNED`, `IN_TRANSIT`, `RECEIVED`, `PROCESSED`, `CANCELLED`, `REJECTED` |
| `WeighingSource` | `MQTT`, `MANUAL` |
| `CompanySource` | `PUBLIC`, `SYNTH` |

JSON에서는 enum을 위 문자열 그대로 쓴다. 날짜·시각은 ISO-8601 (`2026-12-25T10:00:00+09:00`), 무게는 kg 단위 숫자(소수 1자리까지).

## 2. 상태 전이와 허용 역할

| 전이 | 허용 역할 | 비고 |
|---|---|---|
| `REQUESTED → ASSIGNED` | `ADMIN` | W4 배차 전까지는 관리자가 운반자를 지정 (`transporterId` 필요) |
| `ASSIGNED → IN_TRANSIT` | `TRANSPORTER_STAFF` (지정된 운반 회사) | 인수 |
| `IN_TRANSIT → RECEIVED` | `PROCESSOR_STAFF` (지정된 처리 회사) | 계근 기록과 함께만 가능 (§4 `weighing`) |
| `RECEIVED → PROCESSED` | `PROCESSOR_STAFF` | 처리 완료 |
| `RECEIVED → REJECTED` | `PROCESSOR_STAFF` | 반려, `memo` 필수 |
| `REQUESTED·ASSIGNED → CANCELLED` | `EMITTER_STAFF` (배출 회사), `ADMIN` | 취소 |

- 관리자(`ADMIN`)는 모든 인계서를 조회할 수 있다. 다른 역할은 자기 회사가 당사자(배출·운반·처리)인 인계서만.
- `RECEIVED`로 가는 전이는 `/transitions`가 아니라 `/weighing`으로만 한다. `/transitions`로 `to=RECEIVED`를 보내면 409 `ILLEGAL_TRANSITION`.

## 3. 오류 응답

본문은 기존 `ErrorCode` 형식 `{"code": "...", "message": "..."}`.

| HTTP | code | 언제 |
|---|---|---|
| 400 | `INVALID_INPUT` | 필수값 누락, 음수 무게, tare > gross |
| 400 | `MALFORMED_REQUEST` | JSON 형식 오류, 없는 enum 값(`to: "FOO"`). 본문을 읽는 단계라 404·403보다 먼저 나온다 (2026-12-25 백엔드 구현에 맞춤) |
| 401 | (Security entryPoint 기존 형식) | 로그인 안 함·토큰 만료 |
| 403 | `ACCESS_DENIED` | 역할 불일치, 당사자가 아닌 인계서 |
| 404 | `MANIFEST_NOT_FOUND` | 없는 인계서 |
| 409 | `ILLEGAL_TRANSITION` | 허용되지 않는 전이 |
| 409 | `CONCURRENT_MODIFICATION` | 동시 전이 충돌 (`@Version`) |
| 409 | `ALREADY_WEIGHED` | 이미 계근된 인계서 |

## 4. API

### 로그인 응답 확장
기존 `POST /api/auth/login` 응답과 JWT 클레임에 다음을 추가한다.
```json
{ "accessToken": "...", "refreshToken": "...",
  "user": { "id": 1, "name": "홍길동", "role": "EMITTER_STAFF",
            "company": { "id": 10, "name": "OO제조", "role": "EMITTER" } } }
```
`ADMIN`은 `company`가 `null`일 수 있다. JWT 클레임: `role`, `companyId`.

### `POST /api/manifests` — 수거 요청 (배출자)
요청
```json
{ "wasteTypeId": 3, "declaredKg": 1200.0, "processorId": 30, "memo": "2층 하역장" }
```
응답 `201` — 아래 `ManifestDetail` (status `REQUESTED`). 배출 회사는 로그인 사용자 회사로 정한다.

### `GET /api/manifests?status=&cursor=&size=` — 목록
`status`는 생략 가능, `size` 기본 20·최대 100. 커서 페이징은 기존 형식을 재사용한다.
```json
{ "items": [ ManifestSummary ], "nextCursor": "abc" }
```
`ManifestSummary`
```json
{ "id": 100, "status": "IN_TRANSIT", "wasteType": { "id": 3, "code": "51-01", "name": "폐합성수지" },
  "emitter": { "id": 10, "name": "OO제조" }, "transporter": { "id": 20, "name": "OO운수" },
  "processor": { "id": 30, "name": "OO자원" }, "declaredKg": 1200.0, "netKg": null,
  "createdAt": "...", "updatedAt": "..." }
```
`transporter`는 배정 전 `null`, `netKg`는 계근 전 `null`.

### `GET /api/manifests/{id}` — 상세 + 이력
`ManifestDetail` = `ManifestSummary` + 아래 필드
```json
{ "version": 3, "memo": "2층 하역장",
  "weighing": { "grossKg": 15200.0, "tareKg": 14000.0, "netKg": 1200.0,
                "weighedAt": "...", "source": "MANUAL", "scaleId": null },
  "history": [ { "from": null, "to": "REQUESTED", "actor": { "id": 1, "name": "홍길동" },
                 "at": "...", "memo": null } ],
  "allowedTransitions": ["CANCELLED"] }
```
`allowedTransitions`는 **현재 로그인 사용자가** 지금 할 수 있는 전이 목록이다(프론트 버튼 표시용). `RECEIVED`는 넣지 않고, 처리자가 계근할 수 있으면 `"canWeigh": true`를 따로 준다.

### `POST /api/manifests/{id}/transitions` — 전이
요청
```json
{ "to": "IN_TRANSIT", "memo": null, "transporterId": null, "version": 3 }
```
`transporterId`는 `ASSIGNED`로 갈 때만 필수. `version`은 상세에서 받은 값. 다르면 409 `CONCURRENT_MODIFICATION`.
응답 `200` — 바뀐 `ManifestDetail`.

### `POST /api/manifests/{id}/weighing` — 수기 계근 (처리자)
요청
```json
{ "grossKg": 15200.0, "tareKg": 14000.0, "weighedAt": "...", "version": 4 }
```
`netKg = grossKg - tareKg`는 서버가 계산한다. 계근 기록과 `RECEIVED` 전이는 한 트랜잭션. 응답 `200` — `ManifestDetail`.

### 보조 조회
- `GET /api/waste-types` → `[{ "id", "code", "name" }]`
- `GET /api/companies?role=PROCESSOR|TRANSPORTER` → `[{ "id", "name", "role", "district" }]`

## 4b. 정해진 세부 규칙 (2026-12-25, 프론트 질문에 대한 답)

1. **로그인 응답:** 기존 필드(`nickname`, 최상위 `role` 등)는 그대로 두고 `user`를 추가한다. 시민 계정은 `user`가 없거나 `user.company`가 `null`일 수 있다. `user.role`은 `ROLE_` 접두사 없이 보낸다.
2. **전이 요청 검사 순서:** 401 → 404 `MANIFEST_NOT_FOUND` → 403 `ACCESS_DENIED`(당사자·역할) → 400 `INVALID_INPUT`(필수값, `REJECTED`의 `memo`, `ASSIGNED`의 `transporterId`) → 409 `ILLEGAL_TRANSITION` → 409 `CONCURRENT_MODIFICATION`(`version` 불일치). 계근도 같은 순서이고, 이미 계근됐으면 `ILLEGAL_TRANSITION` 대신 409 `ALREADY_WEIGHED`.
3. **`CANCELLED`의 `memo`:** 선택. 필수는 `REJECTED`만.
4. **계근 `weighedAt`:** 선택. 없으면 서버 현재 시각을 쓴다. 미래 시각이면 400.
5. **목록 페이징:** `{items, nextCursor}` 형식으로 새로 만든다. 마지막 페이지는 `nextCursor: null`. `size`가 1~100 밖이면 400 `INVALID_INPUT` (잘라 쓰지 않음). 잘못된 `status` 값도 400 `INVALID_INPUT`.

## 5. MQTT 계근 (백엔드 2차, 프론트 영향 없음)
topic `scale/{processorId}/{scaleId}/reading`, payload `{messageId, scaleId, plate, grossKg, tareKg, measuredAt}`, QoS 1.
결과는 같은 `weighing`(`source: MQTT`)으로 남고, 상세 API로 그대로 보인다. 매칭이 안 된 보류 큐 화면은 W3 범위 밖(필요하면 W6).

## 6. 시드 계정 (로컬·테스트용)
배출·운반·처리 회사 각 2곳(`source: SYNTH`)과 역할별 계정 1개씩, 관리자 1개. 비밀번호는 기존 데모 계정 규칙을 따른다. 공공데이터 회사 목록(D1)은 API 키가 생긴 뒤 바꾼다.
