# W6 계약 — 계근 대사 · SPC 관리도 · 클레임 (Flyway V7)

작성: [개발] PM, 2026-12-28. 근거: `implementation-plan.md` §7 (P4), §4-6 (Board 제거 · Feedback → Claim, 오너 채택). 오류 형식·검사 순서는 W3 계약(401 → 404 → 403 → 400 → 409 규칙 → 409 `CONCURRENT_MODIFICATION`, `MALFORMED_REQUEST`는 맨 앞)을 따른다.
백엔드·프론트 봇은 이 문서를 같은 스펙으로 쓴다. 바꿔야 하면 코드보다 이 문서를 먼저 고치고 PM에게 알린다.

## 0. 용어

- 오차율 `e = (netKg − declaredKg) / declaredKg`. `netKg`는 인계서에 할당된 계근 무게(MQTT 비례 할당 `allocation` 포함), `declaredKg`는 배출자 신고량. 소수 4자리 반올림(HALF_UP)로 저장.
- 대상 인계서: 계근이 있고 상태가 `RECEIVED` 또는 `PROCESSED`. `declaredKg = 0`은 대상에서 뺀다.
- 판정 방식 `method`: `FIXED`(고정 허용오차) | `SPC_RULE1`(관리한계 이탈) | `SPC_RULE2`(같은 쪽 연속 8점).

## 1. 데이터 (Flyway V7)

```
weighing_discrepancy (id, manifest_id, generator_id, period(YYYY-MM), declared_kg, net_kg, error_rate DECIMAL(9,4),
                      method[FIXED|SPC_RULE1|SPC_RULE2], status[OPEN|CLAIMED|RESOLVED|DISMISSED],
                      detected_at, run_id, UNIQUE(manifest_id, method))
discrepancy_run      (id, period, status[RUNNING|COMPLETED|FAILED], tolerance DECIMAL(5,4), baseline_n,
                      manifest_count, discrepancy_count, started_at, finished_at)
spc_baseline         (generator_id PK, baseline_n, center_line, mr_bar, sigma, ucl, lcl, computed_at)
claim                (id, discrepancy_id, generator_id, claimed_kg, reason(500), status[OPEN|ACCEPTED|REJECTED],
                      decided_by NULL, decided_at NULL, decision_memo(500) NULL, adjust_ledger_id NULL,
                      created_by, created_at, version)
-- 기존 board · feedback 관련 테이블은 V7에서 DROP (데이터 보존 불필요, 시민 화면은 이미 제거됨)
```

- 설정값: `recycle.discrepancy.tolerance=0.10`, `recycle.spc.baseline-n=20`, `recycle.spc.run-length=8`.

## 2. 판정 규칙

1. **FIXED:** `|e| > tolerance`면 불일치.
2. **SPC (배출자별 I-MR):** 배출자의 대상 인계서를 계근 시각 오름차순으로 줄 세움.
   - 기준 구간 = 처음 `baseline-n`건. 건수가 모자라면 그 배출자는 SPC 판정 안 함(FIXED만).
   - `CL = 평균(e)`, `MR̄ = 평균(|e_i − e_{i−1}|)`, `σ = MR̄ / 1.128`, `UCL = CL + 3σ`, `LCL = CL − 3σ`.
   - Rule 1: 점이 `UCL` 초과 또는 `LCL` 미만.
   - Rule 2: 같은 쪽(`e > CL` 또는 `e < CL`)으로 연속 8점 → 8번째 점부터 그 연속이 끊길 때까지 모든 점에 `SPC_RULE2`. `e = CL`이면 연속이 끊긴다.
   - 기준 구간 안의 점도 판정한다(한계는 기준 구간으로만 계산).
3. 한 인계서가 여러 방식에 걸리면 방식마다 한 행(`UNIQUE(manifest_id, method)`).

## 3. 대사 잡 (Spring Batch)

