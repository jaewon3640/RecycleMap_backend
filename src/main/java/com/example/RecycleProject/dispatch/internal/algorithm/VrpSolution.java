package com.example.RecycleProject.dispatch.internal.algorithm;

import java.util.ArrayList;
import java.util.List;

/**
 * 해. routes.get(v) = 차량 v 의 방문 순서(수거 지점 번호, 비어 있으면 운행 안 함).
 * unassigned = 용량이 모자라 어느 차량에도 싣지 못한 수거 지점.
 */
public record VrpSolution(List<List<Integer>> routes, List<Integer> unassigned, double totalDistance) {

    public VrpSolution {
        List<List<Integer>> copy = new ArrayList<>(routes.size());
        for (List<Integer> r : routes) copy.add(List.copyOf(r));
        routes = List.copyOf(copy);
        unassigned = List.copyOf(unassigned);
    }

    static VrpSolution of(VrpProblem p, List<List<Integer>> routes, List<Integer> unassigned) {
        double total = 0;
        for (int v = 0; v < routes.size(); v++) total += p.routeDistance(v, routes.get(v));
        return new VrpSolution(routes, unassigned, total);
    }

    public double load(VrpProblem p, int vehicle) {
        double sum = 0;
        for (int c : routes.get(vehicle)) sum += p.demand(c);
        return sum;
    }

    public long usedVehicles() {
        return routes.stream().filter(r -> !r.isEmpty()).count();
    }
}
