package com.example.RecycleProject.dispatch.internal.algorithm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 초기해: Clarke-Wright Savings (병렬 버전, 용량 제약).
 * <ol>
 *   <li>수거 지점마다 경로 하나(기준 출발지 S → i → 끝 E)로 시작한다.
 *       S = 차량 출발지들의 중심(차고가 하나면 그 차고), E = 처리시설(고정 끝) 또는 S(복귀형).</li>
 *   <li>절약값 s(i,j) = d(i,E) + d(S,j) − d(i,j) 가 큰 쌍부터, i · j 가 서로 다른 경로의 끝점이고
 *       합친 적재량 ≤ 가장 큰 차량 용량이면 두 경로를 잇는다. S ≠ E 면 경로 방향에 따라 거리가 달라지므로
 *       두 가지 잇는 방향의 실제 거리 변화를 계산해 줄어들 때만 잇는다.</li>
 *   <li>만든 경로를 실제 차량에 배정한다: 적재량이 큰 경로부터, 용량이 되는 남은 차량 중 실제 출발지 기준 거리가
 *       가장 짧은 차량 · 방향으로. 맞는 차량이 없으면 용량에 맞을 때까지 빼기 이득이 큰 지점부터 덜어 낸다.</li>
 *   <li>덜어 낸 지점은 수요가 큰 것부터 용량이 남는 차량의 가장 싼 위치에 끼워 넣고, 그래도 안 되면 미배정.</li>
 * </ol>
 * 시간창(VRPTW)이 있으면 모든 단계에 시간 검사가 붙는다: 잇기는 시간창을 지키는 방향만(기준 출발지 · 가장 넓은 근무 시간으로 검사),
 * 차량 배정은 그 차량의 실제 출발지 · 근무 시간으로 지키는 방향만, 못 지키면 지점을 덜어 내고, 덜어 낸 지점은 지키는 자리에만 넣는다.
 * 시간창이 없으면 검사가 늘 통과라 1차(CVRP)와 결과가 같다.
 */
final class SavingsConstruction {

    private SavingsConstruction() {
    }

    private record Saving(int i, int j, double value) {
    }

    /** Savings 단계에서의 경로 (기준 출발지 S · 끝 E 기준). */
    private static final class Chain {
        final List<Integer> stops = new ArrayList<>();
        double load;
        double inner; // 수거 지점 사이 거리 합 (방향과 무관)

        int first() {
            return stops.get(0);
        }

        int last() {
            return stops.get(stops.size() - 1);
        }

        /** 끝점 x 의 반대쪽 끝점 */
        int otherEnd(int x) {
            return (first() == x) ? last() : first();
        }

        boolean isEnd(int x) {
            return first() == x || last() == x;
        }
    }

    static VrpSolution build(VrpProblem p) {
        int n = p.customerCount();
        int m = p.vehicleCount();
        double qMax = 0;
        for (int v = 0; v < m; v++) qMax = Math.max(qMax, p.capacity(v));

        int s = p.referenceStartNode();
        int e = p.referenceEndNode();

        List<Integer> unassigned = new ArrayList<>();
        Chain[] chainOf = new Chain[n];
        for (int i = 0; i < n; i++) {
            if (p.demand(i) > qMax + VrpSolver.EPS) {
                unassigned.add(i); // 어느 차량에도 안 들어간다
                continue;
            }
            Chain c = new Chain();
            c.stops.add(i);
            c.load = p.demand(i);
            chainOf[i] = c;
        }

        List<Saving> savings = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (chainOf[i] == null) continue;
            for (int j = i + 1; j < n; j++) {
                if (chainOf[j] == null) continue;
                double sij = p.d(i, e) + p.d(s, j) - p.d(i, j);
                double sji = p.d(j, e) + p.d(s, i) - p.d(i, j);
                double best = Math.max(sij, sji);
                if (best > VrpSolver.EPS) savings.add(new Saving(i, j, best));
            }
        }
        savings.sort(Comparator.comparingDouble(Saving::value).reversed()
                .thenComparingInt(Saving::i).thenComparingInt(Saving::j));

