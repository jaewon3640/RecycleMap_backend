# W5 API 계약 — 정산 (단가 · 월 정산 잡 · 원장 · 지급 · 대사)

작성: [개발] PM, 2026-12-26. 근거: `implementation-plan.md` §6 (P5, MVP). 오류 형식·검사 순서·페이징은 W3 계약(`w3-api-contract.md`)을 그대로 따른다.
백엔드·프론트 봇은 이 문서를 같은 스펙으로 쓴다. 바꿔야 하면 코드보다 이 문서를 먼저 고치고 PM에게 알린다.

## 0. 용어와 부호

- **기간 `period`**: `"YYYY-MM"`. 인계서가 `PROCESSED`가 된 시각(KST) 기준으로 그 달에 들어간다.
- **금액**: 원 단위 정수(`long`). 계산은 `BigDecimal`, `금액 = round(netKg / 1000 × pricePerTon)`, HALF_UP.
- **원장(ledger)**: 추가만 한다(append-only). 고치려면 `ADJUST`를 새로 쓴다.
- **잔액 부호**: 회사 기준 `balance > 0` = 그 회사가 플랫폼에 **낼 돈**, `< 0` = 플랫폼이 그 회사에 **줄 돈**.

| `LedgerType` | 대상 | 부호 | 언제 |
|---|---|---|---|
| `CHARGE` | 배출 회사 | + | 월 정산 잡: 처리량 × 배출 단가 |
| `PAYABLE` | 운반·처리 회사 | − | 월 정산 잡: 처리량 × 운반·처리 단가 |
| `PAYMENT` | 운반·처리 회사 | + | 지급 확정 API: 실제로 돈을 보냄 |
| `RECEIPT` | 배출 회사 | − | 입금 확인 API: 배출 회사가 돈을 냄 |
| `ADJUST` | 누구나 | ± (`amount`에 부호) | 관리자 수동 조정 |

> 계획서 §6-1은 `CHARGE|PAYMENT|ADJUST` 3가지였지만, 발생(청구·지급할 돈)과 실제 돈의 이동을 구분하려고 `PAYABLE`, `RECEIPT`를 더했다.

## 1. 데이터 (Flyway V5)

```
unit_price         (id, waste_type_id, party_role[EMITTER|TRANSPORTER|PROCESSOR], price_per_ton, valid_from)
settlement_run     (id, period UNIQUE, status[RUNNING|DONE|FAILED], manifest_count, started_at, finished_at)
settlement_ledger  (id, company_id, type, amount, manifest_id NULL, period, memo, idempotency_key UNIQUE NULL, created_at)
settlement_balance (company_id PK, balance, updated_at)          -- 스냅샷, 실험 2단계에서 사용
idempotency_record (key PK, request_hash, response_status, response_body, created_at)
```
- 단가는 `valid_from ≤ 인계서 PROCESSED 날짜`인 것 중 가장 최근 것. 없으면 그 인계서는 정산에서 빠지고 `skipped`에 들어간다.
- 같은 인계서·같은 회사·같은 종류의 원장 행은 한 번만(월 정산 잡 재실행 멱등의 기준, 유니크 제약 권장).

## 2. API

### 단가
- `GET /api/unit-prices?wasteTypeId=&partyRole=` → `[ { "id", "wasteType": {id,code,name}, "partyRole", "pricePerTon", "validFrom": "2026-12-01" } ]` (ADMIN, 다른 역할은 자기 역할 단가만)
- `POST /api/unit-prices` (ADMIN) `{ "wasteTypeId", "partyRole", "pricePerTon", "validFrom" }` → 201. 같은 (종류, 역할, validFrom)이 있으면 409 `DUPLICATE_PRICE`. 기존 단가는 고치지 않고 새 `validFrom`으로 추가한다.

