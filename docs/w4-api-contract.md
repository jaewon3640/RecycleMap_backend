# W4 API 계약 — 배차 (차량 · 자동 배차 · 수동 배정)

작성: [개발] PM, 2026-12-26. 근거: `implementation-plan.md` §5 (P2), §9 (배차 보드 행). W3 계약(`w3-api-contract.md`)의 오류 형식·검사 순서·페이징 규칙을 그대로 이어 쓴다.
백엔드·프론트 봇은 이 문서를 같은 스펙으로 쓴다. 바꿔야 하면 코드보다 이 문서를 먼저 고치고 PM에게 알린다.

## 0. W4 1차 범위

| 포함 | 뒤로 미룸 (W4 2차 이후) |
|---|---|
| vehicle · dispatch · route_stop 테이블 (V3) | 시간창 VRPTW + Solomon 벤치마크 |
| 자동 배차: Clarke-Wright Savings → 2-opt + relocate | 경합 실험 3안 비교 (JMeter) |
| CVRPLIB X 세트 10개 gap·실행시간 표 | OSRM 거리 행렬(D2) 적재 |
| 수동 배정, 배차 확정 → 인계서 ASSIGNED | MQTT 계근기 연동 (vehicle.plate가 생기면 바로 가능) |
| 배차 보드 + 경로 지도 화면 | |

거리: D2가 아직 없으므로 **하버사인 거리 × 도로계수 1.3**, 시간은 평균 30km/h로 근사한다. `DistanceProvider` 인터페이스 뒤에 두어 나중에 행렬로 바꾼다.

## 1. enum

| 이름 | 값 |
|---|---|
| `DispatchStatus` | `PLANNED`(자동·수동으로 짠 상태, 수정 가능), `CONFIRMED`(확정, 인계서 ASSIGNED 전이됨), `DONE`(모든 정지점 처리) |

## 2. 규칙

- 자동 배차 대상: 해당 날짜에 수거할 `REQUESTED` 인계서 중, 처리 회사가 같은 것끼리 한 번에 (단일 처리시설 가정). 요청에 `processorId`를 준다.
- 차량은 운반 회사 소속. 한 차량은 하루에 dispatch 1개.
- 경로: 차고(depot) → 수거 지점들 → 처리시설(마지막 고정). 차고로 돌아오는 거리는 총거리에 넣지 않는다.
- 용량: 한 dispatch의 `assignedKg`(정지점 `declaredKg` 합) ≤ 차량 `capacityKg`. 넘으면 409 `CAPACITY_EXCEEDED`.
- 이미 다른 dispatch에 들어간 인계서는 다시 넣을 수 없다 → 409 `ALREADY_DISPATCHED`.
- `PLANNED`만 수정·재계획 가능. `CONFIRMED` 이후 수정 → 409 `ILLEGAL_TRANSITION`.
- 확정(`PLANNED → CONFIRMED`) 시 각 인계서를 `manifestPort`로 `REQUESTED → ASSIGNED` 전이(`transporterId` = 차량의 운반 회사). 하나라도 실패하면 확정 전체를 되돌린다.
- 권한: 자동 배차·확정은 `ADMIN`. 수동 배정은 `ADMIN` 또는 그 차량의 `TRANSPORTER_STAFF`. 조회는 `ADMIN`과 자기 회사 차량의 운반자.
- 동시성: dispatch에 `@Version`. 버전 불일치 409 `CONCURRENT_MODIFICATION`. (경합 실험 3안 비교는 2차)

## 3. 오류 (W3 형식 `{code, message}` 그대로, 추가분만)

| HTTP | code | 언제 |
|---|---|---|
| 404 | `DISPATCH_NOT_FOUND` / `VEHICLE_NOT_FOUND` | 없는 배차·차량 |
| 409 | `CAPACITY_EXCEEDED` | 용량 초과 |
| 409 | `ALREADY_DISPATCHED` | 이미 배차된 인계서 |
| 409 | `NOTHING_TO_DISPATCH` | 자동 배차할 REQUESTED 인계서가 없음 |


