package com.example.RecycleProject.dispatch.internal.algorithm;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Solomon VRPTW (PyVRP 의 VRPLIB 형식 사본) .vrp / .sol 읽기. 노드 1 = 차고, 2..101 = 고객 100명.
 * TIME_WINDOW_SECTION = [ready, due], SERVICE_TIME = 고객 상차 시간(차고 0), 차고 시간창 = 운행 가능 시간(차량 근무 시간).
 * 거리 · 이동 시간: DIMACS 규칙 — 유클리드 거리를 소수 첫째 자리에서 버림(이동 시간 = 거리). .sol 의 Cost 도 이 규칙의 최고 기록(BKS).
 */
record SolomonInstance(String name, int vehicles, double capacity, double service, Location depot, double horizon,
                       List<Location> customers, List<Double> demands, List<double[]> windows,
                       List<List<Integer>> bestRoutes, double bestCost) {

    static final Path DIR = Path.of("data-pipeline", "benchmarks", "solomon");

    /** DIMACS: 소수 첫째 자리 버림 */
    static final DistanceProvider DIMACS = (a, b) -> {
        double dx = a.lat() - b.lat(), dy = a.lng() - b.lng();
        return Math.floor(Math.sqrt(dx * dx + dy * dy) * 10) / 10;
    };

    static SolomonInstance load(String name) throws IOException {
        int dimension = 0, vehicles = 0;
        double capacity = 0, service = 0;
        List<Location> coords = new ArrayList<>();
        List<Double> demand = new ArrayList<>();
        List<double[]> windows = new ArrayList<>();
        String section = "";
        for (String raw : Files.readAllLines(DIR.resolve(name + ".vrp"), StandardCharsets.UTF_8)) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("DIMENSION")) dimension = Integer.parseInt(value(line));
            else if (line.startsWith("VEHICLES")) vehicles = Integer.parseInt(value(line));
            else if (line.startsWith("CAPACITY")) capacity = Double.parseDouble(value(line));
            else if (line.startsWith("SERVICE_TIME")) service = Double.parseDouble(value(line));
            else if (line.startsWith("NODE_COORD_SECTION")) section = "coord";
            else if (line.startsWith("DEMAND_SECTION")) section = "demand";
            else if (line.startsWith("TIME_WINDOW_SECTION")) section = "window";
            else if (line.startsWith("DEPOT_SECTION")) section = "depot";
            else if (line.startsWith("EOF")) break;
            else if (line.contains(":")) continue; // 그 밖의 머리말
            else {
                String[] t = line.split("\\s+");
                switch (section) {
                    case "coord" -> coords.add(new Location(Double.parseDouble(t[1]), Double.parseDouble(t[2])));
                    case "demand" -> demand.add(Double.parseDouble(t[1]));
                    case "window" -> windows.add(new double[]{Double.parseDouble(t[1]), Double.parseDouble(t[2])});
                    default -> { }
                }
            }
        }
        if (coords.size() != dimension || demand.size() != dimension || windows.size() != dimension) {
            throw new IOException(name + ": DIMENSION 과 좌표 · 수요 · 시간창 개수가 다릅니다");
        }

        List<List<Integer>> routes = new ArrayList<>();
        double cost = Double.NaN;
        for (String raw : Files.readAllLines(DIR.resolve(name + ".sol"), StandardCharsets.UTF_8)) {
            String line = raw.trim();
            if (line.startsWith("Route")) {
                List<Integer> r = new ArrayList<>();
                for (String t : line.substring(line.indexOf(':') + 1).trim().split("\\s+")) {
                    if (!t.isEmpty()) r.add(Integer.parseInt(t) - 1); // 고객 번호 1..100 → 0..99
                }
                routes.add(r);
            } else if (line.startsWith("Cost")) {
                cost = Double.parseDouble(line.substring(4).trim());
            }
        }
        return new SolomonInstance(name, vehicles, capacity, service, coords.get(0), windows.get(0)[1],
                coords.subList(1, dimension), demand.subList(1, dimension), windows.subList(1, dimension), routes, cost);
    }

    /** 차량 = 인스턴스의 대수(25대, 같은 용량), 차고 출발 · 복귀, 근무 = 차고 시간창 [0, horizon]. */
    VrpProblem toProblem(boolean timeWindows) {
        List<VrpProblem.Customer> cs = new ArrayList<>();
        for (int i = 0; i < customers.size(); i++) {
            cs.add(timeWindows
                    ? new VrpProblem.Customer(customers.get(i), demands.get(i), windows.get(i)[0], windows.get(i)[1], service)
                    : new VrpProblem.Customer(customers.get(i), demands.get(i)));
        }
        List<VrpProblem.Vehicle> vs = new ArrayList<>();
        for (int i = 0; i < vehicles; i++) {
            vs.add(timeWindows ? new VrpProblem.Vehicle(depot, capacity, 0, horizon) : new VrpProblem.Vehicle(depot, capacity));
        }
        return VrpProblem.closedTours(cs, vs, DIMACS, 1.0);
    }

    private static String value(String line) {
        return line.substring(line.indexOf(':') + 1).trim();
    }
}