- `POST /api/discrepancies/runs?period=YYYY-MM` (ADMIN). 응답 200 `{runId, period, status, manifestCount, discrepancyCount, rerun}`.
- 그 달 대상 인계서를 chunk(100)로 처리. 기준선은 매 실행마다 전체 이력으로 다시 계산해 `spc_baseline`에 덮어씀.
- **재실행:** 이미 있는 (manifest, method) 행은 건드리지 않고 새로 걸린 것만 추가. 판정에서 빠진 기존 행도 지우지 않음(이미 클레임이 붙었을 수 있음). 같은 달 2회 실행 = 결과 동일.
- 같은 달 RUNNING이 있으면 409 `DISCREPANCY_RUNNING`. 30분 넘은 RUNNING은 앱이 꺼진 것으로 보고 넘겨받음(W5 §2d-4와 같음). 실패는 500 + FAILED.
- 새 불일치가 생기면 관리자 알림: 기존 알림 수단이 없으면 `discrepancy_run`의 `discrepancy_count`와 대시보드 배지로 대신한다(별도 알림 시스템 만들지 않음).

## 4. API

```
GET  /api/discrepancies?period=&generatorId=&method=&status=&page=&size=     ADMIN 전체, GENERATOR 자기 것만(generatorId 무시)
GET  /api/discrepancies/{id}                                                 위와 같은 권한
GET  /api/discrepancies/runs?period=                                         ADMIN
GET  /api/spc/generators/{generatorId}/chart?from=&to=                       ADMIN, 그 GENERATOR 본인
     → { generatorId, baseline: {n, centerLine, sigma, ucl, lcl} | null,
         points: [{manifestId, measuredAt, errorRate, rule1, rule2, inBaseline}] }   measuredAt 오름차순
GET  /api/spc/summary?period=                                                ADMIN — 배출자별 {generatorId, name, points, rule1Count, rule2Count, fixedCount}

POST /api/claims                         GENERATOR  {discrepancyId, claimedKg, reason}  → 201 claim
GET  /api/claims?status=&page=&size=     ADMIN 전체, GENERATOR 자기 것
GET  /api/claims/{id}
POST /api/claims/{id}/accept             ADMIN  {memo?}  → 200 claim (adjustLedgerId 채움)
POST /api/claims/{id}/reject             ADMIN  {memo}   → 200 claim
```

- 목록 기본 정렬: 최신 먼저. `size` 최대 100. 기간 인자 규칙은 W5 §2c를 따른다(`from`·`to` 하나만 주면 400, 최대 24개월, 둘 다 생략 = 최근 12개월).
- **클레임 만들기:** 불일치가 그 배출자 것이고 status `OPEN`이어야 함. 성공하면 불일치 status `CLAIMED`. 한 불일치에 열린 클레임은 1건(이미 있으면 409 `CLAIM_EXISTS`). `claimedKg`는 0 초과 정수 또는 소수 3자리까지.
- **수락:** 정산 조정액 = `(claimedKg − netKg) × 그 인계서 정산에 쓴 배출자 단가(원/톤) / 1000`, 원 단위 HALF_UP. 배출자에게 `ADJUST` 원장 1행(부호: 청구를 줄이면 음수, W5 §0 부호 규칙). 조정 원장의 `Idempotency-Key = "claim-{id}"`로 W5 조정 API와 같은 경로를 탄다. 불일치·같은 인계서의 다른 방식 행 모두 `RESOLVED`.
  - 그 인계서가 아직 정산되지 않았으면(정산 원장 없음) 409 `NOT_SETTLED` — 정산 잡을 먼저 돌린다.
  - 조정액이 0이면 원장을 만들지 않고 `adjustLedgerId = null`.
- **거절:** 불일치는 `OPEN`으로 돌아감(다시 클레임 가능). `memo` 필수.
- 상태가 `OPEN`이 아닌 클레임을 수락·거절하면 409 `INVALID_CLAIM_STATUS`. 동시 결정은 `@Version` → 409 `CONCURRENT_MODIFICATION`.
- 관리자가 불일치를 직접 닫기: `POST /api/discrepancies/{id}/dismiss {memo}` → `DISMISSED` (OPEN일 때만, 아니면 409 `INVALID_DISCREPANCY_STATUS`).

