package com.example.RecycleProject.dispatch.internal.algorithm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** 시간창(VRPTW) 단위 테스트 (Spring 없이). 거리 = 평면 유클리드(반올림 없음), 이동 시간 = 거리 (timePerDistance 1). */
class VrptwSolverTest {

    private static final DistanceProvider EUCLID = new EuclideanDistanceProvider(false);
    private static final double INF = Double.POSITIVE_INFINITY;
    private static final Location DEPOT = new Location(0, 0);
    private static final Location END = new Location(100, 0);

    private static VrpProblem.Customer at(double x, double y, double ready, double due, double service) {
        return new VrpProblem.Customer(new Location(x, y), 1, ready, due, service);
    }

    private static VrpProblem open(List<VrpProblem.Customer> cs, List<VrpProblem.Vehicle> vs) {
        return VrpProblem.openToFixedEnd(cs, vs, END, EUCLID, 1.0);
    }

    @Test
    @DisplayName("시간표: 차고 출발 = shiftStart, 일찍 도착하면 open 까지 대기, 상차 시간 뒤 출발")
    void scheduleWithWaiting() {
        VrpProblem p = open(List.of(
                        at(10, 0, 30, 50, 5),   // A: 출발 15 → 도착 25 → 30 까지 5 대기
                        at(15, 0, 60, 80, 0)),  // B: 35 에 떠나 40 도착 → 60 까지 20 대기
                List.of(new VrpProblem.Vehicle(DEPOT, 10, 15, 200)));

        VrpProblem.Schedule s = p.schedule(0, List.of(0, 1));
        assertThat(s.departure()).isCloseTo(15, within(1e-9));
        assertThat(s.arrival()).containsExactly(25, 40);
        assertThat(s.serviceStart()).containsExactly(30, 60);
        assertThat(s.leave()).containsExactly(35, 60);
        assertThat(s.waiting()).isCloseTo(25, within(1e-9));
        assertThat(s.endArrival()).isCloseTo(60 + 85, within(1e-9));
        assertThat(s.feasible()).isTrue();
        assertThat(p.feasible(0, List.of(0, 1))).isTrue();
    }

    @Test
    @DisplayName("도착 > close 면 불가 (어디서 몇 분 늦는지), 처리시설 도착 > shiftEnd 면 불가")
    void lateAndShiftEnd() {
        VrpProblem p = open(List.of(at(50, 0, 0, 40, 0)), List.of(
                new VrpProblem.Vehicle(DEPOT, 10, 0, INF),
                new VrpProblem.Vehicle(DEPOT, 10, 0, 90)));
        VrpProblem.Schedule late = p.schedule(0, List.of(0));
        assertThat(late.late()).isZero();
        assertThat(late.lateBy()).isCloseTo(10, within(1e-9)); // 50 도착, 마감 40

        VrpProblem q = open(List.of(at(50, 0, 0, INF, 0)), List.of(
                new VrpProblem.Vehicle(DEPOT, 10, 0, 90),
                new VrpProblem.Vehicle(DEPOT, 10, 0, 100)));
        VrpProblem.Schedule shift = q.schedule(0, List.of(0));
        assertThat(shift.late()).isEqualTo(1);                  // stops.size() = 처리시설
        assertThat(shift.lateBy()).isCloseTo(10, within(1e-9)); // 100 도착, 근무 종료 90
        assertThat(q.feasible(0, List.of(0))).isFalse();
        assertThat(q.feasible(1, List.of(0))).isTrue();         // 경계값(=) 은 지킨 것

        // 근무 종료 90 인 차량 하나뿐이면 그 지점은 미배정
        VrpProblem only90 = open(List.of(at(50, 0, 0, INF, 0)), List.of(new VrpProblem.Vehicle(DEPOT, 10, 0, 90)));
        assertThat(VrpSolver.solve(only90).improved().unassigned()).containsExactly(0);
    }