차량 용량 합이 부족해 다 실을 수 없을 때는 오류가 아니다. 실을 수 있는 만큼 `PLANNED`로 만들고, 남은 인계서 id를 응답의 `unassigned`에 담아 200으로 준다.

## 4. API

### `GET /api/vehicles?transporterId=`
```json
[ { "id": 5, "transporter": { "id": 20, "name": "OO운수" }, "plate": "12가3456",
    "capacityKg": 5000.0, "depot": { "lat": 37.51, "lng": 127.02 } } ]
```

### `POST /api/dispatches/plan` — 자동 배차 (ADMIN)
요청
```json
{ "date": "2026-12-28", "processorId": 30, "vehicleIds": [5, 6] }
```
`vehicleIds` 생략 시 모든 차량. 같은 날짜·차량의 기존 `PLANNED` dispatch는 지우고 새로 짠다(`CONFIRMED`는 건드리지 않고 그 차량은 제외).
응답 `200`
```json
{ "date": "2026-12-28", "dispatches": [ Dispatch ], "unassigned": [101, 102],
  "stats": { "totalMeters": 48210, "vehicleCount": 2, "elapsedMs": 35,
             "savingsOnlyMeters": 52100 } }
```
`savingsOnlyMeters`는 지역 탐색 전 거리(개선 효과를 화면에 보여 주기 위함).

### `GET /api/dispatches?date=&vehicleId=`
`[ Dispatch ]` (날짜 필수)

`Dispatch`
```json
{ "id": 900, "date": "2026-12-28", "status": "PLANNED", "version": 0,
  "vehicle": { "id": 5, "plate": "12가3456", "capacityKg": 5000.0,
               "transporter": { "id": 20, "name": "OO운수" } },
  "assignedKg": 4200.0, "totalMeters": 23100,
  "stops": [ { "seq": 1, "manifestId": 100, "emitter": { "id": 10, "name": "OO제조" },
               "lat": 37.50, "lng": 127.03, "declaredKg": 1200.0, "eta": "2026-12-28T09:20:00+09:00" } ],
  "processor": { "id": 30, "name": "OO자원", "lat": 37.45, "lng": 127.10 } }
```
`stops`는 `seq` 순. 처리시설은 `processor`로 따로 준다(마지막 하차지).

### `POST /api/dispatches/{id}/stops` — 수동 배정
요청
```json
{ "manifestId": 103, "seq": null, "version": 0 }
```
`seq`가 `null`이면 거리 증가가 가장 적은 위치에 끼워 넣는다(cheapest insertion). 응답 `200` — 바뀐 `Dispatch`.

### `DELETE /api/dispatches/{id}/stops/{manifestId}?version=` — 정지점 빼기
응답 `200` — 바뀐 `Dispatch`.

### `POST /api/dispatches/{id}/confirm` — 확정 (ADMIN)
요청 `{ "version": 2 }` → 응답 `200` — `Dispatch` (`CONFIRMED`). 포함된 인계서는 모두 `ASSIGNED`.

## 4b. 추가 결정 (2026-12-26, 프론트 질문에 대한 답)

1. **미배정 인계서 목록 API 추가:** `GET /api/dispatches/unassigned?processorId=` → `[ ManifestSummary ]` (W3 형식). `REQUESTED`이면서 어느 dispatch에도 들어가지 않은 인계서. 볼 수 있는 사람: `ADMIN`, `TRANSPORTER_STAFF`(운반자가 수동 배정할 수 있게. 이 목록에서는 W3의 당사자 제한을 적용하지 않음). 날짜 인자는 받지 않는다(2번).
2. **수거 날짜:** 인계서에는 수거 날짜가 없다. 자동 배차·미배정 목록은 날짜와 상관없이 `REQUESTED` 전체를 대상으로 한다. `date`는 배차(dispatch)의 운행 날짜일 뿐이다. 수거 희망일은 W4 2차(시간창)에서 다룬다.
3. **빈 배차 만들기 API 추가:** `POST /api/dispatches` 요청 `{ "date": "2026-12-28", "vehicleId": 5, "processorId": 30 }` → 응답 `201` `Dispatch` (`PLANNED`, `stops` 비어 있음). 권한은 수동 배정과 같다(`ADMIN` 또는 그 차량의 운반자). 같은 날짜·차량에 이미 dispatch가 있으면 409 `ALREADY_DISPATCHED`.
4. **지도:** 프론트는 기존 RegionMap과 같은 OpenLayers + OSM으로 경로 지도를 만든다(카카오 아님). 백엔드 영향 없음.

