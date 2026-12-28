package com.example.RecycleProject.dispatch.internal.algorithm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 지역 탐색: 2-opt(경로 안) + relocate(경로 사이). 거리가 줄어드는 이동만 받아들이므로 결과는 입력보다 길어지지 않는다.
 * 출발지 · 끝 지점은 경로의 고정 양 끝이라 어떤 이동도 처리시설을 마지막에서 옮기지 못한다.
 * 지역 탐색이 끝나면 미배정 지점을 다시 끼워 본다(이동으로 시간 · 용량 여유가 생겼을 수 있다). 하나라도 들어가면 지역 탐색을 한 번 더 돈다.
 * 끼우면 거리는 늘지만 실은 건수가 먼저다(미배정이 줄 때만 거리가 늘 수 있다).
 * 시간창(VRPTW)이 있으면 거리가 줄어도 시간창 · 근무 시간을 어기는 이동은 버린다(입력이 지키면 결과도 지킨다).
 */
final class LocalSearch {

    private LocalSearch() {
    }

    static VrpSolution improve(VrpProblem p, VrpSolution initial) {
        int m = p.vehicleCount();
        List<List<Integer>> routes = new ArrayList<>(m);
        double[] loads = new double[m];
        for (int v = 0; v < m; v++) {
            routes.add(new ArrayList<>(initial.routes().get(v)));
            for (int c : routes.get(v)) loads[v] += p.demand(c);
        }

        List<Integer> unassigned = new ArrayList<>(initial.unassigned());
        do {
            boolean improved = true;
            while (improved) {
                improved = false;
                for (int v = 0; v < m; v++) improved |= twoOpt(p, v, routes.get(v));
                improved |= relocate(p, routes, loads);
            }
        } while (reinsert(p, routes, loads, unassigned));
        return VrpSolution.of(p, routes, unassigned);
    }

    /** 미배정 지점을 수요가 큰 것부터 용량 · 시간창을 지키는 가장 싼 자리에 넣는다. 하나라도 넣었으면 true. */
    static boolean reinsert(VrpProblem p, List<List<Integer>> routes, double[] loads, List<Integer> unassigned) {
        if (unassigned.isEmpty()) return false;
        List<Integer> order = new ArrayList<>(unassigned);
        order.sort((a, b) -> (p.demand(a) != p.demand(b)) ? Double.compare(p.demand(b), p.demand(a)) : Integer.compare(a, b));
        boolean any = false;
        for (int c : order) {
            int bestV = -1;
            Insertion.Position bestPos = null;
            for (int v = 0; v < p.vehicleCount(); v++) {
                if (loads[v] + p.demand(c) > p.capacity(v) + VrpSolver.EPS) continue;
                Insertion.Position pos = Insertion.cheapestFeasible(p, v, routes.get(v), c);
                if (pos != null && (bestPos == null || pos.delta() < bestPos.delta() - VrpSolver.EPS)) {
                    bestPos = pos;
                    bestV = v;
                }
            }
            if (bestV < 0) continue;
            routes.get(bestV).add(bestPos.index(), c);
            loads[bestV] += p.demand(c);
            unassigned.remove(Integer.valueOf(c));
            any = true;
        }
        return any;
    }