### 월 정산 잡
- `POST /api/settlements/{period}/run` (ADMIN) → 200
```json
{ "period": "2026-12", "status": "DONE", "manifestCount": 22, "ledgerCount": 66,
  "skipped": [ { "manifestId": 105, "reason": "NO_UNIT_PRICE" } ],
  "rerun": false, "elapsedMs": 120 }
```
  - 같은 `period`를 다시 돌려도 결과가 같다(멱등). 두 번째는 `"rerun": true`, 원장 행 수 변화 없음.
  - 이미 `RUNNING`이면 409 `SETTLEMENT_RUNNING`. 미래 달이면 400 `INVALID_INPUT`.
- `GET /api/settlements/runs` (ADMIN) → `[ { "period", "status", "manifestCount", "startedAt", "finishedAt" } ]`

### 원장 · 잔액 · 요약
- `GET /api/settlements/ledger?companyId=&period=&type=&cursor=&size=` → `{ "items": [ LedgerEntry ], "nextCursor": null }`
```json
LedgerEntry = { "id": 1, "company": { "id": 10, "name": "OO제조", "role": "EMITTER" },
  "type": "CHARGE", "amount": 180000, "manifestId": 100, "period": "2026-12",
  "memo": null, "createdAt": "..." }
```
  `amount`는 부호를 붙인 값(위 표 기준). ADMIN은 전체, 다른 역할은 자기 회사만(`companyId` 무시).
- `GET /api/settlements/balances?companyId=` → `[ { "company": {...}, "balance": 180000, "source": "LEDGER", "asOf": "..." } ]`
  `source`: `LEDGER`(원장 합계로 계산) 또는 `SNAPSHOT`(스냅샷 테이블). 실험 단계에 따라 서버가 정한다.
- `GET /api/settlements/{period}/summary` → 회사별 한 줄
```json
{ "period": "2026-12", "rows": [ { "company": {...}, "netKg": 1200.0, "charge": 180000, "payable": 0,
  "paid": 0, "received": 0, "adjust": 0, "balance": 180000 } ],
  "totals": { "charge": 900000, "payable": -700000, "platformMargin": 200000 } }
```

### 지급 · 입금 (멱등)
- `POST /api/settlements/{period}/payments` (ADMIN), 헤더 `Idempotency-Key: <uuid>` 필수(없으면 400 `INVALID_INPUT`)
```json
{ "items": [ { "companyId": 20, "amount": 350000, "memo": "12월 운반비" } ] }
```
  → 200 `{ "ledgerIds": [ ... ], "replayed": false }`. 같은 키·같은 본문으로 다시 보내면 원장은 늘지 않고 **처음과 같은 응답**(`"replayed": true`만 다름). 같은 키·다른 본문이면 409 `IDEMPOTENCY_KEY_REUSED`. 줄 돈(음수 잔액)보다 많이 보내면 409 `OVERPAYMENT`.
- `POST /api/settlements/{period}/receipts` (ADMIN) — 배출 회사 입금 확인. 형식·멱등 규칙은 payments와 같고, 낼 돈보다 많으면 409 `OVERPAYMENT`.
- `POST /api/settlements/adjustments` (ADMIN) `{ "companyId", "amount"(부호 포함, 0 불가), "period", "memo"(필수) }` + `Idempotency-Key` → 201

### 대사
- `POST /api/settlements/reconcile` (ADMIN) → 200
```json
{ "checked": 12, "mismatches": [ { "companyId": 20, "ledgerSum": -350000, "snapshot": -300000, "fixed": true } ] }
```
  원장 합계와 스냅샷이 다르면 원장을 기준으로 스냅샷을 고친다(`fixed: true`).

## 2b. 추가 결정 (2026-12-26, 프론트 목 단계 보고에 대한 답)

