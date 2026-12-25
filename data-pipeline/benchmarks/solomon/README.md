# Solomon VRPTW (W4 시간창 벤치마크)

- 인스턴스: Solomon (1987) "Algorithms for the Vehicle Routing and Scheduling Problems with Time Window Constraints" 의 100 고객 세트 중
  C1 · R1 · RC1 각 2개 = C101, C102, R101, R102, RC101, RC102. C = 고객이 모여 있음, R = 흩어져 있음, RC = 섞임. 1 계열 = 시간창이 좁고 운행 시간이 짧다.
- 받은 곳: PyVRP 저장소 사본 `https://raw.githubusercontent.com/PyVRP/Instances/main/VRPTW/Solomon/<이름>.vrp|.sol` (2026-12-26).
  원본 Solomon 형식을 VRPLIB 형식으로 바꾼 것이다(그 저장소 README).
- `.vrp`: 노드 1 = 차고, 2..101 = 고객. `VEHICLES` 25 · `CAPACITY` 200, `SERVICE_TIME` = 고객 상차 시간(C 90, R · RC 10),
  `TIME_WINDOW_SECTION` = [ready, due] (차고 줄 = 운행 가능 시간).
- `.sol`: 최고 기록(BKS) 경로와 `Cost`. **DIMACS 규칙** — 목적은 총거리 최소(차량 수가 아님), 거리 · 이동 시간은 유클리드 거리를 소수 첫째 자리에서 버린 값.
  BKS 의 출처는 CVRPLIB (그 저장소 README).
- `VrptwSolverTest` 가 6개 BKS 경로를 우리 거리 함수(`SolomonInstance.DIMACS`) · 시간 규칙으로 다시 재서 Cost 와 같고 모든 시간창 · 용량을 지키는지 확인한다.

| 인스턴스 | BKS 차량 | BKS 거리 |
|---|---:|---:|
| C101 | 10 | 827.3 |
| C102 | 10 | 827.3 |
| R101 | 20 | 1637.7 |
| R102 | 18 | 1466.6 |
| RC101 | 15 | 1619.8 |
| RC102 | 14 | 1457.4 |

주의: 논문에서 흔히 보는 "차량 수 우선" 기록(예: R101 19대)은 다른 규칙(차량 수 먼저, 거리는 소수 그대로)이라 이 표와 직접 비교하지 않는다.

실행: `./gradlew benchmark` → `build/benchmark/w4-solomon-table.md`. 결과 해설은 `docs/w4-benchmark.md`.
