package com.example.RecycleProject;

import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.auth.internal.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 시드 데이터 (db/demo/R__zzzz_dispatch_seed.sql) 로 "시간창 없음 vs 시간창" 비교 (docs/w4-benchmark.md).
 * 자동 배차 API 를 그대로 부르고 stats 의 *WithoutTw (같은 입력을 시간창 없이 한 번 더 푼 값) 와 비교한다.
 * 날짜마다 앞 날짜의 배차를 지우고 짠다 (날짜 무관 인계서가 앞 날짜에 잡혀 있지 않게). ./gradlew benchmark 로만 돈다. 롤백된다. 결과 표: build/benchmark/w4-seed-tw-table.md
 */
@Tag("benchmark")
class SeedTimeWindowBenchmark extends BaseTest {

    private static final int RUNS = 5;

    @Autowired JdbcTemplate jdbc;
    @Autowired JwtTokenProvider jwt;
    @Autowired UserRepository userRepository;
    @Autowired EntityManager em;

    @Test
    @DisplayName("시드 2027-05-03 · 05-04: 차량 5대 · 처리시설 SYNTH-P-0001, 시간창 있음 / 없음의 차량 수 · 거리 · 미배정 · 대기")
    void seedCostOfTimeWindows() throws Exception {
        List<Long> vehicleIds = jdbc.queryForList(
                "SELECT vehicle_id FROM vehicle WHERE plate IN ('90가1001', '90가1002', '90가1003', '91나2001', '91나2002')", Long.class);
        long processor = jdbc.queryForObject("SELECT company_id FROM company WHERE biz_no = 'SYNTH-P-0001'", Long.class);
        User admin = userRepository.findByEmail("admin@recycle.com").orElseThrow();
        String token = jwt.createAccessToken(admin.getId(), admin.getRole(), admin.getCompanyId());

        List<String> rows = new ArrayList<>();
        for (String date : List.of("2027-05-03", "2027-05-04")) {
            Integer eligible = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM manifest WHERE processor_id = ? AND status = 'REQUESTED'
                      AND (pickup_date IS NULL OR pickup_date = ?)""", Integer.class, processor, date);
            String body = null;
            List<Long> elapsed = new ArrayList<>();
            for (int run = 0; run < RUNS; run++) { // 같은 날짜 · 차량이면 PLANNED 를 지우고 다시 짠다 (결정적이라 결과는 같고 시간만 다르다)
                body = mockMvc.perform(post("/api/dispatches/plan")
                                .header("Authorization", "Bearer " + token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"date\":\"" + date + "\",\"processorId\":" + processor + ",\"vehicleIds\":" + vehicleIds + "}"))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString();
                elapsed.add(num(body, "$.stats.elapsedMs"));
            }
            elapsed.sort(null);

            long meters = num(body, "$.stats.totalMeters");
            long metersNoTw = num(body, "$.stats.totalMetersWithoutTw");
            long vehicles = num(body, "$.stats.vehicleCount");
            long vehiclesNoTw = num(body, "$.stats.vehicleCountWithoutTw");
            long unassigned = num(body, "$.stats.unassignedCount");
            long unassignedNoTw = num(body, "$.stats.unassignedCountWithoutTw");
            long wait = num(body, "$.stats.waitMinutes");
            List<String> arrivals = JsonPath.read(body, "$.dispatches[*].processorArrival");
            String lastArrival = arrivals.stream().filter(a -> a != null).map(a -> a.substring(11, 16)).max(String::compareTo).orElse("-");
            assertThat(metersNoTw).isPositive();
            List<Number> unassignedIds = JsonPath.read(body, "$.unassigned");
            String unassignedMemos = unassignedIds.isEmpty() ? "-" : String.join(", ", unassignedIds.stream()
                    .map(id -> jdbc.queryForObject("SELECT REPLACE(memo, 'W4 시드 ', '') FROM manifest WHERE manifest_id = ?",
                            String.class, id.longValue()))
                    .toList());

            String row = String.format(Locale.ROOT, "| %s | %d | %d → %d (%+d) | %,d → %,d (%+.1f%%) | %d → %d (%s) | %d | %s | %d |",
                    date, eligible, vehiclesNoTw, vehicles, vehicles - vehiclesNoTw,
                    metersNoTw, meters, 100.0 * (meters - metersNoTw) / metersNoTw,
                    unassignedNoTw, unassigned, unassignedMemos, wait, lastArrival, elapsed.get(RUNS / 2));
            rows.add(row);
            System.out.println("[seed tw] " + row);
            clearPlans(date); // 다음 날짜는 날짜 무관(pickupDate null) 인계서가 다시 미배정인 상태에서 짠다
        }

        StringBuilder md = new StringBuilder();
        md.append("| 날짜 | 대상 건수 | 차량 수 (없음 → 있음) | 총거리 m (없음 → 있음) | 미배정 (없음 → 있음, 시간창일 때 미배정 인계서) | 총 대기 분 | 마지막 처리시설 도착 | stats.elapsedMs (중앙값 ")
                .append(RUNS).append("회, 시간창 풀기만) |\n");
        md.append("|---|---:|---|---|---|---:|---|---:|\n");
        rows.forEach(r -> md.append(r).append('\n'));
        Path out = Path.of("build", "benchmark", "w4-seed-tw-table.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, md.toString(), StandardCharsets.UTF_8);
        System.out.println(md);
    }

    private void clearPlans(String date) {
        em.flush();
        jdbc.update("DELETE rs FROM route_stop rs JOIN dispatch d ON d.dispatch_id = rs.dispatch_id WHERE d.dispatch_date = ?", date);
        jdbc.update("DELETE FROM dispatch WHERE dispatch_date = ?", date);
        em.clear();
    }

    private static long num(String json, String path) {
        return ((Number) JsonPath.read(json, path)).longValue();
    }
}
