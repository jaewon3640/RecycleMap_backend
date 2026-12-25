package com.example.RecycleProject;

import com.jayway.jsonpath.JsonPath;
import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.auth.internal.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** V3__dispatch 와 로컬·테스트 시드(db/demo/R__zzzz_dispatch_seed.sql) 확인 (docs/w4-api-contract.md §5). 롤백된다. */
class DispatchSeedTest extends BaseTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired JwtTokenProvider jwt;
    @Autowired UserRepository userRepository;

    @Test
    @DisplayName("V3 가 성공 상태로 이력에 남고, distance_matrix 는 아직 없다(D2 이후)")
    void v3Applied() {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '3' AND success = 1", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'distance_matrix'",
                Integer.class)).isZero();
    }

    @Test
    @DisplayName("차량: 운반 회사마다 2~3대, 용량 3,000~8,000kg, 차고 = 운반 회사 위치")
    void vehicles() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT c.biz_no, COUNT(*) AS n, MIN(v.capacity_kg) AS min_kg, MAX(v.capacity_kg) AS max_kg,
                       SUM(v.depot_lat = c.lat AND v.depot_lng = c.lng) AS at_depot
                FROM vehicle v JOIN company c ON c.company_id = v.transporter_id
                WHERE v.plate IN ('90가1001', '90가1002', '90가1003', '91나2001', '91나2002')
                GROUP BY c.biz_no ORDER BY c.biz_no""");
        assertThat(rows).extracting(r -> r.get("biz_no") + "=" + r.get("n")).containsExactly("SYNTH-T-0001=3", "SYNTH-T-0002=2");
        for (Map<String, Object> r : rows) {
            assertThat(((Number) r.get("min_kg")).doubleValue()).isGreaterThanOrEqualTo(3000.0);
            assertThat(((Number) r.get("max_kg")).doubleValue()).isLessThanOrEqualTo(8000.0);
            assertThat(((Number) r.get("at_depot")).longValue()).isEqualTo(((Number) r.get("n")).longValue());
        }
    }

    @Test
    @DisplayName("배출 회사: 서울 안(좌표) 15곳 이상, REQUESTED 시드 인계서 20건 이상 · 생성 이력 1건씩")
    void emittersAndManifests() {
        Integer emitters = jdbc.queryForObject("""
                SELECT COUNT(*) FROM company WHERE role = 'EMITTER' AND source = 'SYNTH'
                  AND (biz_no LIKE 'SYNTH-E-%' OR biz_no LIKE 'W4-E-%')
                  AND lat BETWEEN 37.42 AND 37.70 AND lng BETWEEN 126.76 AND 127.19""", Integer.class);
        assertThat(emitters).isGreaterThanOrEqualTo(15);

        Integer seeded = jdbc.queryForObject("SELECT COUNT(*) FROM manifest WHERE memo LIKE 'W4 시드 #%' AND status = 'REQUESTED'", Integer.class);
        assertThat(seeded).isGreaterThanOrEqualTo(20);
        Integer withoutHistory = jdbc.queryForObject("""
                SELECT COUNT(*) FROM manifest m WHERE m.memo LIKE 'W4 시드 #%'
                  AND (SELECT COUNT(*) FROM manifest_history h WHERE h.manifest_id = m.manifest_id) = 0""", Integer.class);
        assertThat(withoutHistory).isZero();
    }

    @Test
    @DisplayName("시드로 자동 배차 (2027-05-03): 수거일이 다른 날인 2건은 대상이 아니고, 나머지 16건은 시간창을 지키며 모두 실린다")
    void planOnSeed() throws Exception {
        List<Long> vehicleIds = jdbc.queryForList(
                "SELECT vehicle_id FROM vehicle WHERE plate IN ('90가1001', '90가1002', '90가1003', '91나2001', '91나2002')", Long.class);
        long processor = jdbc.queryForObject("SELECT company_id FROM company WHERE biz_no = 'SYNTH-P-0001'", Long.class);
        List<Long> seeded = jdbc.queryForList("""
                SELECT m.manifest_id FROM manifest m JOIN company p ON p.company_id = m.processor_id
                WHERE m.memo LIKE 'W4 시드 #%' AND p.biz_no = 'SYNTH-P-0001'""", Long.class);
        assertThat(seeded).hasSize(18);
        List<Long> otherDay = jdbc.queryForList("""
                SELECT m.manifest_id FROM manifest m JOIN company p ON p.company_id = m.processor_id
                WHERE m.memo LIKE 'W4 시드 #%' AND p.biz_no = 'SYNTH-P-0001' AND m.pickup_date = '2027-05-04'""", Long.class);
        assertThat(otherDay).hasSize(2);
        List<Long> eligible = seeded.stream().filter(id -> !otherDay.contains(id)).toList();

        User admin = userRepository.findByEmail("admin@recycle.com").orElseThrow();
        String body = mockMvc.perform(post("/api/dispatches/plan")
                        .header("Authorization", "Bearer " + jwt.createAccessToken(admin.getId(), admin.getRole(), admin.getCompanyId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2027-05-03\",\"processorId\":" + processor + ",\"vehicleIds\":" + vehicleIds + "}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Long> planned = JsonPath.<List<Number>>read(body, "$.dispatches[*].stops[*].manifestId").stream().map(Number::longValue).toList();
        List<Long> unassigned = JsonPath.<List<Number>>read(body, "$.unassigned").stream().map(Number::longValue).toList();
        assertThat(planned).containsAll(eligible).doesNotContainAnyElementsOf(otherDay);
        assertThat(unassigned).doesNotContainAnyElementsOf(seeded);

        // 모든 정지점: 도착 ≤ 마감, 상차 시작 = max(도착, 시작) = eta, 처리시설 도착 ≤ 차량 근무 종료
        List<Map<String, Object>> stops = JsonPath.read(body, "$.dispatches[*].stops[*]");
        for (Map<String, Object> stop : stops) {
            String arrival = ((String) stop.get("arrival")).substring(11, 16);
            @SuppressWarnings("unchecked") Map<String, String> window = (Map<String, String>) stop.get("window");
            assertThat(arrival).as("stop %s", stop.get("manifestId")).isLessThanOrEqualTo(window.get("close"));
            assertThat(((String) stop.get("serviceStart")).substring(11, 16)).isGreaterThanOrEqualTo(window.get("open"));
            assertThat(stop.get("eta")).isEqualTo(stop.get("serviceStart"));
        }
        List<Map<String, Object>> dispatches = JsonPath.read(body, "$.dispatches[*]");
        for (Map<String, Object> d : dispatches) {
            String plate = JsonPath.read(d, "$.vehicle.plate");
            String shiftEnd = jdbc.queryForObject("SELECT DATE_FORMAT(shift_end, '%H:%i') FROM vehicle WHERE plate = ?", String.class, plate);
            assertThat(((String) d.get("processorArrival")).substring(11, 16)).as(plate).isLessThanOrEqualTo(shiftEnd);
        }
        System.out.println("[seed plan] stats=" + JsonPath.read(body, "$.stats"));
    }

    @Test
    @DisplayName("시드는 db/demo 에만 있다: 운영(prod) Flyway 경로는 db/migration 뿐이고, V3 에는 INSERT 가 없다")
    void seedIsNotInProd() throws Exception {
        var prod = new YamlPropertySourceLoader().load("prod", new ClassPathResource("application-prod.yaml")).get(0);
        assertThat(String.valueOf(prod.getProperty("spring.flyway.locations"))).isEqualTo("classpath:db/migration");
        assertThat(new ClassPathResource("db/demo/R__zzzz_dispatch_seed.sql").exists()).isTrue();
        assertThat(new ClassPathResource("db/migration/R__zzzz_dispatch_seed.sql").exists()).isFalse();
        String v3 = new String(new ClassPathResource("db/migration/V3__dispatch.sql").getInputStream().readAllBytes());
        assertThat(v3).doesNotContainIgnoringCase("INSERT INTO").doesNotContainIgnoringCase("distance_matrix (");
        String v4 = new String(new ClassPathResource("db/migration/V4__time_windows.sql").getInputStream().readAllBytes());
        assertThat(v4).doesNotContainIgnoringCase("INSERT INTO"); // 시드 시간창은 db/demo 에만
    }
}
