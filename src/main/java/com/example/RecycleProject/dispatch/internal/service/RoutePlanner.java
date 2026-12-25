package com.example.RecycleProject.dispatch.internal.service;

import com.example.RecycleProject.dispatch.internal.algorithm.DistanceProvider;
import com.example.RecycleProject.dispatch.internal.algorithm.HaversineDistanceProvider;
import com.example.RecycleProject.dispatch.internal.algorithm.Insertion;
import com.example.RecycleProject.dispatch.internal.algorithm.Location;
import com.example.RecycleProject.dispatch.internal.algorithm.VrpProblem;
import com.example.RecycleProject.dispatch.internal.algorithm.VrpSolution;
import com.example.RecycleProject.dispatch.internal.algorithm.VrpSolver;
import com.example.RecycleProject.dispatch.internal.domain.Vehicle;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 엔티티 ↔ 순수 알고리즘 사이 다리. 거리 · 시간 근사 (docs/w4-api-contract.md §0):
 * 거리 = 하버사인 × 도로계수 1.3 ({@link DistanceProvider} 뒤, D2 행렬로 바꿀 자리), 시간 = 평균 30km/h.
 * eta = 운행일 09:00 차고 출발 + 누적 거리 / 30km/h, 분 단위 반올림. 상차 시간(service time)은 넣지 않는다(W4 2차 시간창에서).
 */
@Component
class RoutePlanner {

    static final LocalTime DEPARTURE = LocalTime.of(9, 0);
    static final double METERS_PER_MINUTE = 30_000.0 / 60; // 30km/h

    private final DistanceProvider distance = new HaversineDistanceProvider();

    /** 수거 지점 (인계서 하나) */
    record Stop(Long manifestId, Location location, double demandKg) {
    }

    /** 경로 하나의 결과: seq 순 인계서, 각 eta, 차고 → … → 처리시설 거리(m, 반올림) */
    record Route(Vehicle vehicle, List<Long> manifestIds, List<LocalDateTime> etas, long totalMeters) {
    }

    record AutoPlan(List<Route> routes, List<Long> unassigned, long totalMeters, long savingsOnlyMeters, long elapsedMs) {
    }

    /** 자동 배차: Savings → 2-opt + relocate. 비어 있는 차량은 결과에 없다. */
    AutoPlan plan(List<Vehicle> fleet, Location processor, List<Stop> stops, LocalDate date) {
        List<VrpProblem.Customer> customers = stops.stream()
                .map(s -> new VrpProblem.Customer(s.location(), s.demandKg())).toList();
        List<VrpProblem.Vehicle> vehicles = fleet.stream()
                .map(v -> new VrpProblem.Vehicle(depot(v), v.getCapacityKg().doubleValue())).toList();

        long t0 = System.nanoTime();
        VrpProblem problem = VrpProblem.openToFixedEnd(customers, vehicles, processor, distance);
        VrpSolver.Result result = VrpSolver.solve(problem);
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;

        VrpSolution best = result.improved();
        List<Route> routes = new ArrayList<>();
        long total = 0;
        for (int v = 0; v < fleet.size(); v++) {
            List<Integer> order = best.routes().get(v);
            if (order.isEmpty()) continue;
            List<Location> locations = order.stream().map(i -> stops.get(i).location()).toList();
            Route route = route(fleet.get(v), processor, order.stream().map(i -> stops.get(i).manifestId()).toList(), locations, date);
            routes.add(route);
            total += route.totalMeters();
        }
        long savingsOnly = 0;
        for (int v = 0; v < fleet.size(); v++) {
            savingsOnly += Math.round(problem.routeDistance(v, result.savingsOnly().routes().get(v)));
        }
        List<Long> unassigned = best.unassigned().stream().map(i -> stops.get(i).manifestId()).toList();
        return new AutoPlan(routes, unassigned, total, savingsOnly, elapsedMs);
    }

    /** 주어진 순서 그대로 거리 · eta 를 잰다. */
    Route route(Vehicle vehicle, Location processor, List<Long> manifestIds, List<Location> stops, LocalDate date) {
        LocalDateTime departure = date.atTime(DEPARTURE);
        List<LocalDateTime> etas = new ArrayList<>(stops.size());
        double cumulative = 0;
        Location prev = depot(vehicle);
        for (Location stop : stops) {
            cumulative += distance.meters(prev, stop);
            etas.add(departure.plusMinutes(Math.round(cumulative / METERS_PER_MINUTE)));
            prev = stop;
        }
        if (!stops.isEmpty()) cumulative += distance.meters(prev, processor); // 차고 복귀는 넣지 않는다
        return new Route(vehicle, manifestIds, etas, Math.round(cumulative));
    }

    /** current 순서에 added 를 넣을 때 거리 증가가 가장 적은 자리(0 = 맨 앞, size = 맨 뒤 = 처리시설 바로 앞). */
    int cheapestIndex(Vehicle vehicle, Location processor, List<Location> current, Location added) {
        List<VrpProblem.Customer> customers = new ArrayList<>();
        for (Location l : current) customers.add(new VrpProblem.Customer(l, 0));
        customers.add(new VrpProblem.Customer(added, 0));
        VrpProblem problem = VrpProblem.openToFixedEnd(customers,
                List.of(new VrpProblem.Vehicle(depot(vehicle), Double.MAX_VALUE)), processor, distance);
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < current.size(); i++) order.add(i);
        return Insertion.cheapest(problem, 0, order, current.size()).index();
    }

    static Location depot(Vehicle v) {
        return new Location(v.getDepotLat(), v.getDepotLng());
    }
}
