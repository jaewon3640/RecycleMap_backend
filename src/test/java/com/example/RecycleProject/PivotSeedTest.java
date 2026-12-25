package com.example.RecycleProject;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** V2__pivot_core 와 로컬·테스트 시드(db/demo/R__zzz_pivot_seed.sql) 확인 (계약 §6). */
@SpringBootTest
@Transactional
class PivotSeedTest {

    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("V2 마이그레이션이 성공 상태로 이력에 남는다")
    void v2Applied() {
        Integer v2 = jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '2' AND success = 1", Integer.class);
        assertThat(v2).isEqualTo(1);
    }

    @Test
    @DisplayName("SYNTH 사업장: 배출 · 운반 · 처리 각 2곳")
    void companies() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT role, COUNT(*) AS n FROM company WHERE biz_no LIKE 'SYNTH-%' AND source = 'SYNTH' GROUP BY role ORDER BY role");
        assertThat(rows).extracting(r -> r.get("role") + "=" + r.get("n"))
                .containsExactly("EMITTER=2", "PROCESSOR=2", "TRANSPORTER=2");
    }

    @Test
    @DisplayName("계정: 역할별 1개(회사 소속) + 관리자 1개(회사 없음)")
    void accounts() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT u.email, u.role, c.role AS company_role FROM `user` u LEFT JOIN company c ON c.company_id = u.company_id
                WHERE u.email IN ('emitter@recycle.com', 'transporter@recycle.com', 'processor@recycle.com', 'admin@recycle.com')
                ORDER BY u.email""");
        assertThat(rows).extracting(r -> r.get("email") + ":" + r.get("role") + ":" + r.get("company_role"))
                .containsExactly(
                        "admin@recycle.com:ADMIN:null",
                        "emitter@recycle.com:EMITTER_STAFF:EMITTER",
                        "processor@recycle.com:PROCESSOR_STAFF:PROCESSOR",
                        "transporter@recycle.com:TRANSPORTER_STAFF:TRANSPORTER");
    }

    @Test
    @DisplayName("시드는 db/demo 에만 있다: 운영(prod) Flyway 경로는 db/migration 뿐이고, db/migration 에는 시드 파일이 없다")
    void seedIsNotInProd() throws Exception {
        var prod = new YamlPropertySourceLoader()
                .load("prod", new ClassPathResource("application-prod.yaml")).get(0);
        assertThat(String.valueOf(prod.getProperty("spring.flyway.locations"))).isEqualTo("classpath:db/migration");
        assertThat(new ClassPathResource("db/demo/R__zzz_pivot_seed.sql").exists()).isTrue();
        assertThat(new ClassPathResource("db/migration/R__zzz_pivot_seed.sql").exists()).isFalse();
        String v2 = new String(new ClassPathResource("db/migration/V2__pivot_core.sql").getInputStream().readAllBytes());
        assertThat(v2).doesNotContainIgnoringCase("INSERT INTO");
    }
}
