# W7 계약 — 위치추적 + 관제 (P3, Kafka 도입, Flyway V8)

작성: [개발] PM, 2026-12-30. 근거: `implementation-plan.md` §8 (P3), §13 (Kafka는 커밋 뒤 따로 처리해도 되는 이벤트에만, 로컬에서 먼저 측정 → 결과 보고 운영 적용). 오류 형식·검사 순서는 W3 계약(401 → 404 → 403 → 400 → 409, `MALFORMED_REQUEST` 맨 앞), 403 코드는 `ACCESS_DENIED`(W6 §4b-1과 같음).
백엔드·프론트 봇은 이 문서를 같은 스펙으로 쓴다. 바꿔야 하면 코드보다 이 문서를 먼저 고치고 PM에게 알린다.

## 0. 흐름

```
GPS 시뮬레이터 ──POST /api/tracking/batch──▶ 앱(검증) ──produce──▶ Kafka vehicle.location (key=vehicleId)
                                                                     │
                                       위치 소비자 ◀────────────────┘
                                         ├─▶ Redis Hash vehicle:pos:{id}   (최신 위치, 관제 지도는 여기만 읽음)
                                         └─▶ MySQL vehicle_location       (이력, 일 단위 파티션)

인계서 전이 ──같은 트랜잭션──▶ outbox ──릴레이──▶ Kafka manifest.events (key=manifestId) ──▶ 관제 소비자 ─▶ Redis manifest:status
```

- Kafka: 로컬 compose에 KRaft 단일 노드, 힙 256MB, `mem_limit`, 보존 용량 제한. **운영 compose에는 넣지 않는다**(§13: 로컬 측정 뒤 결정). 운영은 `recycle.tracking.enabled=false`로 앱이 Kafka 없이 정상 기동해야 한다.
- 인증: 단말 토큰은 만들지 않는다. 그 차량을 가진 운송사의 TRANSPORTER 사용자 JWT로 보낸다.

## 1. 데이터 (Flyway V8)

```
vehicle_location (vehicle_id, recorded_at DATETIME(3), lat, lng, speed_kmh NULL, heading NULL, dispatch_id NULL, received_at,
                  PRIMARY KEY (vehicle_id, recorded_at))
                 PARTITION BY RANGE (TO_DAYS(recorded_at))  -- 하루 1개, 앞으로 3일치 파티션을 잡이 미리 만듦
route_summary    (vehicle_id, date, point_count, distance_km DECIMAL(9,3), first_at, last_at, max_speed_kmh,
                  simplified_path JSON,  -- 30초마다 1점으로 줄인 경로
                  PRIMARY KEY (vehicle_id, date))
outbox           (P1에서 이미 있음: id, aggregate_type, aggregate_id, event_type, payload, created_at, published_at NULL)
```

- 중복: 같은 `(vehicle_id, recorded_at)`는 한 행만(`INSERT IGNORE`). 소비자는 at-least-once로 받아도 결과가 같다.
- Redis `vehicle:pos:{id}`: `{lat, lng, speedKmh, heading, recordedAt, dispatchId}`. **`recordedAt`이 저장된 값보다 새것일 때만** 덮어쓴다(순서 역전 대비, Lua 또는 WATCH).
- 설정값: `recycle.tracking.retention-days=7`, `recycle.tracking.stale-seconds=30`, `recycle.tracking.max-batch=100`.

## 2. API

```
POST /api/tracking/batch                          TRANSPORTER(자기 회사 차량)
     {vehicleId, points:[{recordedAt, lat, lng, speedKmh?, heading?}]}
     → 202 {accepted, rejected:[{index, reason}]}
GET  /api/tracking/positions                      ADMIN 전체, TRANSPORTER 자기 회사 차량 (Redis만 읽음)
     → [{vehicleId, plate, transporterId, lat, lng, speedKmh, heading, recordedAt, dispatchId, stale}]
GET  /api/tracking/vehicles/{vehicleId}/track?date=YYYY-MM-DD     ADMIN, 그 운송사
     → {vehicleId, date, source: "RAW"|"SUMMARY", points:[{recordedAt, lat, lng, speedKmh}], summary:{pointCount, distanceKm, firstAt, lastAt, maxSpeedKmh} | null}
GET  /api/tracking/control?date=YYYY-MM-DD        ADMIN 전체, TRANSPORTER 자기 회사
     → {date, dispatches:[{dispatchId, vehicleId, plate, status, stops:[{seq, manifestId, lat, lng, eta, manifestStatus}]}]}
```