        for (Saving sv : savings) {
            Chain a = chainOf[sv.i()];
            Chain b = chainOf[sv.j()];
            if (a == b || !a.isEnd(sv.i()) || !b.isEnd(sv.j()) || a.load + b.load > qMax + VrpSolver.EPS) continue;
            int i = sv.i(), j = sv.j();
            int oa = a.otherEnd(i), ob = b.otherEnd(j);
            double before = cost(p, s, e, a) + cost(p, s, e, b);
            double link = p.d(i, j);
            double aThenB = p.d(s, oa) + a.inner + link + b.inner + p.d(ob, e); // S → oa … i → j … ob → E
            double bThenA = p.d(s, ob) + b.inner + link + a.inner + p.d(oa, e); // S → ob … j → i … oa → E
            if (p.timeConstrained()) { // 시간창을 어기는 방향은 버린다
                if (aThenB < before - VrpSolver.EPS && !p.referenceFeasible(joined(a, i, b, j))) aThenB = Double.POSITIVE_INFINITY;
                if (bThenA < before - VrpSolver.EPS && !p.referenceFeasible(joined(b, j, a, i))) bThenA = Double.POSITIVE_INFINITY;
            }
            double after = Math.min(aThenB, bThenA);
            if (after >= before - VrpSolver.EPS) continue;

            Chain merged = new Chain();
            merged.stops.addAll(aThenB <= bThenA ? joined(a, i, b, j) : joined(b, j, a, i));
            merged.load = a.load + b.load;
            merged.inner = a.inner + b.inner + link;
            for (int c : merged.stops) chainOf[c] = merged;
        }