    /**
     * 경로 안 2-opt (first improvement, 더 나아지지 않을 때까지).
     * seq = [출발, c1 … ck, 끝] 에서 수거 지점 구간 [i..j] 를 뒤집는다. 양 끝은 고정.
     */
    static boolean twoOpt(VrpProblem p, int vehicle, List<Integer> stops) {
        int k = stops.size();
        if (k < 2) return false;
        int[] seq = new int[k + 2];
        seq[0] = p.startNode(vehicle);
        for (int x = 0; x < k; x++) seq[x + 1] = stops.get(x);
        seq[k + 1] = p.endNode(vehicle);

        boolean any = false;
        boolean improved = true;
        while (improved) {
            improved = false;
            for (int i = 1; i < k; i++) {
                for (int j = i + 1; j <= k; j++) {
                    double delta = p.d(seq[i - 1], seq[j]) + p.d(seq[i], seq[j + 1])
                            - p.d(seq[i - 1], seq[i]) - p.d(seq[j], seq[j + 1]);
                    if (delta < -VrpSolver.EPS) {
                        reverse(seq, i, j);
                        if (p.timeConstrained() && !p.feasible(vehicle, inner(seq))) {
                            reverse(seq, i, j); // 시간창을 어기면 되돌린다
                            continue;
                        }
                        improved = true;
                        any = true;
                    }
                }
            }
        }
        if (any) {
            for (int x = 0; x < k; x++) stops.set(x, seq[x + 1]);
        }
        return any;
    }

    /**
     * 경로 사이 relocate: 수거 지점 하나를 다른 차량 경로의 가장 싼 자리로 옮긴다(용량이 남을 때만).
     * 지점마다 가장 좋은 이동을 찾아 거리가 줄면 바로 적용한다.
     * 비어 있는 차량은 출발지 · 용량이 같으면 하나만 본다(벤치마크처럼 같은 차량이 많을 때 계산량을 줄인다).
     */
    static boolean relocate(VrpProblem p, List<List<Integer>> routes, double[] loads) {
        int m = routes.size();
        boolean any = false;
        List<Integer> order = new ArrayList<>();
        for (List<Integer> r : routes) order.addAll(r);
        Collections.sort(order);

        for (int c : order) {
            int from = -1, pos = -1;
            for (int v = 0; v < m && from < 0; v++) {
                int idx = routes.get(v).indexOf(c);
                if (idx >= 0) {
                    from = v;
                    pos = idx;
                }
            }
            if (p.timeConstrained()) { // 빼고 남은 경로도 시간창을 지켜야 한다 (삼각 부등식이면 늘 지키지만 확인한다)
                List<Integer> rest = new ArrayList<>(routes.get(from));
                rest.remove(pos);
                if (!p.feasible(from, rest)) continue;
            }
            double gain = Insertion.removalGain(p, from, routes.get(from), pos);
            double demand = p.demand(c);

            int bestTo = -1, bestIdx = -1;
            double bestDelta = -VrpSolver.EPS;
            Set<EmptyKey> seenEmpty = new HashSet<>();
            for (int v = 0; v < m; v++) {
                if (v == from || loads[v] + demand > p.capacity(v) + VrpSolver.EPS) continue;
                List<Integer> target = routes.get(v);
                if (target.isEmpty() && !seenEmpty.add(new EmptyKey(p.vehicle(v).start(), p.capacity(v)))) {
                    continue;
                }
                Insertion.Position ins = Insertion.cheapestFeasible(p, v, target, c);
                if (ins == null) continue; // 시간창을 지키며 넣을 자리가 없다
                double delta = ins.delta() - gain;
                if (delta < bestDelta) {
                    bestDelta = delta;
                    bestTo = v;
                    bestIdx = ins.index();
                }
            }
            if (bestTo >= 0) {
                routes.get(from).remove(pos);
                routes.get(bestTo).add(bestIdx, c);
                loads[from] -= demand;
                loads[bestTo] += demand;
                any = true;
            }
        }
        return any;
    }

    private record EmptyKey(Location start, double capacity) {
    }

    /** seq = [출발, c1 … ck, 끝] 의 수거 지점만 */
    private static List<Integer> inner(int[] seq) {
        List<Integer> stops = new ArrayList<>(seq.length - 2);
        for (int x = 1; x < seq.length - 1; x++) stops.add(seq[x]);
        return stops;
    }

    private static void reverse(int[] a, int i, int j) {
        while (i < j) {
            int t = a[i];
            a[i++] = a[j];
            a[j--] = t;
        }
    }
}
