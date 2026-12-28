package com.example.RecycleProject.dispatch.internal.algorithm;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * CVRPLIB(TSPLIB 형식) .vrp / .sol 읽기. 노드 1 = 차고(DEPOT_SECTION 이 1 인 X 세트 기준), 나머지가 고객.
 * .sol 의 Route 번호는 고객 번호(1..n-1, 차고 제외) 이고 "Cost" 가 최적(최고 기록) 값이다.
 */
record CvrplibInstance(String name, double capacity, Location depot, List<Location> customers, List<Double> demands,
                       List<List<Integer>> optimalRoutes, double optimalCost) {

    static final Path DIR = Path.of("data-pipeline", "benchmarks", "cvrplib");

    static CvrplibInstance load(String name) throws IOException {
        List<String> vrp = Files.readAllLines(DIR.resolve(name + ".vrp"), StandardCharsets.UTF_8);
        int dimension = 0;
        double capacity = 0;
        List<Location> coords = new ArrayList<>();
        List<Double> demand = new ArrayList<>();
        String section = "";
        for (String raw : vrp) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("DIMENSION")) dimension = Integer.parseInt(value(line));
            else if (line.startsWith("CAPACITY")) capacity = Double.parseDouble(value(line));
            else if (line.startsWith("NODE_COORD_SECTION")) section = "coord";
            else if (line.startsWith("DEMAND_SECTION")) section = "demand";
            else if (line.startsWith("DEPOT_SECTION")) section = "depot";
            else if (line.startsWith("EOF")) break;
            else if (section.equals("coord")) {
                String[] t = line.split("\\s+");
                coords.add(new Location(Double.parseDouble(t[1]), Double.parseDouble(t[2])));
            } else if (section.equals("demand")) {
                demand.add(Double.parseDouble(line.split("\\s+")[1]));
            }
        }
        if (coords.size() != dimension || demand.size() != dimension) {
            throw new IOException(name + ": DIMENSION 과 좌표 · 수요 개수가 다릅니다");
        }

        List<List<Integer>> routes = new ArrayList<>();
        double cost = Double.NaN;
        for (String raw : Files.readAllLines(DIR.resolve(name + ".sol"), StandardCharsets.UTF_8)) {
            String line = raw.trim();
            if (line.startsWith("Route")) {
                List<Integer> r = new ArrayList<>();
                for (String t : line.substring(line.indexOf(':') + 1).trim().split("\\s+")) {
                    if (!t.isEmpty()) r.add(Integer.parseInt(t) - 1); // 고객 번호 1.. → 0..
                }
                routes.add(r);
            } else if (line.startsWith("Cost")) {
                cost = Double.parseDouble(line.substring(4).trim());
            }
        }
        return new CvrplibInstance(name, capacity, coords.get(0), coords.subList(1, dimension),
                demand.subList(1, dimension), routes, cost);
    }

    /** 고전 CVRP: 차량 = 고객 수만큼(대수 제한 없음), 모두 차고 출발 · 복귀, 거리 = 반올림 유클리드. */
    VrpProblem toProblem() {
        List<VrpProblem.Customer> cs = new ArrayList<>();
        for (int i = 0; i < customers.size(); i++) cs.add(new VrpProblem.Customer(customers.get(i), demands.get(i)));
        List<VrpProblem.Vehicle> vs = new ArrayList<>();
        for (int i = 0; i < customers.size(); i++) vs.add(new VrpProblem.Vehicle(depot, capacity));
        return VrpProblem.closedTours(cs, vs, new EuclideanDistanceProvider(true));
    }

    private static String value(String line) {
        return line.substring(line.indexOf(':') + 1).trim();
    }
}