    @Test
    @DisplayName("지역 탐색 뒤 미배정 다시 끼우기: 용량 · 시간창을 지키는 자리가 있으면 넣고, 없으면 미배정으로 남긴다")
    void reinsertUnassigned() {
        // 차량 0 에 c0 이 이미 있고 c1 은 넣을 수 있다 (용량 2). c2 는 마감 5 라 어느 자리도 못 지킨다 (차고에서 거리 50)
        VrpProblem p = open(List.of(at(20, 0, 0, INF, 0), at(40, 0, 0, INF, 0), at(50, 0, 0, 5, 0)),
                List.of(new VrpProblem.Vehicle(DEPOT, 2, 0, INF)));
        List<List<Integer>> routes = new ArrayList<>(List.of(new ArrayList<>(List.of(0))));
        double[] loads = {1};
        List<Integer> unassigned = new ArrayList<>(List.of(1, 2));

        assertThat(LocalSearch.reinsert(p, routes, loads, unassigned)).isTrue();
        assertThat(routes.get(0)).containsExactly(0, 1);
        assertThat(unassigned).containsExactly(2);
        assertThat(loads[0]).isEqualTo(2);
        assertThat(p.feasible(0, routes.get(0))).isTrue();
        // 더 넣을 게 없으면 false (지역 탐색을 다시 돌지 않는다)
        assertThat(LocalSearch.reinsert(p, routes, loads, unassigned)).isFalse();

        // improve 는 초기해의 미배정 중 들어갈 수 있는 것을 넣어 돌려준다
        VrpSolution initial = VrpSolution.of(p, List.of(List.of(0)), List.of(1, 2));
        VrpSolution improved = LocalSearch.improve(p, initial);
        assertThat(improved.unassigned()).containsExactly(2);
        assertThat(improved.routes().get(0)).containsExactlyInAnyOrder(0, 1);
    }

    @Test
    @DisplayName("2-opt: 거리는 줄지만 시간창을 어기는 뒤집기는 버린다")
    void twoOptRejectsViolation() {
        // [c0(60,0), c1(30,0)] → 뒤집으면 160 → 100 으로 짧아지지만, c1 상차 10 때문에 c0 도착 70 > 마감 65
        List<VrpProblem.Customer> cs = List.of(at(60, 0, 0, 65, 0), at(30, 0, 0, INF, 10));
        VrpProblem tw = open(cs, List.of(new VrpProblem.Vehicle(DEPOT, 10, 0, INF)));
        List<Integer> route = new ArrayList<>(List.of(0, 1));
        assertThat(LocalSearch.twoOpt(tw, 0, route)).isFalse();
        assertThat(route).containsExactly(0, 1);

        VrpProblem noTw = open(List.of(new VrpProblem.Customer(new Location(60, 0), 1), new VrpProblem.Customer(new Location(30, 0), 1)),
                List.of(new VrpProblem.Vehicle(DEPOT, 10)));
        List<Integer> free = new ArrayList<>(List.of(0, 1));
        assertThat(LocalSearch.twoOpt(noTw, 0, free)).isTrue();
        assertThat(free).containsExactly(1, 0);
    }

    /** 두 지점이 붙어 있어 한 차로 돌면 거리가 거의 절반이지만, 어느 순서로 돌아도 한쪽이 마감을 넘는다. */
    private static List<VrpProblem.Customer> incompatiblePair() {
        return List.of(at(50, 0, 0, 50, 5), at(50, 1, 0, 51, 5));
    }

    @Test
    @DisplayName("relocate: 거리는 줄지만 시간창을 어기는 이동은 버린다 · 넣을 자리가 없으면 cheapestFeasible = null")
    void relocateRejectsViolation() {
        VrpProblem p = open(incompatiblePair(), List.of(new VrpProblem.Vehicle(DEPOT, 10), new VrpProblem.Vehicle(DEPOT, 10)));
        List<List<Integer>> routes = new ArrayList<>(List.of(new ArrayList<>(List.of(0)), new ArrayList<>(List.of(1))));
        double[] loads = {1, 1};
        assertThat(LocalSearch.relocate(p, routes, loads)).isFalse();
        assertThat(routes.get(0)).containsExactly(0);
        assertThat(routes.get(1)).containsExactly(1);
        assertThat(Insertion.cheapestFeasible(p, 0, List.of(0), 1)).isNull();
        assertThat(Insertion.cheapest(p, 0, List.of(0), 1).delta()).isLessThan(Insertion.delta(p, 1, List.of(), 1, 0));
    }

    @Test
    @DisplayName("Savings 잇기: 시간창을 어기는 잇기는 하지 않는다 → 시간창 있으면 2대, 없으면 1대")
    void savingsRespectsWindows() {
        List<VrpProblem.Vehicle> fleet = List.of(new VrpProblem.Vehicle(DEPOT, 10), new VrpProblem.Vehicle(DEPOT, 10));
        VrpSolver.Result tw = VrpSolver.solve(open(incompatiblePair(), fleet));
        assertThat(tw.savingsOnly().usedVehicles()).isEqualTo(2);
        assertThat(tw.improved().usedVehicles()).isEqualTo(2);

        List<VrpProblem.Customer> plain = incompatiblePair().stream()
                .map(c -> new VrpProblem.Customer(c.location(), c.demand())).toList();
        assertThat(VrpSolver.solve(open(plain, fleet)).improved().usedVehicles()).isEqualTo(1);
    }

