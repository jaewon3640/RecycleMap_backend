# MQTT 계근 연동 계약 (W3 2차) — 계근기 · 보류 큐

작성: [개발] PM, 2026-12-26. 근거: `implementation-plan.md` §4-5, 인프라 제약 §0. 오류 형식·검사 순서는 W3 계약을 따른다.
백엔드·프론트 봇은 이 문서를 같은 스펙으로 쓴다. 바꿔야 하면 코드보다 이 문서를 먼저 고치고 PM에게 알린다.

## 0. 흐름

```
계근기 시뮬레이터 ──MQTT QoS 1──▶ Mosquitto ──▶ 앱 구독자 ──▶ 매칭 ──▶ weighing(source=MQTT) + RECEIVED 전이
                                                         └──▶ 매칭 실패 → 보류 큐(관리자·처리자가 수동 매칭)
```
- topic: `scale/{processorId}/{scaleId}/reading`
- payload: `{ "messageId": "uuid", "scaleId": 7, "plate": "12가3456", "grossKg": 15200.0, "tareKg": 14000.0, "measuredAt": "2027-05-03T10:35:00+09:00" }`
- 구독: Spring Integration MQTT(Paho), `cleanSession=false`, 고정 clientId → 앱이 꺼져 있던 동안의 메시지를 브로커가 보관.
- Mosquitto 컨테이너 `mem_limit: 64m`, 로컬 docker compose에 추가. 운영 compose에도 넣되 배포는 W5 말 MVP 전환 때.

## 1. 매칭 규칙

1. `scaleId`가 그 `processorId`의 계근기가 아니면 → 보류(`UNKNOWN_SCALE`).
2. `plate`로 차량을 찾고, 그 차량이 실은 인계서 중 **처리 회사 = processorId** 이고 **`IN_TRANSIT`** 인 것.
   - 정확히 1건 → 그 인계서에 계근 기록 + `RECEIVED` 전이. 이력 actor = 계근기 시스템 사용자(`system-scale`), memo = `"MQTT 계근 scale #id"`.
   - 0건 → 보류(`NO_CANDIDATE`), 2건 이상 → 보류(`MULTIPLE_CANDIDATES`).
   - 차량이 실은 인계서 = 그 차량의 `CONFIRMED` 배차에 든 인계서.
3. 중복: `messageId`가 이미 있으면 아무것도 하지 않고 ACK (`weighing.message_id` UNIQUE, 보류 큐에도 같은 키 UNIQUE).
4. 순서 역전·지연: 인계서가 이미 `RECEIVED` 이상이면 계근을 덮어쓰지 않고, 이력에 경고 행만 남김(`memo = "늦게 온 계근 무시: messageId …"`). 이 경우 상태 변화 없음.
5. 값 오류(`tareKg > grossKg`, 음수, 필수값 없음, JSON 깨짐) → 보류(`INVALID_PAYLOAD`), 원문 그대로 저장.

## 2. 데이터 (Flyway V6)

```
scale             (이미 있음: id, processor_id, name, status)  -- 시드에 처리 회사마다 1~2대
pending_reading   (id, message_id UNIQUE, processor_id, scale_id NULL, plate NULL, gross_kg NULL, tare_kg NULL,
                   measured_at NULL, reason[UNKNOWN_SCALE|NO_CANDIDATE|MULTIPLE_CANDIDATES|INVALID_PAYLOAD],
                   raw_payload, status[PENDING|RESOLVED|DISCARDED], resolved_manifest_id NULL,
                   resolved_by NULL, resolved_at NULL, created_at)
user              + 시스템 사용자 1명 (system-scale, 로그인 불가)
```

## 3. API

### `GET /api/scales?processorId=`
`[ { "id": 7, "processorId": 30, "name": "1번 계근대", "status": "ACTIVE" } ]` — ADMIN, 그 처리 회사의 `PROCESSOR_STAFF`.

### `GET /api/weighing-feed?processorId=&cursor=&size=`
최근 계근 수신 현황(성공·보류 모두). 처리자 화면 "MQTT 수신 현황"용.
```json
{ "items": [ { "messageId": "…", "scaleId": 7, "plate": "12가3456", "netKg": 1200.0,
               "measuredAt": "…", "receivedAt": "…",
               "result": "MATCHED", "manifestId": 100, "pendingId": null, "reason": null } ],
  "nextCursor": null }
```
`result`: `MATCHED` | `PENDING` | `DUPLICATE_IGNORED` | `LATE_IGNORED`. ADMIN은 `processorId` 필수, 처리자는 자기 회사.