1. **멱등 기록은 성공(2xx)만 남긴다.** 4xx(`OVERPAYMENT` 등)·5xx는 남기지 않으므로, 금액을 고쳐 같은 키로 다시 보내도 `IDEMPOTENCY_KEY_REUSED`가 아니다. (실패한 요청은 원장에 아무것도 쓰지 않았으므로 재시도가 안전하다.)
2. **요약의 `balance`** = 그 달 원장 합(그 달 순변동). 같은 행에 `closingBalance`(그 달 말까지의 누적 잔액)를 추가한다.
3. **조정 응답 201 본문** = 지급과 같은 `{ "ledgerIds": [...], "replayed": false }`.
4. **잡 재실행:** 아직 정산되지 않은 `PROCESSED` 인계서(새로 처리됐거나, 전에는 단가가 없어 skipped였던 건)만 행을 추가한다. 이미 정산된 인계서는 단가가 바뀌어도 다시 계산하지 않는다(바뀐 단가는 `ADJUST`로 반영).
5. **월별 추이 API 추가:** `GET /api/settlements/balances/history?companyId=&from=2026-07&to=2026-12` → `[ { "period": "2026-12", "closingBalance": 180000 } ]`. 권한은 잔액과 같다.

## 2c. 추가 결정 2 (2026-12-26)

1. **추이(`balances/history`):** `from`~`to`의 모든 달을 오래된 순으로 준다. 원장이 없는 달은 직전 누적 잔액을 그대로 채운다(첫 원장 전 달은 0). 범위는 최대 24개월, 넘으면 400.
2. **추이 인자:** ADMIN이 `companyId` 없이 부르면 400 `INVALID_INPUT`. 다른 역할은 `companyId`를 무시하고 자기 회사. `from > to`면 400. 둘 다 생략하면 최근 12개월. 하나만 주면 400.
3. **요약 행:** 그 달 원장이 없어도 `closingBalance ≠ 0`인 회사는 넣는다(그 달 값은 0, `closingBalance`만 있음). 둘 다 0인 회사는 넣지 않는다.

## 3. 오류 추가

| HTTP | code | 언제 |
|---|---|---|
| 409 | `SETTLEMENT_RUNNING` | 같은 기간 잡이 이미 실행 중 |
| 409 | `DUPLICATE_PRICE` | 같은 단가 키 |
| 409 | `IDEMPOTENCY_KEY_REUSED` | 같은 키로 다른 본문 |
| 409 | `OVERPAYMENT` | 잔액보다 많은 지급·입금 |

검사 순서: 401 → 404 → 403 → 400 → 409(위 순서대로) — W3·W4와 같은 원칙.

## 4. 화면 (프론트)

| 화면 | 역할 | 내용 |
|---|---|---|
| 정산 요약 | ADMIN | 기간 선택, 잡 실행 버튼과 결과(skipped 포함), 회사별 요약 표, 합계·플랫폼 마진, recharts 막대(회사별 청구·지급) |
| 원장 | 전체(자기 회사) | 기간·종류 필터, 커서 더 보기, 부호별 색 |
| 잔액 | 전체(자기 회사) | 현재 잔액과 `source` 표시, 월별 추이 선 그래프 |
| 지급·입금·조정 | ADMIN | 회사·금액 입력, 보낼 때마다 새 `Idempotency-Key`(같은 화면에서 재시도할 때는 같은 키 재사용), `replayed`면 "이미 처리됨" 안내 |
| 단가 | ADMIN | 종류×역할 표, 새 단가 추가 |
| 대사 | ADMIN | 실행 버튼, 불일치 목록 |

## 5. 실험 (백엔드만, `implementation-plan.md` §6-3 순서 그대로)

1. 원장만으로 잔액(`SUM`) — 원장 10만 건 생성(`WITH RECURSIVE`), EXPLAIN과 응답시간 (Before)
2. 스냅샷 도입 → 재측정 (After)
3. 대사 잡: 인위적 불일치 주입 → 100% 감지·수정
4. 멱등성: 같은 키 2회 → 원장 1건, 같은 200 응답
5. 잡 재실행 멱등: `period` 기준 DELETE+INSERT vs UPSERT 비교 후 선택

결과는 저장소 `docs/w5-settlement-experiments.md`.