    @Test
    @DisplayName("시간창 때문에 거리상 좋은 순서 대신 마감이 이른 지점을 먼저 간다")
    void earlyDeadlineFirst() {
        // c0(80,0) 은 마감 85 → 먼저 가야 한다. 거리만 보면 c1(20,0) 먼저가 짧다(처리시설 100 방향, 100 vs 220)
        // 하지만 c1 상차 10 분 뒤 c0 에 가면 90 도착 > 85.
        List<VrpProblem.Customer> cs = List.of(at(80, 0, 0, 85, 0), at(20, 0, 0, INF, 10));
        VrpSolution s = VrpSolver.solve(open(cs, List.of(new VrpProblem.Vehicle(DEPOT, 10)))).improved();
        assertThat(s.routes().get(0)).containsExactly(0, 1);
        assertThat(s.unassigned()).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"C101", "C102", "R101", "R102", "RC101", "RC102"})
    @DisplayName("Solomon 최고 기록(BKS) 경로를 우리 거리(DIMACS 버림) · 시간 규칙으로 다시 재면 Cost 와 같고 시간창 · 용량을 모두 지킨다")
    void solomonBestKnownIsFeasibleUnderOurRules(String name) throws Exception {
        SolomonInstance x = SolomonInstance.load(name);
        VrpProblem p = x.toProblem(true);
        assertThat(p.customerCount()).isEqualTo(100);
        assertThat(x.bestRoutes()).hasSizeLessThanOrEqualTo(x.vehicles());
        double cost = 0;
        Set<Integer> seen = new HashSet<>();
        for (int v = 0; v < x.bestRoutes().size(); v++) {
            List<Integer> route = x.bestRoutes().get(v);
            cost += p.routeDistance(v, route);
            assertThat(p.schedule(v, route).feasible()).as("%s route %d", name, v + 1).isTrue();
            double load = 0;
            for (int c : route) load += p.demand(c);
            assertThat(load).isLessThanOrEqualTo(x.capacity());
            seen.addAll(route);
        }
        assertThat(seen).hasSize(100);
        assertThat(cost).isCloseTo(x.bestCost(), within(1e-6));
    }

    @ParameterizedTest(name = "seed {0}")
    @ValueSource(longs = {1, 2, 3, 4, 5, 6})
    @DisplayName("무작위 시간창: Savings · 지역 탐색 결과의 모든 경로가 시간창 · 근무 시간 · 용량을 지키고, 모든 지점이 한 번씩")
    void randomInstancesStayFeasible(long seed) {
        Random rnd = new Random(seed);
        List<VrpProblem.Customer> cs = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            double ready = rnd.nextInt(600);
            cs.add(new VrpProblem.Customer(new Location(rnd.nextInt(101), rnd.nextInt(101)), 1 + rnd.nextInt(20),
                    ready, ready + 60 + rnd.nextInt(240), 10));
        }
        List<VrpProblem.Vehicle> vs = new ArrayList<>();
        for (int v = 0; v < 8; v++) vs.add(new VrpProblem.Vehicle(new Location(rnd.nextInt(101), rnd.nextInt(101)), 120, 0, 900));
        VrpProblem p = open(cs, vs);
        VrpSolver.Result r = VrpSolver.solve(p);

        for (VrpSolution s : List.of(r.savingsOnly(), r.improved())) {
            Set<Integer> seen = new HashSet<>();
            for (int v = 0; v < p.vehicleCount(); v++) {
                List<Integer> route = s.routes().get(v);
                assertThat(p.schedule(v, route).feasible()).as("seed %d vehicle %d", seed, v).isTrue();
                assertThat(s.load(p, v)).isLessThanOrEqualTo(p.capacity(v) + 1e-9);
                for (int c : route) assertThat(seen.add(c)).isTrue();
            }
            for (int c : s.unassigned()) assertThat(seen.add(c)).isTrue();
            assertThat(seen).hasSize(p.customerCount());
        }
        assertThat(r.improved().totalDistance()).isLessThanOrEqualTo(r.savingsOnly().totalDistance() + 1e-9);
    }
}