1. **batch 검증:** `points` 1~`max-batch`개(밖이면 400 `INVALID_INPUT`). 점 단위로 걸러 `rejected`에 넣고 나머지는 받는다: 위도 −90~90·경도 −180~180 밖 → `OUT_OF_RANGE`, `recordedAt`이 서버 시각보다 1분 넘게 미래 → `FUTURE`, 24시간 넘게 과거 → `TOO_OLD`. 한 요청 안의 같은 `recordedAt` → 두 번째부터 `DUPLICATE_IN_BATCH`. 다 걸러져도 202(`accepted: 0`).
2. `dispatchId`: 소비자가 그 차량의 그날(KST) `CONFIRMED` 배차를 붙인다. 없으면 null.
3. `stale`: `now − recordedAt > stale-seconds`.
4. **track:** `date`가 보존 기간 안이면 `RAW`(recordedAt 오름차순), 지난 날이면 `SUMMARY`(`simplified_path`를 points로). 둘 다 없으면 `points: []`, `summary: null`, 200. 미래 날짜는 400.
5. **control:** 그날 배차(`PLANNED`·`CONFIRMED`·`DONE`)와 정지점. `manifestStatus`는 Redis `manifest:status:{id}`를 먼저 보고 없으면 DB. `date` 없으면 오늘(KST).
6. `recycle.tracking.enabled=false`면 tracking API 전부 503 `TRACKING_DISABLED`.
7. 없는 차량 404 `VEHICLE_NOT_FOUND`, 남의 차량 403 `ACCESS_DENIED`.

## 3. Kafka · 소비자 · 잡

- `vehicle.location`: 파티션 6, key=vehicleId(차량별 순서 보장). 앱은 `acks=all`, idempotent producer. produce 실패(브로커 없음)면 batch는 503 `TRACKING_UNAVAILABLE`(받은 점은 버린다, 단말이 다시 보냄).
- 위치 소비자: 묶음 소비(최대 500건) → DB `INSERT IGNORE` 묶음 → Redis 갱신 → 오프셋 커밋. 실패는 재시도 3회 뒤 `vehicle.location.DLT`.
- **outbox 릴레이:** 1초마다 `published_at IS NULL`을 id 순으로 최대 100건 → `manifest.events` 발행 → `published_at` 기록. 발행 뒤 기록 전에 죽으면 다시 보낼 수 있으므로(at-least-once) 소비자가 outbox id로 중복을 무시한다. 다중 인스턴스 대비 잠금(ShedLock 또는 `SELECT … FOR UPDATE SKIP LOCKED`)은 하나 고르고 근거를 적는다.
- 관제 소비자: `manifest.events` → Redis `manifest:status:{id}`.
- **정리 잡 (매일 03:00 KST, Spring Batch):** ① 앞으로 3일치 파티션 만들기 ② `retention-days` 지난 날마다 `route_summary` 만들기(이미 있으면 건너뜀) ③ 그 날 파티션 DROP. 2회 실행 결과 같음. summary 없이 DROP하지 않는다.

## 3b. 추가 결정 (2026-12-30, 백엔드 질문 9가지 — 모두 추천안대로)

1. **outbox는 아직 없다 (§1 정정).** V8에서 새로 만든다: `outbox(id BIGINT AUTO_INCREMENT PK, aggregate_type VARCHAR(50), aggregate_id BIGINT, event_type VARCHAR(50), payload JSON, created_at DATETIME(6), published_at DATETIME(6) NULL, INDEX(published_at, id))`. 값: `aggregate_type=MANIFEST`, `event_type=MANIFEST_STATUS_CHANGED`, `payload={manifestId, from, to, at}`. 생성(`null → REQUESTED`)도 기록. 기존 인계서는 소급하지 않고 control은 DB로 채운다.
2. **꺼져 있을 때:** `tracking.enabled=false`면 outbox에 쓰지 않는다. `manifest:status:{id}` 키는 TTL 7일. 꺼진 상태로 기동할 때 Redis는 건드리지 않는다(껐다 켜면 옛 값이 남을 수 있는 한계는 문서에).
3. **track `source=RAW`이면 `summary: null`.** SUMMARY일 때만 값.
4. **batch 필수값:** 점에 `recordedAt`·`lat`·`lng`가 없으면 요청 전체 400 `INVALID_INPUT`.
5. **속도·방향:** `speedKmh < 0` 또는 `heading`이 0~360 밖이면 그 점만 `OUT_OF_RANGE`.
6. **거절 우선순위:** `OUT_OF_RANGE` → `FUTURE` → `TOO_OLD` → `DUPLICATE_IN_BATCH`. 중복은 **받아들인 점**과 시각이 겹칠 때만.
7. **positions:** 위치는 Redis에서만, `plate`·`transporterId`(권한 필터)는 차량 테이블에서. 위치가 없는 차량은 목록에서 뺀다.
8. **`TRACKING_DISABLED` 순서:** 401 다음, 404·403·400보다 먼저. control도 503이 되므로 프론트는 꺼진 경우 기존 `GET /api/dispatches?date=`로 배차 경로만 그린다(§5 정정).
9. **권한:** ADMIN의 batch는 403. 배출사·처리사는 tracking API 전부 403.
10. **보존 경계:** 오늘 ~ 7일 전은 RAW, 8일 전부터 정리 대상. 정리 잡이 아직 안 돌아 원본만 있는 날은 RAW.