## 4c. 추가 결정 2 (2026-12-26, 프론트 완료 보고에 대한 답)

1. **`Dispatch.vehicle`에 `depot` 추가:** `"vehicle": { ..., "depot": { "lat": 37.51, "lng": 127.02 } }`. 지도가 차고에서 출발하는 선을 그린다.
2. **배차 API 검사 순서:** 401 → 404 → 403 → 400 → 409(`ILLEGAL_TRANSITION`, `ALREADY_DISPATCHED`, `CAPACITY_EXCEEDED`, `NOTHING_TO_DISPATCH`) → 409 `CONCURRENT_MODIFICATION`. W3와 같은 원칙.
3. **400 `INVALID_INPUT` 추가 경우:** 처리 회사가 dispatch와 다른 인계서를 넣을 때, dispatch에 없는 정지점을 뺄 때.
4. **정지점 없는 배차 확정:** 409 `NOTHING_TO_DISPATCH`.
5. **`unassigned`의 `processorId`:** 선택 인자. 없으면 모든 처리 회사의 미배정 건.

## 4d. 추가 결정 3 (2026-12-26, 백엔드 1차 보고에 대한 답)

1. 수동 배정 본문의 없는 `manifestId` → 400 `INVALID_INPUT` (경로의 배차·차량 id가 없을 때만 404).
2. `PLANNED` 배차에 든 인계서:
   - W3 `/transitions`로 `ASSIGNED`로 바꾸려 하면 409 `ALREADY_DISPATCHED`.
   - 취소(`CANCELLED`)는 허용한다. 같은 트랜잭션에서 정지점을 빼고 `assignedKg`·`totalMeters`·`seq`를 다시 계산하며 dispatch `version`을 올린다.
3. `eta`: 운행일 09:00 차고 출발, 30km/h, 상차 시간 없음, 분 단위 반올림. 시간창(2차)에서 바꾼다.
4. 배차 확정 이력: actor = 확정한 관리자, memo = "배차 #id 확정".

## 4e. W4 2차-2 시간창 (VRPTW) 추가 (2026-12-26)

근거: `implementation-plan.md` §5-2b.

**데이터 (Flyway V4):**
- `manifest` + `pickup_date`(DATE, null 허용 → null이면 날짜 무관), `window_open`·`window_close`(TIME, null이면 회사 기본값), `service_minutes`(INT, null이면 회사 기본값).
- `company` + `default_window_open`, `default_window_close`, `default_service_minutes`(배출 회사용, 기본 09:00~18:00, 15분).
- `vehicle` + `shift_start`(TIME, 기본 09:00), `shift_end`(기본 18:00).

