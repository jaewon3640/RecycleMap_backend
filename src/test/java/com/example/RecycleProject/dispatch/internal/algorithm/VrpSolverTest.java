package com.example.RecycleProject.dispatch.internal.algorithm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** 배차 알고리즘 단위 테스트 (Spring 없이). */
class VrpSolverTest {

    private static final DistanceProvider EUCLID = new EuclideanDistanceProvider(false);

    @Test
    @DisplayName("하버사인 × 1.3: 서울시청 → 강남역 약 8.9km 직선 → 도로 근사 약 11.6km, 대칭")
    void haversine() {
        Location cityHall = new Location(37.5663, 126.9779);
        Location gangnam = new Location(37.4979, 127.0276);
        double straight = new HaversineDistanceProvider(1.0).meters(cityHall, gangnam);
        double road = new HaversineDistanceProvider().meters(cityHall, gangnam);
        assertThat(straight).isBetween(8_500.0, 9_300.0);
        assertThat(road).isCloseTo(straight * 1.3, within(1e-6));
        assertThat(new HaversineDistanceProvider().meters(gangnam, cityHall)).isCloseTo(road, within(1e-6));
    }

    @ParameterizedTest(name = "seed {0}")
    @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8})
    @DisplayName("용량 준수 · 모든 지점이 정확히 한 번(경로 또는 미배정) · 지역 탐색 후 거리 ≤ Savings 단독")
    void capacityCoverageAndImprovement(long seed) {
        VrpProblem p = randomOpen(seed, 60, 5, 2500);
        VrpSolver.Result r = VrpSolver.solve(p);

        for (VrpSolution s : List.of(r.savingsOnly(), r.improved())) {
            Set<Integer> seen = new HashSet<>();
            for (int v = 0; v < p.vehicleCount(); v++) {
                assertThat(s.load(p, v)).isLessThanOrEqualTo(p.capacity(v) + 1e-9);
                for (int c : s.routes().get(v)) assertThat(seen.add(c)).isTrue();
            }
            for (int c : s.unassigned()) assertThat(seen.add(c)).isTrue();
            assertThat(seen).hasSize(p.customerCount());
            assertThat(s.totalDistance()).isCloseTo(recompute(p, s), within(1e-6));
        }
        assertThat(r.improved().totalDistance()).isLessThanOrEqualTo(r.savingsOnly().totalDistance() + 1e-9);
        assertThat(r.improved().unassigned()).isEqualTo(r.savingsOnly().unassigned());
    }

    @Test
    @DisplayName("처리시설은 마지막 고정: 총거리 = 차고→…→처리시설, 차고 복귀 거리는 넣지 않는다")
    void facilityIsFixedLast() {
        Location depot = new Location(0, 0);
        Location facility = new Location(100, 0);
        // 차고 바로 옆 지점과 처리시설 바로 옆 지점: 복귀형이면 순서가 상관없지만, 끝 고정이면 가까운 것부터 가야 짧다
        List<VrpProblem.Customer> cs = List.of(
                new VrpProblem.Customer(new Location(90, 0), 1),
                new VrpProblem.Customer(new Location(10, 0), 1));
        VrpProblem p = VrpProblem.openToFixedEnd(cs, List.of(new VrpProblem.Vehicle(depot, 10)), facility, EUCLID);

        VrpSolution s = VrpSolver.solve(p).improved();
        assertThat(s.routes().get(0)).containsExactly(1, 0);          // 10 → 90 → 처리시설(100)
        assertThat(s.totalDistance()).isCloseTo(100.0, within(1e-9)); // 0→10→90→100, 복귀 0
        assertThat(p.endNode(0)).isNotIn(s.routes().get(0));           // 처리시설은 정지점 목록에 없고 항상 끝
    }

    @Test
    @DisplayName("용량 합이 모자라면 실을 수 있는 만큼만 싣고 나머지는 미배정 (차량보다 큰 단일 지점 포함)")
    void unassignedWhenFleetTooSmall() {
        List<VrpProblem.Customer> cs = new ArrayList<>();
        for (int i = 0; i < 6; i++) cs.add(new VrpProblem.Customer(new Location(i, 1), 1000));
        cs.add(new VrpProblem.Customer(new Location(3, 3), 9000)); // 어느 차량에도 안 들어감
        List<VrpProblem.Vehicle> vs = List.of(
                new VrpProblem.Vehicle(new Location(0, 0), 3000),
                new VrpProblem.Vehicle(new Location(0, 0), 2000));
        VrpProblem p = VrpProblem.openToFixedEnd(cs, vs, new Location(10, 0), EUCLID);

        VrpSolution s = VrpSolver.solve(p).improved();
        assertThat(s.unassigned()).contains(6).hasSize(2); // 5000kg 만 실린다 → 1000kg 하나 + 9000kg 하나 미배정
        assertThat(s.load(p, 0)).isLessThanOrEqualTo(3000);
        assertThat(s.load(p, 1)).isLessThanOrEqualTo(2000);
        assertThat(s.load(p, 0) + s.load(p, 1)).isEqualTo(5000);
    }

    @Test
    @DisplayName("손으로 만든 예: 두 무리 · 차량 2대 → 완전 탐색 최적해와 같다")
    void matchesOptimumOnHandMadeExample() {
        List<VrpProblem.Customer> cs = new ArrayList<>();
        for (double x : new double[]{1, 2, 3}) cs.add(new VrpProblem.Customer(new Location(x, 5), 1));
        for (double x : new double[]{1, 2, 3}) cs.add(new VrpProblem.Customer(new Location(x, -5), 1));
        List<VrpProblem.Vehicle> vs = List.of(
                new VrpProblem.Vehicle(new Location(0, 0), 3), new VrpProblem.Vehicle(new Location(0, 0), 3));
        VrpProblem p = VrpProblem.openToFixedEnd(cs, vs, new Location(6, 0), EUCLID);

        double optimum = bruteForce(p);
        assertThat(VrpSolver.solve(p).improved().totalDistance()).isCloseTo(optimum, within(1e-6));
    }

    @ParameterizedTest(name = "seed {0}")
    @ValueSource(longs = {11, 12, 13, 14, 15, 16})
    @DisplayName("작은 무작위 예(지점 8 · 차량 3): 완전 탐색 최적해 대비 gap ≤ 10%, Savings 단독보다 나쁘지 않다")
    void closeToOptimumOnSmallRandom(long seed) {
        VrpProblem p = randomOpen(seed, 8, 3, 400);
        double optimum = bruteForce(p);
        VrpSolver.Result r = VrpSolver.solve(p);
        assertThat(r.improved().unassigned()).isEmpty();
        assertThat(r.improved().totalDistance()).isGreaterThanOrEqualTo(optimum - 1e-6);
        assertThat((r.improved().totalDistance() - optimum) / optimum).isLessThanOrEqualTo(0.10);
    }

    @Test
    @DisplayName("고전 CVRP(복귀형)도 같은 코드로 푼다: CVRPLIB X-n101-k25 최적해를 우리 거리 함수로 다시 재면 27591")
    void cvrplibDistanceMatchesPublishedOptimum() throws Exception {
        CvrplibInstance x = CvrplibInstance.load("X-n101-k25");
        VrpProblem p = x.toProblem();
        double cost = 0;
        for (int v = 0; v < x.optimalRoutes().size(); v++) cost += p.routeDistance(v, x.optimalRoutes().get(v));
        assertThat(cost).isEqualTo(x.optimalCost()).isEqualTo(27591.0);

        VrpSolver.Result r = VrpSolver.solve(p);
        assertThat(r.improved().unassigned()).isEmpty();
        assertThat(r.improved().totalDistance()).isGreaterThanOrEqualTo(x.optimalCost());
        for (int v = 0; v < p.vehicleCount(); v++) assertThat(r.improved().load(p, v)).isLessThanOrEqualTo(x.capacity());
    }

    // ───────────────────────── helpers ─────────────────────────

    /** 서울 크기쯤의 평면(0..20000m)에 무작위 지점, 차량 출발지는 서로 다름, 처리시설 하나. */
    private static VrpProblem randomOpen(long seed, int n, int m, double maxDemand) {
        Random rnd = new Random(seed);
        List<VrpProblem.Customer> cs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            cs.add(new VrpProblem.Customer(new Location(rnd.nextDouble() * 20000, rnd.nextDouble() * 20000),
                    Math.round(100 + rnd.nextDouble() * maxDemand)));
        }
        List<VrpProblem.Vehicle> vs = new ArrayList<>();
        for (int v = 0; v < m; v++) {
            vs.add(new VrpProblem.Vehicle(new Location(rnd.nextDouble() * 20000, rnd.nextDouble() * 20000),
                    3000 + rnd.nextInt(6) * 1000));
        }
        return VrpProblem.openToFixedEnd(cs, vs, new Location(10000, 10000), EUCLID);
    }

    private static double recompute(VrpProblem p, VrpSolution s) {
        double total = 0;
        for (int v = 0; v < p.vehicleCount(); v++) total += p.routeDistance(v, s.routes().get(v));
        return total;
    }

    /** 완전 탐색: 지점마다 차량을 고르고(m^n), 차량별 최단 경로는 비트마스크 DP(출발 → 부분집합 → 끝). */
    private static double bruteForce(VrpProblem p) {
        int n = p.customerCount(), m = p.vehicleCount();
        double[][] best = new double[m][1 << n]; // best[v][mask] = 차량 v 가 mask 를 도는 최단 거리 (용량 초과면 ∞)
        for (int v = 0; v < m; v++) best[v] = openPathDp(p, v);
        int[] choice = new int[n];
        double bestTotal = Double.POSITIVE_INFINITY;
        long combos = (long) Math.pow(m, n);
        for (long code = 0; code < combos; code++) {
            long x = code;
            int[] masks = new int[m];
            for (int i = 0; i < n; i++) {
                choice[i] = (int) (x % m);
                x /= m;
                masks[choice[i]] |= 1 << i;
            }
            double total = 0;
            for (int v = 0; v < m && total < bestTotal; v++) total += best[v][masks[v]];
            bestTotal = Math.min(bestTotal, total);
        }
        return bestTotal;
    }

    private static double[] openPathDp(VrpProblem p, int v) {
        int n = p.customerCount();
        int full = 1 << n;
        double[][] dp = new double[full][n]; // dp[mask][last] = 출발 → mask(마지막 last) 최단
        for (double[] row : dp) Arrays.fill(row, Double.POSITIVE_INFINITY);
        for (int i = 0; i < n; i++) dp[1 << i][i] = p.d(p.startNode(v), i);
        for (int mask = 1; mask < full; mask++) {
            for (int last = 0; last < n; last++) {
                double cur = dp[mask][last];
                if (cur == Double.POSITIVE_INFINITY) continue;
                for (int nxt = 0; nxt < n; nxt++) {
                    if ((mask & (1 << nxt)) != 0) continue;
                    int nm = mask | (1 << nxt);
                    dp[nm][nxt] = Math.min(dp[nm][nxt], cur + p.d(last, nxt));
                }
            }
        }
        double[] result = new double[full];
        for (int mask = 1; mask < full; mask++) {
            double load = 0;
            for (int i = 0; i < n; i++) if ((mask & (1 << i)) != 0) load += p.demand(i);
            if (load > p.capacity(v) + 1e-9) {
                result[mask] = Double.POSITIVE_INFINITY;
                continue;
            }
            double b = Double.POSITIVE_INFINITY;
            for (int last = 0; last < n; last++) b = Math.min(b, dp[mask][last] + p.d(last, p.endNode(v)));
            result[mask] = b;
        }
        result[0] = 0;
        return result;
    }
}