## 4b. 추가 결정 (2026-12-28, 백엔드 질문 8가지 — 모두 제안대로)

1. **오류 코드:** 403은 `ACCESS_DENIED`(W3 실제 코드). 404는 `DISCREPANCY_NOT_FOUND`, `CLAIM_NOT_FOUND`, 차트의 없는 `generatorId`는 `RESOURCE_NOT_FOUND`. (§5의 `NOT_FOUND`·`FORBIDDEN` 표기를 이것으로 바꾼다.)
2. **목록 응답:** `{items, page, size, totalElements, totalPages}`. `page`는 0부터, 기본 `size` 20. `size`가 1~100 밖이거나 `page < 0`이면 400 `INVALID_INPUT`.
3. **수락 ADJUST 원장의 기간:** 결정한 달이 아니라 그 인계서 `CHARGE` 원장의 기간.
4. **이중 조정 막기:** 열린 클레임은 **인계서당** 1개(두 번째는 409 `CLAIM_EXISTS`). 수락된 클레임이 있는 인계서에서 새로 잡힌 행은 바로 `RESOLVED`로 저장. 수락하면 그 인계서의 행을 모두 `RESOLVED`로 바꾸되 `DISMISSED` 행은 그대로.
5. **응답 필드:**
   - 불일치: `{id, manifestId, generatorId, generatorName, period, declaredKg, netKg, errorRate, method, status, detectedAt, runId, dismissMemo}`
   - 클레임: `{id, discrepancyId, manifestId, generatorId, generatorName, declaredKg, netKg, errorRate, method, claimedKg, reason, status, expectedAdjustAmount, decidedBy, decidedAt, decisionMemo, adjustLedgerId, createdBy, createdAt, version}`. `expectedAdjustAmount`는 서버가 계산(정산 전이면 `null`). `decidedBy`·`createdBy`는 사용자 id.
6. **dismiss:** `memo` 필수. V7 `weighing_discrepancy`에 `dismiss_memo`, `dismissed_by`, `dismissed_at`(nullable) 추가.
7. **인계서의 달:** `weighed_at`의 달(KST). 대사 잡·차트 `from`/`to`·요약 모두 같은 기준.
8. **판정 값:** 어디서나 소수 4자리로 반올림해 저장한 `e`로 판정(DB만 보고 재현 가능).

## 4c. 추가 결정 2 (2026-12-30, 양쪽 1차 구현 뒤 — 백엔드 080008b · 프론트 e51d8b2)