**API 변경 (기존 필드는 그대로, 추가만):**
- `POST /api/manifests` 요청에 선택 필드 `pickupDate`, `windowOpen`, `windowClose`(`"HH:mm"`), `serviceMinutes`. `windowOpen ≥ windowClose`이면 400 `INVALID_INPUT`.
- `ManifestSummary`·`ManifestDetail`에 `pickupDate`, `window: { "open": "09:00", "close": "12:00" }`(회사 기본값 적용 후 실제 값), `serviceMinutes`.
- `GET /api/vehicles` 응답에 `shiftStart`, `shiftEnd`.
- 자동 배차(`POST /api/dispatches/plan`) 대상: `REQUESTED` 중 `pickupDate`가 null이거나 운행 `date`와 같은 것. 미배정 목록(`GET /api/dispatches/unassigned`)에 선택 인자 `date` 추가(같은 규칙).
- 자동 배차 요청에 선택 필드 `"timeWindows": true`(기본 true). false면 1차 방식(시간창 무시) — 비교 실험용.
- `stats`에 `vehicleCountWithoutTw`, `totalMetersWithoutTw`(같은 입력을 시간창 없이 돌린 결과, "시간 제약의 비용"), `waitMinutes`(총 대기 시간) 추가.
- `stops[]`에 `arrival`(도착), `serviceStart`(대기 후 상차 시작), `departure`, `window`, `waitMinutes` 추가. 기존 `eta`는 `serviceStart`와 같은 값으로 유지.
- 수동 배정: 넣으면 시간창을 어기게 되면 409 `TIME_WINDOW_VIOLATION`(메시지에 어느 정지점이 몇 분 늦는지). 수동 배정 cheapest insertion도 시간창을 지키는 위치만 고른다. 끼울 곳이 없으면 409 `TIME_WINDOW_VIOLATION`.
- 시간 규칙: 도착 > close면 불가, 도착 < open이면 open까지 대기. 처리시설 도착이 차량 `shiftEnd`를 넘으면 불가. 이동 시간은 1차와 같은 근사(하버사인 × 1.3, 30km/h).

**오류 추가:** 409 `TIME_WINDOW_VIOLATION`.

## 4f. 시간창 세부 결정 (2026-12-26, 프론트 목 단계 보고에 대한 답)

1. 시간창은 한쪽만 줘도 된다. 빈 쪽은 회사 기본값으로 채우고, 채운 결과가 `open ≥ close`이면 400 `INVALID_INPUT`.
2. `serviceMinutes`는 1 이상 정수(0·음수·소수는 400). 지난 `pickupDate`는 막지 않는다.
3. 차고 출발 시각 = 차량 `shiftStart`. (1차의 09:00 고정을 대체)
4. `Dispatch`에 `processorArrival`(처리시설 도착 시각) 추가. 정지점이 없으면 `null`.
5. `stats`에 `unassignedCount`, `unassignedCountWithoutTw` 추가. 거리 비교는 실은 건수가 같을 때만 공정하므로 화면은 건수가 다르면 안내한다.
6. `timeWindows=false`로 짠 배차도 수동 배정 때는 시간창을 검사한다(늦는 정지점이 이미 있으면 409가 날 수 있음, 정상).
7. 수동 배정 때 인계서 `pickupDate`가 있고 배차 `date`와 다르면 400 `INVALID_INPUT`.
8. 배차 409 검사 순서: `ILLEGAL_TRANSITION` → `ALREADY_DISPATCHED` → `CAPACITY_EXCEEDED` → `TIME_WINDOW_VIOLATION` → `NOTHING_TO_DISPATCH` → `CONCURRENT_MODIFICATION`.

## 5. 위치 데이터

- `company`에 이미 `lat`, `lng`가 있다. 수거 지점 = 배출 회사 위치, 하차 = 처리 회사 위치.
- 시드: 운반 회사마다 차량 2~3대(용량 3,000~8,000kg, 번호판 가짜 값), 서울 안 배출 회사 15곳 이상과 REQUESTED 인계서 20건 이상(local·test만). W3 시드와 같은 `db/demo` 규칙.

## 6. 벤치마크 (백엔드만, 화면 영향 없음)

- CVRPLIB X 세트 10개 인스턴스와 최적해를 `data-pipeline/benchmarks/cvrplib/`에 둔다.
- 측정: Savings 단독 vs Savings + 2-opt + relocate의 `gap = (내 해 − 최적해) / 최적해`와 실행시간. 결과 표를 `docs/w4-benchmark.md`에. 목표치 없이 측정값 그대로.