        List<Chain> chains = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Chain c = chainOf[i];
            if (c != null && c.first() == i) chains.add(c); // 경로마다 한 번만
        }
        return assignToVehicles(p, chains, unassigned);
    }

    /** first 경로를 endFirst 로 끝나게, second 경로를 startSecond 로 시작하게 놓고 잇는다. */
    private static List<Integer> joined(Chain first, int endFirst, Chain second, int startSecond) {
        List<Integer> list = new ArrayList<>(first.stops.size() + second.stops.size());
        list.addAll(oriented(first, endFirst, false));
        list.addAll(oriented(second, startSecond, true));
        return list;
    }

    /** endpoint 가 맨 앞(startsWith)이나 맨 뒤에 오도록 뒤집은 복사본. */
    private static List<Integer> oriented(Chain c, int endpoint, boolean startsWith) {
        List<Integer> list = new ArrayList<>(c.stops);
        boolean ok = startsWith ? list.get(0) == endpoint : list.get(list.size() - 1) == endpoint;
        if (!ok) Collections.reverse(list);
        return list;
    }

    private static double cost(VrpProblem p, int s, int e, Chain c) {
        return p.d(s, c.first()) + c.inner + p.d(c.last(), e);
    }

    private static VrpSolution assignToVehicles(VrpProblem p, List<Chain> chains, List<Integer> unassigned) {
        int m = p.vehicleCount();
        List<List<Integer>> routes = new ArrayList<>(m);
        for (int v = 0; v < m; v++) routes.add(new ArrayList<>());
        boolean[] used = new boolean[m];
        List<Integer> pool = new ArrayList<>();

        chains.sort(Comparator.comparingDouble((Chain c) -> c.load).reversed().thenComparingInt(Chain::first));
        for (Chain chain : chains) {
            List<Integer> stops = new ArrayList<>(chain.stops);
            double load = chain.load;
            double maxFree = 0;
            for (int v = 0; v < m; v++) if (!used[v]) maxFree = Math.max(maxFree, p.capacity(v));
            if (maxFree <= 0) {
                pool.addAll(stops);
                continue;
            }
            while (true) {
                while (load > maxFree + VrpSolver.EPS) load -= p.demand(removeWorst(p, stops, pool)); // 남은 차량에 안 맞으면 덜어 낸다
                if (stops.isEmpty()) break;
                Pick pick = bestVehicle(p, used, stops, load);
                if (pick == null) { // 용량은 되지만 어느 남은 차량으로도 시간창을 못 지킨다 → 하나 덜어 내고 다시
                    load -= p.demand(removeWorst(p, stops, pool));
                    continue;
                }
                used[pick.vehicle()] = true;
                routes.get(pick.vehicle()).addAll(pick.stops());
                break;
            }
        }

        // 덜어 낸 지점: 수요가 큰 것부터 가장 싼 자리에
        pool.sort(Comparator.comparingDouble((Integer c) -> p.demand(c)).reversed().thenComparingInt(c -> c));
        double[] loads = new double[m];
        for (int v = 0; v < m; v++) for (int c : routes.get(v)) loads[v] += p.demand(c);
        for (int c : pool) {
            int bestV = -1;
            Insertion.Position bestPos = null;
            for (int v = 0; v < m; v++) {
                if (loads[v] + p.demand(c) > p.capacity(v) + VrpSolver.EPS) continue;
                Insertion.Position pos = Insertion.cheapestFeasible(p, v, routes.get(v), c);
                if (pos == null) continue; // 이 차량에는 시간창을 지키며 넣을 자리가 없다
                if (bestPos == null || pos.delta() < bestPos.delta() - VrpSolver.EPS) {
                    bestPos = pos;
                    bestV = v;
                }
            }
            if (bestV < 0) {
                unassigned.add(c);
            } else {
                routes.get(bestV).add(bestPos.index(), c);
                loads[bestV] += p.demand(c);
            }
        }
        Collections.sort(unassigned);
        return VrpSolution.of(p, routes, unassigned);
    }

    private record Pick(int vehicle, List<Integer> stops) {
    }

    /**
     * 용량이 되고 시간창을 지키는 남은 차량 · 방향 중 실제 거리가 가장 짧은 것. 없으면 null.
     * 같은 거리면 용량이 작은 차량 (큰 차량은 뒤에 올 경로를 위해 남긴다).
     */
    private static Pick bestVehicle(VrpProblem p, boolean[] used, List<Integer> stops, double load) {
        List<Integer> reversed = new ArrayList<>(stops);
        Collections.reverse(reversed);
        int bestV = -1;
        List<Integer> bestOrder = null;
        double bestCost = Double.POSITIVE_INFINITY;
        for (int v = 0; v < p.vehicleCount(); v++) {
            if (used[v] || p.capacity(v) + VrpSolver.EPS < load) continue;
            double forward = p.feasible(v, stops) ? p.routeDistance(v, stops) : Double.POSITIVE_INFINITY;
            double backward = p.feasible(v, reversed) ? p.routeDistance(v, reversed) : Double.POSITIVE_INFINITY;
            double c = Math.min(forward, backward);
            if (c == Double.POSITIVE_INFINITY) continue;
            if (c < bestCost - VrpSolver.EPS
                    || (bestV >= 0 && Math.abs(c - bestCost) <= VrpSolver.EPS && p.capacity(v) < p.capacity(bestV))) {
                bestCost = c;
                bestV = v;
                bestOrder = (backward < forward - VrpSolver.EPS) ? reversed : stops;
            }
        }
        return (bestV < 0) ? null : new Pick(bestV, new ArrayList<>(bestOrder));
    }

    /** 빼기 이득(기준 출발지 · 끝 기준)이 가장 큰 지점을 덜어 pool 로 보낸다. 덜어 낸 지점을 돌려준다. */
    private static int removeWorst(VrpProblem p, List<Integer> stops, List<Integer> pool) {
        int worst = 0;
        double worstGain = Double.NEGATIVE_INFINITY;
        for (int k = 0; k < stops.size(); k++) {
            double gain = gainInPath(p, p.referenceStartNode(), p.referenceEndNode(), stops, k);
            if (gain > worstGain) {
                worstGain = gain;
                worst = k;
            }
        }
        int removed = stops.remove(worst);
        pool.add(removed);
        return removed;
    }

    private static double gainInPath(VrpProblem p, int start, int end, List<Integer> stops, int k) {
        int c = stops.get(k);
        int prev = (k == 0) ? start : stops.get(k - 1);
        int next = (k == stops.size() - 1) ? end : stops.get(k + 1);
        return p.d(prev, c) + p.d(c, next) - p.d(prev, next);
    }
}