1. **SPC 요약 건수:** 백엔드 기준(저장된 불일치 행 수, 모든 상태)으로 통일. 잡을 돌리기 전이면 0. 프론트는 재계산하지 않고 응답 값을 그대로 쓴다. `points`는 그 달 대상 건수.
2. **SPC 요약에 기준선 상태 추가:** 행마다 `baselineReady`(boolean)와 `baselineCount`(지금까지 대상 건수). `baselineReady=false`면 표에 "기준 건수 부족(n/20)".
3. **클레임 응답에 `settlementPeriod` 추가:** 그 인계서 `CHARGE` 원장의 기간(YYYY-MM), 정산 전이면 `null`. `NOT_SETTLED` 안내는 측정 달(§4b-7)로 "YYYY-MM 정산 후 수락 가능"이라고 쓴다.
4. **실행 기록(`GET /discrepancies/runs`):** 응답은 `discrepancy_run` 행 배열 `[{id, period, status, tolerance, baselineN, manifestCount, discrepancyCount, startedAt, finishedAt}]`, 최신 먼저. 백엔드 실제 응답이 다르면 백엔드가 이 모양으로 맞춘다.
5. **검사 순서:** 클레임 만들 때 `CLAIM_EXISTS`를 `INVALID_DISCREPANCY_STATUS`보다 먼저. 미래 달은 `period`·`from`·`to`를 받는 모든 곳에서 400. `period` 없음이 400인 곳은 `POST runs`와 `GET spc/summary`뿐이고, `GET discrepancies`·`GET runs`는 `period`가 없으면 모든 달을 준다.
6. **표현:** SPC 판정(Rule 1·Rule 2)은 화면에서 "확정 오류"가 아니라 **"확인할 신호"**로 보여 준다(Rule 2 정밀도가 낮음, 실험 결과). FIXED만 "허용오차 초과"로 표시.
7. **백엔드가 정한 것 확정:** 관리도는 전체 이력으로 즉시 계산(잡 전에도 보임), `EMITTER_STAFF` = GENERATOR, 오차율 상한 99999.9999, `claimedKg` 최대 999,999,999.999, reason·memo 500자, 수락 본문 생략 가능, `expectedAdjustAmount`는 끝난 클레임에도 계산.
9. **정산 예정 달 (2026-12-30 추가):** 클레임 응답에 `expectedSettlementPeriod` 추가 = 그 인계서가 `PROCESSED`된 달(KST, W5 정산 기준), 아직 처리 전이면 `null`. 이미 정산됐으면 `settlementPeriod`와 같다. `NOT_SETTLED` 안내는 `expectedSettlementPeriod`가 있으면 "YYYY-MM 정산 후 수락 가능", `null`이면 "처리 완료 후 정산하면 수락 가능". §4c-3의 "측정 달" 기준 안내는 이것으로 바꾼다.
8. **실험 기대치 수정 (§7-3):** 신고량 −8%는 오차율 +8.7%라 고정 10%도 편향 점의 26.5%를 잡는다. "고정 10%는 못 잡는다"가 아니라 "고정 10%는 26.5%·중앙값 3건, I-MR은 93.8%·중앙값 1건"이 측정 결과다.

## 5. 오류 추가

| code | HTTP | 언제 |
|---|---|---|
| `DISCREPANCY_RUNNING` | 409 | 같은 달 대사 잡 실행 중 |
| `CLAIM_EXISTS` | 409 | 그 불일치에 열린 클레임이 있음 |
| `INVALID_CLAIM_STATUS` | 409 | OPEN이 아닌 클레임 결정 |
| `INVALID_DISCREPANCY_STATUS` | 409 | OPEN이 아닌 불일치에 클레임·dismiss |
| `NOT_SETTLED` | 409 | 정산 원장 없는 인계서의 클레임 수락 |

없는 id는 404 `NOT_FOUND`, 남의 것은 403 `FORBIDDEN` (W3과 같음).

## 6. 화면 (프론트)

- **관리자 — 계근 대사:** 기간 선택, 잡 실행(실패 안내 + 실행 기록 갱신, W5와 같은 패턴), 불일치 목록(방식·상태 필터), dismiss.
- **관리자 — SPC:** 배출자 요약 표 → 배출자 관리도(`recharts` 선 + CL/UCL/LCL 기준선, Rule 1 점 빨강, Rule 2 점 주황, 기준 구간 음영). 기준선이 없으면 "기준 건수 부족" 안내.
- **배출자 — 내 불일치 · 클레임:** 내 불일치 목록, 클레임 작성(계근 무게·신고량·오차율 표시), 내 클레임 상태.
- **관리자 — 클레임 처리:** 목록, 수락(예상 조정액 미리 표시)·거절(memo 필수).
- 기존 시민용 Board/Feedback 화면은 이미 제거됨. 남은 라우트·메뉴가 있으면 지운다.

## 7. 실험 (백엔드)

1. D3 합성 데이터에 이상치 3% 주입(라벨 포함) + 특정 배출자 신고량 −8% 지속 편향 주입.
2. **감지율 표:** 고정 10% vs I-MR(Rule 1 · Rule 2 · 합) → 재현율 · 정밀도.
3. **편향 감지:** 편향 시작 후 몇 건 만에 잡는지(고정 10%는 못 잡는 것이 정상 결과).
4. 잡 2회 실행 동일, chunk 중간 실패 후 재시작 시 중복 0.
5. E2E: 불일치 → 클레임 → 수락 → ADJUST 원장 → W5 원장 대사 잡 통과.
결과는 저장소 `docs/w6-discrepancy-experiments.md`.