### `GET /api/pending-readings?processorId=&status=PENDING&cursor=&size=`
보류 큐. 항목은 `pending_reading` 필드 + `candidates`(그 처리 회사의 `IN_TRANSIT` 인계서 요약 목록, 수동 매칭 선택지).

### `POST /api/pending-readings/{id}/resolve`
요청 `{ "manifestId": 100, "grossKg": null, "tareKg": null }` — 무게를 비우면 보류 행의 값 사용, `INVALID_PAYLOAD`였으면 무게 필수.
→ 그 인계서에 계근(source=`MQTT`, messageId 유지) + `RECEIVED` 전이. 응답 `200` `ManifestDetail`(W3).
- 인계서가 `IN_TRANSIT`이 아니거나 처리 회사가 다르면 409 `ILLEGAL_TRANSITION`, 이미 계근됐으면 409 `ALREADY_WEIGHED`, 보류 행이 `PENDING`이 아니면 409 `ALREADY_RESOLVED`.
- 권한: ADMIN, 그 처리 회사의 `PROCESSOR_STAFF`.

### `POST /api/pending-readings/{id}/discard`
요청 `{ "memo": "테스트 메시지" }`(필수) → `200`, status `DISCARDED`. 같은 권한.

### W3 수기 계근 그대로
`POST /api/manifests/{id}/weighing`(source=`MANUAL`)은 설비 장애 시 폴백으로 남는다.

## 4. 오류 추가

| HTTP | code | 언제 |
|---|---|---|
| 404 | `PENDING_READING_NOT_FOUND` | 없는 보류 행 |
| 409 | `ALREADY_RESOLVED` | 이미 처리·폐기된 보류 행 |

## 5. 화면 (프론트, 처리자·관리자)

| 화면 | 내용 |
|---|---|
| 계근 수신 현황 | 최근 수신 목록(결과 배지 4종), 10초마다 새로 고침(또는 창 복귀 시), 계근기별 필터 |
| 보류 큐 | 사유별 필터, 행 펼치면 원문·후보 인계서, "이 인계서로 매칭"(무게 수정 가능, INVALID_PAYLOAD면 필수), "폐기"(memo 필수) |
| 인계서 상세 | 계근 출처 `MQTT`/`MANUAL` 표시, 이력의 늦은 계근 경고 행 구분 |

## 5b. 추가 결정 (2026-12-26, 프론트 목 단계 보고에 대한 답)

1. **수신 기록 표 추가:** `reading_log (id, message_id, processor_id, scale_id, plate, net_kg, measured_at, received_at, result, manifest_ids, pending_id)`. 받은 메시지는 결과와 상관없이 전부 한 줄씩 남긴다(중복도 `DUPLICATE_IGNORED`로 남김, 여기서는 `message_id` UNIQUE 아님). `GET /api/weighing-feed`는 이 표를 읽는다. 피드 항목의 `manifestId`는 `manifestIds` 배열로 바꾼다.
2. **여러 곳을 도는 배차:** 트럭은 처리시설에서 한 번만 단다. 그 차량의 `CONFIRMED` 배차에서 그 처리 회사로 가는 `IN_TRANSIT` 인계서가 여러 건이면 **보류하지 않고 신고량(`declaredKg`) 비율로 순중량을 나눠** 각 인계서에 계근을 남기고 모두 `RECEIVED`로 전이한다. 반올림 나머지는 마지막 정지점에 더한다. `weighing`에 `allocation`(`SINGLE`|`PROPORTIONAL`)과 `truck_net_kg`(나누기 전 트럭 전체 순중량)를 둔다. `MULTIPLE_CANDIDATES` 보류는 **차량이 배차 없이 여러 인계서와 엮일 때**만 생긴다. (W6 계근 대사는 비율 배분 건을 배차 단위 합계로 비교한다.)
3. **늦은 계근 vs `NO_CANDIDATE`:** `IN_TRANSIT` 후보가 없을 때, 그 차량의 `measuredAt` 날짜 `CONFIRMED` 배차에 그 처리 회사로 가는 인계서가 있고 모두 `RECEIVED` 이상이면 `LATE_IGNORED`. 그 인계서들 각각의 이력에 경고 행을 남긴다. 그런 배차가 없으면 `NO_CANDIDATE` 보류.
4. **폐기 memo:** `pending_reading`에 `memo` 컬럼 추가.
5. **깨진 JSON의 `message_id`:** `"invalid-" + 원문 SHA-256 앞 32자`로 만들어 채운다. 같은 깨진 메시지가 다시 와도 중복으로 걸러진다.
6. **이력 구분:** W3 `history[]` 항목에 `kind`(`TRANSITION`|`WARNING`) 추가. 경고 행은 `from`·`to`가 같은 상태. 화면은 문구가 아니라 `kind`로 구분한다.
7. **피드·보류 필터:** `GET /api/weighing-feed`에 선택 인자 `scaleId`, `result`. `GET /api/pending-readings`에 선택 인자 `reason`.