## 3c. 추가 결정 2 (2026-12-30, 프론트 목 단계 보고)

1. **control 배차에 시작·끝 추가:** 각 배차에 `depot: {lat, lng}`(차량 차고), `processor: {id, name, lat, lng}`(하차 처리시설, 없으면 `null`). 경로 선은 차고 → 정지점 → 처리시설.
2. 오늘이 아닌 날짜는 `positions`를 부르지 않고 `control`만 폴링한다(지난 날은 폴링하지 않아도 됨).
3. 위치추적이 꺼졌을 때(`GET /api/dispatches`로 그릴 때) 정지점은 차량 색, 폴링은 멈추고 "다시 확인"·탭 복귀·날짜 변경 때만 다시 확인.
4. `eta`는 배차 계획 시각(W4 §4d)이다. 화면에도 "계획 도착".
5. 경과 표시: 60초 미만 "N초 전", 그 이상 "N분 전".

## 3d. 추가 결정 3 (2027-01-02, 백엔드 완료 보고의 남은 결정)

1. **outbox 정리:** 정리 잡이 **발행이 끝난**(`published_at`이 있는) 행 중 7일이 지난 것만 지운다. 발행하지 못한 행은 오래돼도 남긴다.
2. **DLT:** 재처리 도구는 만들지 않는다. DLT로 보낸 건수를 WARN 로그와 Actuator 메트릭 `tracking.dlt.count`로 남긴다.
3. **릴레이 초당 약 100건:** 그대로 둔다. 알려진 한계로 문서에 적는다.

## 4. 오류 추가

| code | HTTP | 언제 |
|---|---|---|
| `TRACKING_DISABLED` | 503 | `recycle.tracking.enabled=false` |
| `TRACKING_UNAVAILABLE` | 503 | Kafka produce 실패 |
| `VEHICLE_NOT_FOUND` | 404 | 없는 차량 |

## 5. 화면 (프론트)

- **관제 지도 (ADMIN · TRANSPORTER):** 기존 OpenLayers `RouteMap` 확장. 날짜 선택(기본 오늘), 5초 폴링(`positions`, `control`).
  - 차량 마커: 진행 방향 회전, `stale`이면 회색 + "N초 전".
  - 배차 경로 선(차량별 색), 정지점 색 = `manifestStatus`(W3 상태색 재사용).
  - 차량 클릭 → 옆 패널: 번호판, 속도, 배차, 오늘 궤적(`track`) 선 겹쳐 보기, 다음 정지점 ETA.
  - 503 `TRACKING_DISABLED`면 "위치추적 꺼짐" 안내, 지도는 배차 경로만.
- **과거 궤적:** 날짜·차량 선택 → `track`. `source=SUMMARY`면 "요약 경로(30초 간격)" 표시와 거리·시간 요약.
- 목 데이터: 차량 5대(움직이는 3, stale 1, 배차 없는 1), 과거 날짜 1개는 SUMMARY.

## 6. 시뮬레이터 · 실험 (백엔드)

- 시뮬레이터: 그날 `CONFIRMED` 배차의 정지점을 따라 직선 보간(OSRM이 있으면 경로) + 노이즈, 5초 간격, N점 묶어 전송. 옵션: 차량 수, 묶음 크기, 중복 x%, 순서 역전 x%, 지연, 브로커 중단 구간.
- **측정 (§8):**
  1. 차량 10 / 50 / 100 × 5초 → 수집 API p95, 소비자 lag(최대·p95), DB 쓰기 TPS, Redis 반영까지 지연 p95.
  2. **디스크 MB/일** (차량 100대 기준 환산) → 보존 기간 근거 1문단. route_summary 압축률.
  3. 비교: Kafka 경유 vs 앱이 바로 DB INSERT (같은 부하에서 p95 · TPS · 앱 스레드 점유).
  4. 중복·순서 역전 주입 → DB 중복 0, Redis가 최신값 유지.
  5. 브로커 30초 중단 → 503 비율, 복구 뒤 lag 해소 시간. 소비자 재시작 → 유실 0.
  6. outbox: 인계서 전이 1,000건 → 발행 누락 0, 발행 지연 p95. 릴레이 강제 종료 후 재시작 → 중복은 소비자가 무시.
  7. 정리 잡 2회 실행 동일, 파티션 DROP 시간 vs `DELETE` 시간.
- 결과: 저장소 `docs/w7-tracking-experiments.md`.
