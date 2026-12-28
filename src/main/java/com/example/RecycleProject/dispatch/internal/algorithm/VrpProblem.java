package com.example.RecycleProject.dispatch.internal.algorithm;

import java.util.List;
import java.util.Objects;

/**
 * 용량 제약 배차 문제 (CVRP, 경로 끝 고정).
 * <ul>
 *   <li>각 경로 = 차량의 출발지(차고) → 수거 지점들 → 끝 지점.</li>
 *   <li>끝 지점: {@code end} 가 있으면 모든 경로가 거기서 끝난다(처리시설 하차, 차고 복귀 거리 없음).
 *       없으면 출발지로 돌아온다(고전 CVRP, CVRPLIB 벤치마크).</li>
 *   <li>한 경로의 수요 합 ≤ 그 차량 용량.</li>
 *   <li>시간창(선택, VRPTW): 수거 지점마다 [ready, due] 와 상차 시간 service, 차량마다 근무 [shiftStart, shiftEnd].
 *       도착 &gt; due 면 불가, 도착 &lt; ready 면 ready 까지 대기, 끝 지점 도착 &gt; shiftEnd 면 불가 ({@link #schedule}).
 *       이동 시간 = 거리 × timePerDistance. 시간창을 주지 않으면(기본값) 늘 지킬 수 있다 → 1차(CVRP)와 같다.</li>
 * </ul>
 * 노드 번호: 수거 지점 0..n-1, 차량 출발지 n..n+m-1, 끝 지점 n+m, 기준 출발지(Savings 용) n+m+1.
 * 거리는 만들 때 한 번 다 재서 행렬로 둔다.
 */
public final class VrpProblem {

    /** ready · due · service 는 시간 단위(실제 배차 = 자정부터 분, Solomon = 거리와 같은 단위). */
    public record Customer(Location location, double demand, double ready, double due, double service) {
        public Customer {
            Objects.requireNonNull(location);
            if (demand < 0) throw new IllegalArgumentException("demand must not be negative");
            if (service < 0) throw new IllegalArgumentException("service must not be negative");
            if (due < ready) throw new IllegalArgumentException("due must not be before ready");
        }

        /** 시간창 없음 */
        public Customer(Location location, double demand) {
            this(location, demand, 0, Double.POSITIVE_INFINITY, 0);
        }
    }

    public record Vehicle(Location start, double capacity, double shiftStart, double shiftEnd) {
        public Vehicle {
            Objects.requireNonNull(start);
            if (capacity < 0) throw new IllegalArgumentException("capacity must not be negative");
            if (shiftEnd < shiftStart) throw new IllegalArgumentException("shiftEnd must not be before shiftStart");
        }

        /** 근무 시간 제한 없음 */
        public Vehicle(Location start, double capacity) {
            this(start, capacity, 0, Double.POSITIVE_INFINITY);
        }
    }

    /**
     * 경로 하나의 시간표. 배열 k = stops 의 k 번째. late = 처음 어긴 곳(-1 없음, stops.size() = 끝 지점의 shiftEnd),
     * lateBy = 그곳에서 늦은 시간(도착 − due, 또는 끝 도착 − shiftEnd).
     */
    public record Schedule(double departure, double[] arrival, double[] serviceStart, double[] leave,
                           double endArrival, double waiting, int late, double lateBy) {
        public boolean feasible() {
            return late < 0;
        }
    }

    private final List<Customer> customers;
    private final List<Vehicle> vehicles;
    private final boolean fixedEnd;
    private final double[][] d;
    private final int n;
    private final int m;
    private final double timePerDistance;
    private final boolean timeConstrained;
    private final double referenceShiftStart;
    private final double referenceShiftEnd;

