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
 * </ul>
 * 노드 번호: 수거 지점 0..n-1, 차량 출발지 n..n+m-1, 끝 지점 n+m, 기준 출발지(Savings 용) n+m+1.
 * 거리는 만들 때 한 번 다 재서 행렬로 둔다.
 */
public final class VrpProblem {

    public record Customer(Location location, double demand) {
        public Customer {
            Objects.requireNonNull(location);
            if (demand < 0) throw new IllegalArgumentException("demand must not be negative");
        }
    }

    public record Vehicle(Location start, double capacity) {
        public Vehicle {
            Objects.requireNonNull(start);
            if (capacity < 0) throw new IllegalArgumentException("capacity must not be negative");
        }
    }

    private final List<Customer> customers;
    private final List<Vehicle> vehicles;
    private final boolean fixedEnd;
    private final double[][] d;
    private final int n;
    private final int m;

    private VrpProblem(List<Customer> customers, List<Vehicle> vehicles, Location end, DistanceProvider distance) {
        this.customers = List.copyOf(customers);
        this.vehicles = List.copyOf(vehicles);
        this.fixedEnd = end != null;
        this.n = customers.size();
        this.m = vehicles.size();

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
        return new VrpProblem(customers, vehicles, Objects.requireNonNull(end), distance);
    }

    /** 경로가 출발지로 돌아오는 고전 CVRP. */
    public static VrpProblem closedTours(List<Customer> customers, List<Vehicle> vehicles, DistanceProvider distance) {
        return new VrpProblem(customers, vehicles, null, distance);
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
