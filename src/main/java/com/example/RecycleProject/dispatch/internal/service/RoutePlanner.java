package com.example.RecycleProject.dispatch.internal.service;

import com.example.RecycleProject.dispatch.internal.algorithm.DistanceProvider;
import com.example.RecycleProject.dispatch.internal.algorithm.HaversineDistanceProvider;
import com.example.RecycleProject.dispatch.internal.algorithm.Insertion;
import com.example.RecycleProject.dispatch.internal.algorithm.Location;
import com.example.RecycleProject.dispatch.internal.algorithm.VrpProblem;
import com.example.RecycleProject.dispatch.internal.algorithm.VrpSolution;
import com.example.RecycleProject.dispatch.internal.algorithm.VrpSolver;
import com.example.RecycleProject.dispatch.internal.domain.StopTime;
import com.example.RecycleProject.dispatch.internal.domain.Vehicle;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 엔티티 ↔ 순수 알고리즘 사이 다리. 거리 · 시간 근사 (docs/w4-api-contract.md §0, §4e, §4f):
 * 거리 = 하버사인 × 도로계수 1.3 ({@link DistanceProvider} 뒤, D2 행렬로 바꿀 자리), 이동 시간 = 평균 30km/h.
 * 시간표: 차량 shiftStart 에 차고 출발 → 도착 &lt; open 이면 대기 → 상차 시간 → 다음 지점 … → 처리시설 (≤ shiftEnd).
 * 시각은 운행일 자정부터의 분으로 계산하고 응답 · 저장할 때 분 단위로 반올림한다.
 */
@Component
class RoutePlanner {

    static final double METERS_PER_MINUTE = 30_000.0 / 60; // 30km/h

    private final DistanceProvider distance = new HaversineDistanceProvider();

    /** 수거 지점 (인계서 하나): 시간창 · 상차 시간은 회사 기본값을 채운 실제 값 */
    record Stop(Long manifestId, Location location, double demandKg, LocalTime open, LocalTime close, int serviceMinutes) {
    }

    /**
     * 시간을 어긴 곳: index = 정지점 순서(0..), stops.size() 면 처리시설(차량 shiftEnd). lateMinutes = 늦은 분(올림).
     * manifestId 는 처리시설이면 null.
     */
    record Violation(int index, Long manifestId, LocalDateTime arrival, LocalTime limit, long lateMinutes) {
    }

    /** 경로 하나의 결과: seq 순 인계서 · 시간표, 차고 → … → 처리시설 거리(m, 반올림), 처리시설 도착, 어긴 곳(null = 없음) */
    record Route(Vehicle vehicle, List<Long> manifestIds, List<StopTime> times, long totalMeters,
                 LocalDateTime processorArrival, Violation violation) {

        long waitMinutes() {
            return times.stream().mapToLong(StopTime::waitMinutes).sum();
        }
    }

    /** *WithoutTw = 같은 입력을 시간창 없이 푼 결과 (timeWindows=false 요청이면 본 결과와 같다) */
    record AutoPlan(List<Route> routes, List<Long> unassigned, long totalMeters, long savingsOnlyMeters, long elapsedMs,
                    int vehicleCountWithoutTw, long totalMetersWithoutTw, int unassignedCountWithoutTw) {
    }

    /**
     * 자동 배차: Savings → 2-opt + relocate. timeWindows 면 시간창 · 근무 시간을 지키며 푼다.
     * 시간표는 둘 다 실제 시간창 규칙(대기 포함)으로 잰다 — false 로 짠 경로는 늦는 정지점이 있을 수 있다. 비어 있는 차량은 결과에 없다.
     */
    AutoPlan plan(List<Vehicle> fleet, Location processor, List<Stop> stops, LocalDate date, boolean timeWindows) {
        long t0 = System.nanoTime();
        VrpProblem problem = problem(fleet, processor, stops, timeWindows);
        VrpSolver.Result result = VrpSolver.solve(problem);
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;

        VrpSolution best = result.improved();
        List<Route> routes = new ArrayList<>();
        long total = 0;
        for (int v = 0; v < fleet.size(); v++) {
            List<Integer> order = best.routes().get(v);
            if (order.isEmpty()) continue;
            Route route = route(fleet.get(v), processor, order.stream().map(stops::get).toList(), date);
            routes.add(route);
            total += route.totalMeters();
        }
        long savingsOnly = 0;
        for (int v = 0; v < fleet.size(); v++) {
            savingsOnly += Math.round(problem.routeDistance(v, result.savingsOnly().routes().get(v)));
        }
        List<Long> unassigned = best.unassigned().stream().map(i -> stops.get(i).manifestId()).toList();

        VrpSolution plain = timeWindows ? VrpSolver.solve(problem(fleet, processor, stops, false)).improved() : best;
        long plainMeters = 0;
        for (int v = 0; v < fleet.size(); v++) plainMeters += Math.round(problem.routeDistance(v, plain.routes().get(v)));
        return new AutoPlan(routes, unassigned, total, savingsOnly, elapsedMs,
                (int) plain.usedVehicles(), plainMeters, plain.unassigned().size());
    }