## 5c. 추가 결정 2 (2026-12-26)

1. **UNIQUE:** `weighing`은 `(message_id, manifest_id)` UNIQUE(비례 배분 때 같은 메시지로 여러 행). `manifest_id` UNIQUE는 그대로.
2. **중복 판단:** 새 표 `mqtt_message (message_id PK, first_result, received_at)`. 메시지를 받으면 **먼저 여기에 INSERT**하고, 키 충돌이면 중복으로 보고 `reading_log`에 `DUPLICATE_IGNORED`만 남긴 뒤 ACK. 늦은 계근·보류·매칭 모두 이 기준으로 한 번만 처리된다.
3. **비례 배분 무게:** `weighing.gross_kg`·`tare_kg`는 트럭 값 그대로, `net_kg`는 배분 몫, `truck_net_kg`는 트럭 전체. `PROPORTIONAL`이면 `gross − tare = truck_net_kg ≠ net_kg`가 정상이다.
4. **배차 없이 엮임:** 프론트 해석대로 같은 운반 회사의, 배차 없이 `IN_TRANSIT`인 건. 1건이면 `NO_CANDIDATE`.
5. **날짜가 다른 배차:** 합치지 않는다. 계근한 날(`measuredAt`, KST)의 배차 하나에만 배분한다.
6. **후보 범위:** 후보는 **`measuredAt` 날짜의 `CONFIRMED` 배차**에 든 인계서로만 찾는다. 다른 날 배차의 `IN_TRANSIT` 건은 후보가 아니다. 그래서 지난 배차의 늦은 계근이 다른 날 배차에 붙지 않는다.
7. **수동 매칭 여러 건:** `POST /api/pending-readings/{id}/resolve` 요청을 `{ "manifestIds": [100, 101], "grossKg": null, "tareKg": null }`로 바꾼다. 2건 이상이면 신고량 비율 배분(`PROPORTIONAL`). 무게는 트럭 값이다. 응답은 `ManifestDetail` 배열.
8. **취소된 인계서:** 늦은 계근 판단에서 뺀다(프론트 해석대로).
9. **피드 응답:** 항목에 `allocations: [ { "manifestId": 100, "netKg": 700.0 } ]` 추가(`SINGLE`이면 1개). 보류 큐의 `status` 필터는 계약 §3에 이미 있다.

## 5d. 추가 결정 3 (2026-12-26)

1. `pending_reading.resolved_manifest_id`를 연결 표 `pending_reading_resolution (pending_id, manifest_id)`로 바꾸고, API 필드는 `resolvedManifestIds` 배열.
2. 매칭되지 않은 피드 항목의 `allocations`는 빈 배열 `[]`.
3. 수동 매칭된 피드 항목은 `result: "PENDING"`을 그대로 두고 `allocations`를 채운다. 항목에 `pendingStatus`(`PENDING`|`RESOLVED`|`DISCARDED`, 보류가 아니면 `null`)를 추가한다.
4. 비율 배분 반올림 나머지: 자동은 마지막 정지점, 수동은 요청 배열의 마지막 건.
5. 수동 여러 건 중 하나라도 409면 전부 되돌린다(한 트랜잭션).
6. `manifestIds`가 빈 배열·중복·없는 번호면 400 `INVALID_INPUT`.
7. 보류 건의 중복 수신 행(`DUPLICATE_IGNORED`, `pendingId` 있음)은 `pendingStatus: null`. 매칭하지 않은 보류 건의 `resolvedManifestIds`는 `[]`.

## 6. 검증 (백엔드, implementation-plan §4-5 측정)

- 시뮬레이터 `data-pipeline/scripts/scale_simulator.py`: 중복 비율, 앱 중단 구간, 지연·순서 역전, 잘못된 값 주입 옵션.
- 측정: 중복 10% 주입 → 계근 중복 0건 / 앱 30초 중단 → 유실 0건 / 처리 지연 p95.
- 통합 테스트는 Testcontainers Mosquitto(가능하면) 또는 내장 브로커.
- 결과: 저장소 `docs/mqtt-experiments.md`.