    private VrpProblem(List<Customer> customers, List<Vehicle> vehicles, Location end, DistanceProvider distance,
                       double timePerDistance) {
        this.customers = List.copyOf(customers);
        this.vehicles = List.copyOf(vehicles);
        this.fixedEnd = end != null;
        this.n = customers.size();
        this.m = vehicles.size();
        if (timePerDistance < 0) throw new IllegalArgumentException("timePerDistance must not be negative");
        this.timePerDistance = timePerDistance;
        boolean constrained = false;
        for (Customer c : customers) constrained |= c.due() != Double.POSITIVE_INFINITY;
        double shiftStart = Double.POSITIVE_INFINITY, shiftEnd = 0;
        for (Vehicle v : vehicles) {
            constrained |= v.shiftEnd() != Double.POSITIVE_INFINITY;
            shiftStart = Math.min(shiftStart, v.shiftStart());
            shiftEnd = Math.max(shiftEnd, v.shiftEnd());
        }
        this.timeConstrained = constrained;
        this.referenceShiftStart = (m == 0) ? 0 : shiftStart; // Savings 의 가상 차량: 가장 이른 출근 ~ 가장 늦은 퇴근
        this.referenceShiftEnd = (m == 0) ? Double.POSITIVE_INFINITY : shiftEnd;

        Location[] nodes = new Location[n + m + 2];
        for (int i = 0; i < n; i++) nodes[i] = customers.get(i).location();
        double latSum = 0, lngSum = 0;
        for (int v = 0; v < m; v++) {
            Location s = vehicles.get(v).start();
            nodes[n + v] = s;
            latSum += s.lat();
            lngSum += s.lng();
        }
        Location reference = (m == 0) ? (end != null ? end : new Location(0, 0)) : new Location(latSum / m, lngSum / m);
        nodes[n + m] = (end != null) ? end : reference; // 끝 지점이 없으면 쓰지 않는 칸
        nodes[n + m + 1] = reference;

        d = new double[nodes.length][nodes.length];
        for (int a = 0; a < nodes.length; a++) {
            for (int b = a + 1; b < nodes.length; b++) {
                double x = distance.meters(nodes[a], nodes[b]);
                d[a][b] = x;
                d[b][a] = x;
            }
        }
    }

    /** 경로가 처리시설 등 고정 지점 {@code end} 에서 끝나는 문제. */
    public static VrpProblem openToFixedEnd(List<Customer> customers, List<Vehicle> vehicles, Location end,
                                            DistanceProvider distance) {
        return openToFixedEnd(customers, vehicles, end, distance, 1.0);
    }

    /** timePerDistance = 거리 1 을 가는 데 드는 시간 (실제 배차: 1/500 분/m = 30km/h). */
    public static VrpProblem openToFixedEnd(List<Customer> customers, List<Vehicle> vehicles, Location end,
                                            DistanceProvider distance, double timePerDistance) {
        return new VrpProblem(customers, vehicles, Objects.requireNonNull(end), distance, timePerDistance);
    }

    /** 경로가 출발지로 돌아오는 고전 CVRP. */
    public static VrpProblem closedTours(List<Customer> customers, List<Vehicle> vehicles, DistanceProvider distance) {
        return closedTours(customers, vehicles, distance, 1.0);
    }

    /** 출발지로 돌아오는 VRPTW (Solomon: 이동 시간 = 거리, timePerDistance = 1). 차고 마감 = 차량 shiftEnd. */
    public static VrpProblem closedTours(List<Customer> customers, List<Vehicle> vehicles, DistanceProvider distance,
                                         double timePerDistance) {
        return new VrpProblem(customers, vehicles, null, distance, timePerDistance);
    }

    public int customerCount() {
        return n;
    }

    public int vehicleCount() {
        return m;
    }

    public double demand(int customer) {
        return customers.get(customer).demand();
    }

    public double capacity(int vehicle) {
        return vehicles.get(vehicle).capacity();
    }

    public Vehicle vehicle(int vehicle) {
        return vehicles.get(vehicle);
    }

    public int startNode(int vehicle) {
        return n + vehicle;
    }

    public int endNode(int vehicle) {
        return fixedEnd ? n + m : n + vehicle;
    }

    /** Savings 에서 쓰는 가상의 공통 출발지 (차량 출발지들의 중심). */
    int referenceStartNode() {
        return n + m + 1;
    }

    /** Savings 에서 쓰는 끝 지점: 고정 끝이 있으면 그것, 없으면 기준 출발지로 복귀. */
    int referenceEndNode() {
        return fixedEnd ? n + m : n + m + 1;
    }

