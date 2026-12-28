# CVRPLIB X 세트 (W4 배차 벤치마크)

- 인스턴스: Uchoa, Pecin, Pessoa, Poggi, Subramanian, Vidal (2017) "New benchmark instances for the Capacitated Vehicle Routing Problem" 의 X 세트 중 가장 작은 10개 (n = 101 ~ 143, 차고 포함).
- 받은 곳: CVRPLIB(galgos.inf.puc-rio.br/cvrplib) 원본을 그대로 담은 PyVRP 저장소 사본
  `https://raw.githubusercontent.com/PyVRP/Instances/main/CVRP/<이름>.vrp|.sol` (2026-12-26). CVRPLIB 사이트의 옛 직접 링크는 404 였다.
- `.vrp`: TSPLIB 형식 (EUC_2D, 노드 1 = 차고). `.sol`: 경로(고객 번호, 차고 제외)와 `Cost` = 최적해 값(이 10개는 모두 최적이 증명된 값).
- 거리: TSPLIB 규칙대로 유클리드 거리를 가장 가까운 정수로 반올림 (`EuclideanDistanceProvider(true)`). `VrpSolverTest` 가 X-n101-k25 최적해를 이 함수로 다시 재서 27591 이 나오는지 확인한다.

| 인스턴스 | 최적해 |
|---|---:|
| X-n101-k25 | 27591 |
| X-n106-k14 | 26362 |
| X-n110-k13 | 14971 |
| X-n115-k10 | 12747 |
| X-n120-k6 | 13332 |
| X-n125-k30 | 55539 |
| X-n129-k18 | 28940 |
| X-n134-k13 | 10916 |
| X-n139-k10 | 13590 |
| X-n143-k7 | 15700 |

실행: `./gradlew benchmark` → `build/benchmark/w4-benchmark-table.md`. 결과 해설은 `docs/w4-benchmark.md`.