    /** 주어진 순서 그대로 거리 · 시간표를 잰다. 시간을 어긴 곳이 있으면 violation 에 담는다(거절은 호출한 쪽이 정한다). */
    Route route(Vehicle vehicle, Location processor, List<Stop> stops, LocalDate date) {
        VrpProblem problem = problem(List.of(vehicle), processor, stops, true);
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < stops.size(); i++) order.add(i);
        VrpProblem.Schedule s = problem.schedule(0, order);

        LocalDateTime midnight = date.atStartOfDay();
        List<StopTime> times = new ArrayList<>(stops.size());
        for (int x = 0; x < stops.size(); x++) {
            LocalDateTime arrival = at(midnight, s.arrival()[x]);
            LocalDateTime start = at(midnight, s.serviceStart()[x]);
            times.add(new StopTime(arrival, start, at(midnight, s.leave()[x]),
                    (int) java.time.Duration.between(arrival, start).toMinutes()));
        }
        LocalDateTime processorArrival = stops.isEmpty() ? null : at(midnight, s.endArrival());
        Violation violation = null;
        if (!s.feasible()) {
            int k = s.late();
            boolean atProcessor = k == stops.size();
            violation = new Violation(k, atProcessor ? null : stops.get(k).manifestId(),
                    atProcessor ? processorArrival : times.get(k).arrival(),
                    atProcessor ? vehicle.getShiftEnd() : stops.get(k).close(),
                    Math.max(1, (long) Math.ceil(s.lateBy() - 1e-9)));
        }
        long meters = Math.round(problem.routeDistance(0, order));
        return new Route(vehicle, stops.stream().map(Stop::manifestId).toList(), times, meters, processorArrival, violation);
    }

    /**
     * current 순서에 added 를 넣을 때 시간창을 지키는 자리 중 거리 증가가 가장 적은 곳(0 = 맨 앞, size = 처리시설 바로 앞).
     * 지키는 자리가 없으면 -1.
     */
    int cheapestFeasibleIndex(Vehicle vehicle, Location processor, List<Stop> current, Stop added) {
        List<Stop> all = new ArrayList<>(current);
        all.add(added);
        VrpProblem problem = problem(List.of(vehicle), processor, all, true);
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < current.size(); i++) order.add(i);
        Insertion.Position pos = Insertion.cheapestFeasible(problem, 0, order, current.size());
        return (pos == null) ? -1 : pos.index();
    }

    /** 시각은 자정부터의 분. 용량은 수동 배정에서 서비스가 따로 보므로 route · cheapestFeasibleIndex 에서는 의미 없다. */
    private VrpProblem problem(List<Vehicle> fleet, Location processor, List<Stop> stops, boolean timeWindows) {
        List<VrpProblem.Customer> customers = stops.stream()
                .map(s -> timeWindows
                        ? new VrpProblem.Customer(s.location(), s.demandKg(), minutes(s.open()), minutes(s.close()), s.serviceMinutes())
                        : new VrpProblem.Customer(s.location(), s.demandKg()))
                .toList();
        List<VrpProblem.Vehicle> vehicles = fleet.stream()
                .map(v -> timeWindows
                        ? new VrpProblem.Vehicle(depot(v), v.getCapacityKg().doubleValue(), minutes(v.getShiftStart()), minutes(v.getShiftEnd()))
                        : new VrpProblem.Vehicle(depot(v), v.getCapacityKg().doubleValue()))
                .toList();
        return VrpProblem.openToFixedEnd(customers, vehicles, processor, distance, 1.0 / METERS_PER_MINUTE);
    }

    private static double minutes(LocalTime t) {
        return t.toSecondOfDay() / 60.0;
    }

    private static LocalDateTime at(LocalDateTime midnight, double minutes) {
        return midnight.plusMinutes(Math.round(minutes));
    }

    static Location depot(Vehicle v) {
        return new Location(v.getDepotLat(), v.getDepotLng());
    }
}