    public double d(int a, int b) {
        return d[a][b];
    }

    public Customer customer(int customer) {
        return customers.get(customer);
    }

    /** 시간창 · 근무 시간이 하나라도 있으면 true. 없으면 시간 검사를 건너뛴다(1차와 같은 결과). */
    public boolean timeConstrained() {
        return timeConstrained;
    }

    /** a → b 이동 시간 */
    public double t(int a, int b) {
        return d[a][b] * timePerDistance;
    }

    /** 이 차량이 stops 순서로 돌 때 시간창 · 근무 시간을 지키는가. */
    public boolean feasible(int vehicle, List<Integer> stops) {
        if (!timeConstrained || stops.isEmpty()) return true;
        Vehicle v = vehicles.get(vehicle);
        return timeFeasible(startNode(vehicle), v.shiftStart(), v.shiftEnd(), stops, endNode(vehicle));
    }

    /** Savings 의 가상 차량(기준 출발지, 가장 이른 출근 ~ 가장 늦은 퇴근)으로 본 시간 검사. */
    boolean referenceFeasible(List<Integer> stops) {
        if (!timeConstrained || stops.isEmpty()) return true;
        return timeFeasible(referenceStartNode(), referenceShiftStart, referenceShiftEnd, stops, referenceEndNode());
    }

    private boolean timeFeasible(int start, double shiftStart, double shiftEnd, List<Integer> stops, int end) {
        double time = shiftStart;
        int prev = start;
        for (int c : stops) {
            Customer cu = customers.get(c);
            double arrival = time + t(prev, c);
            if (arrival > cu.due() + VrpSolver.EPS) return false;
            time = Math.max(arrival, cu.ready()) + cu.service();
            prev = c;
        }
        return time + t(prev, end) <= shiftEnd + VrpSolver.EPS;
    }

    /**
     * 시간표 계산. 차고 출발 = 차량 shiftStart (계약 §4f-3). 첫 지점이 아직 안 열렸으면 거기서 기다린다(대기 시간에 들어간다).
     * 어긴 곳이 있어도 끝까지 계산한다(수동 배정 409 메시지용).
     */
    public Schedule schedule(int vehicle, List<Integer> stops) {
        Vehicle v = vehicles.get(vehicle);
        int k = stops.size();
        double[] arrival = new double[k], start = new double[k], leave = new double[k];
        if (k == 0) return new Schedule(v.shiftStart(), arrival, start, leave, v.shiftStart(), 0, -1, 0);
        int s = startNode(vehicle);
        double departure = v.shiftStart();
        double time = departure, waiting = 0, lateBy = 0;
        int late = -1, prev = s;
        for (int x = 0; x < k; x++) {
            int c = stops.get(x);
            Customer cu = customers.get(c);
            arrival[x] = time + t(prev, c);
            if (late < 0 && arrival[x] > cu.due() + VrpSolver.EPS) {
                late = x;
                lateBy = arrival[x] - cu.due();
            }
            start[x] = Math.max(arrival[x], cu.ready());
            waiting += start[x] - arrival[x];
            leave[x] = start[x] + cu.service();
            time = leave[x];
            prev = c;
        }
        double endArrival = time + t(prev, endNode(vehicle));
        if (late < 0 && endArrival > v.shiftEnd() + VrpSolver.EPS) {
            late = k;
            lateBy = endArrival - v.shiftEnd();
        }
        return new Schedule(departure, arrival, start, leave, endArrival, waiting, late, lateBy);
    }

    /** 출발 → stops → 끝 의 거리. */
    public double routeDistance(int vehicle, List<Integer> stops) {
        return pathDistance(startNode(vehicle), stops, endNode(vehicle));
    }

    double pathDistance(int start, List<Integer> stops, int end) {
        if (stops.isEmpty()) return 0; // 쓰지 않는 차량은 움직이지 않는다
        double sum = d[start][stops.get(0)];
        for (int k = 1; k < stops.size(); k++) sum += d[stops.get(k - 1)][stops.get(k)];
        return sum + d[stops.get(stops.size() - 1)][end];
    }
}
