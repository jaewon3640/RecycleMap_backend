package com.example.RecycleProject;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** V5__settlement 와 로컬·테스트 단가 시드(db/demo/R__zzzzz_settlement_seed.sql) 확인. 롤백된다. */
class SettlementSeedTest extends BaseTest {

    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("V5 가 성공 상태로 이력에 남는다")
    void v5Applied() {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '5' AND success = 1", Integer.class))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("단가 시드: 폐기물 종류 8개 × 역할 3개, 배출 단가 > 운반 + 처리 단가")
    void prices() {
        String seeded = """
                FROM unit_price p JOIN waste_type w ON w.waste_type_id = p.waste_type_id
                WHERE w.code IN ('51-01','51-02','51-03','51-04','51-05','51-06','51-07','51-08') AND p.valid_from = '2026-01-01'""";
        assertThat(jdbc.queryForObject("SELECT COUNT(*) " + seeded, Integer.class)).isEqualTo(24);
        assertThat(jdbc.queryForList("SELECT SUM(IF(p.party_role = 'EMITTER', p.price_per_ton, -p.price_per_ton)) "
                + seeded + " GROUP BY w.code", Long.class)).hasSize(8).allMatch(margin -> margin > 0);
    }

    @Test
    @DisplayName("시드는 db/demo 에만 있다: 운영(prod) Flyway 경로는 db/migration 뿐이고, V5 에는 단가 INSERT 가 없다")
    void seedIsNotInProd() throws Exception {
        var prod = new YamlPropertySourceLoader().load("prod", new ClassPathResource("application-prod.yaml")).get(0);
        assertThat(String.valueOf(prod.getProperty("spring.flyway.locations"))).isEqualTo("classpath:db/migration");
        assertThat(new ClassPathResource("db/demo/R__zzzzz_settlement_seed.sql").exists()).isTrue();
        assertThat(new ClassPathResource("db/migration/R__zzzzz_settlement_seed.sql").exists()).isFalse();
        String v5 = new String(new ClassPathResource("db/migration/V5__settlement.sql").getInputStream().readAllBytes());
        assertThat(v5).doesNotContainIgnoringCase("INSERT INTO `unit_price`").doesNotContainIgnoringCase("INSERT INTO unit_price");
    }
}
