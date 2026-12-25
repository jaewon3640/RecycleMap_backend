package com.example.RecycleProject.dispatch.internal.algorithm;

import java.util.ArrayList;
import java.util.List;

/** 경로에 수거 지점 하나를 끼워 넣거나 뺄 때의 거리 변화 (출발지 · 끝 지점은 고정). */
public final class Insertion {

    private Insertion() {
    }

    /** 끼워 넣을 위치와 거리 증가분. index = stops 에서 들어갈 자리(0 = 맨 앞, size = 맨 뒤 = 끝 지점 바로 앞). */
    public record Position(int index, double delta) {
    }

    /** 거리 증가가 가장 적은 위치 (cheapest insertion). 같으면 앞쪽. */
    public static Position cheapest(VrpProblem p, int vehicle, List<Integer> stops, int customer) {
        int best = 0;
        double bestDelta = Double.POSITIVE_INFINITY;
        for (int k = 0; k <= stops.size(); k++) {
            double delta = delta(p, vehicle, stops, customer, k);
            if (delta < bestDelta - VrpSolver.EPS) {
                bestDelta = delta;
                best = k;
            }
        }
        return new Position(best, bestDelta);
    }

    /**
     * 시간창을 지키는 자리 중 거리 증가가 가장 적은 곳. 없으면 null. 시간창이 없는 문제면 {@link #cheapest} 와 같다.
     * 거리로 더 나은 자리일 때만 시간 검사(O(경로 길이))를 한다.
     */
    public static Position cheapestFeasible(VrpProblem p, int vehicle, List<Integer> stops, int customer) {
        if (!p.timeConstrained()) return cheapest(p, vehicle, stops, customer);
        int best = -1;
        double bestDelta = Double.POSITIVE_INFINITY;
        List<Integer> trial = new ArrayList<>(stops.size() + 1);
        for (int k = 0; k <= stops.size(); k++) {
            double delta = delta(p, vehicle, stops, customer, k);
            if (delta >= bestDelta - VrpSolver.EPS) continue;
            trial.clear();
            trial.addAll(stops);
            trial.add(k, customer);
            if (!p.feasible(vehicle, trial)) continue;
            bestDelta = delta;
            best = k;
        }
        return (best < 0) ? null : new Position(best, bestDelta);
    }

    /** stops 의 k 자리에 customer 를 넣을 때의 거리 증가. 빈 경로는 0 에서 출발 → customer → 끝 거리가 된다. */
    public static double delta(VrpProblem p, int vehicle, List<Integer> stops, int customer, int k) {
        int start = p.startNode(vehicle);
        int end = p.endNode(vehicle);
        if (stops.isEmpty()) return p.d(start, customer) + p.d(customer, end);
        int prev = (k == 0) ? start : stops.get(k - 1);
        int next = (k == stops.size()) ? end : stops.get(k);
        return p.d(prev, customer) + p.d(customer, next) - p.d(prev, next);
    }

    /** stops 의 k 번째를 뺄 때 줄어드는 거리. 마지막 하나를 빼면 경로 전체 거리가 줄어든다(빈 경로 = 0). */
    static double removalGain(VrpProblem p, int vehicle, List<Integer> stops, int k) {
        int start = p.startNode(vehicle);
        int end = p.endNode(vehicle);
        int c = stops.get(k);
        if (stops.size() == 1) return p.d(start, c) + p.d(c, end);
        int prev = (k == 0) ? start : stops.get(k - 1);
        int next = (k == stops.size() - 1) ? end : stops.get(k + 1);
        return p.d(prev, c) + p.d(c, next) - p.d(prev, next);
    }
}
