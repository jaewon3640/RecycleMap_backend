package com.example.RecycleProject;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Flyway 도입(refactoring 10) 검증.
 * - 테스트 프로파일은 Flyway(V1 + R__reference_data) → Hibernate ddl-auto=validate 로 뜬다.
 *   컨텍스트가 뜬 것 자체가 "V1 스키마 == 현재 엔티티" 검증이다.
 * - R__reference_data 는 몇 번을 다시 돌려도 결과가 같아야 한다(멱등), 기존 행을 지우면 안 된다.
 * 각 테스트는 @Transactional 롤백.
 */
@SpringBootTest
@Transactional
class FlywayMigrationTest {

    private static final int SEED_REGIONS = 9;
    private static final int CATEGORIES_PER_REGION = 8;

    /** seed 지역 9곳(자연키)에 매달린 행만 센다 — 다른 테스트가 만든 지역과 섞이지 않게. */
    private static final String SEED_REGION_IDS = """
            SELECT region_id FROM region WHERE (city, district, dong) IN (
              ('수원시','장안구','정자동'), ('수원시','권선구','권선동'), ('수원시','팔달구','매향동'),
              ('수원시','영통구','매탄동'), ('서울특별시','강남구','역삼1동'), ('서울특별시','서초구','서초2동'),
              ('서울특별시','송파구','잠실본동'), ('서울특별시','마포구','서교동'), ('서울특별시','용산구','이태원1동'))
            """;

    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;

    @Test
    @DisplayName("V1 baseline 과 R__reference_data 가 성공 상태로 이력에 남는다")
    void migrationHistory() {
        Integer v1 = jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1' AND success = 1", Integer.class);
        Integer ref = jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version IS NULL AND description = 'reference data' AND success = 1",
                Integer.class);
        assertThat(v1).isEqualTo(1);
        assertThat(ref).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("V7: 게시판 · 피드백 테이블 6개가 없어지고, 대사 · 클레임 테이블 4개가 생긴다")
    void v7DropsCitizenTables() {
        String count = "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name IN ";
        assertThat(jdbc.queryForObject(count + "('board', 'board_reply', 'feedback', 'feedback_reply', 'feedback_seq', 'feedback_reply_seq')",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject(count + "('weighing_discrepancy', 'discrepancy_run', 'spc_baseline', 'claim')", Integer.class)).isEqualTo(4);
    }

    @Test
    @DisplayName("기준 데이터: 지역 9곳 × 카테고리 8개의 배출일정·배출정보가 들어 있다")
    void referenceDataLoaded() {
        assertThat(countSeedRegions()).isEqualTo(SEED_REGIONS);
        assertThat(countSeedRows("disposal_schedule")).isEqualTo(SEED_REGIONS * CATEGORIES_PER_REGION);
        assertThat(countSeedRows("trash_detail")).isEqualTo(SEED_REGIONS * CATEGORIES_PER_REGION);
    }

    @Test
    @DisplayName("데모 데이터는 로컬/테스트에만 들어가고, prod 프로파일의 Flyway 경로에는 db/demo 가 없다")
    void demoDataOnlyOutsideProd() throws Exception {
        Integer admin = jdbc.queryForObject(
                "SELECT COUNT(*) FROM `user` WHERE email = 'admin@recycle.com'", Integer.class);
        assertThat(admin).isEqualTo(1); // 데모 스크립트가 멱등이라 여러 번 떠도 1명

        var prod = new YamlPropertySourceLoader()
                .load("prod", new ClassPathResource("application-prod.yaml")).get(0);
        assertThat(String.valueOf(prod.getProperty("spring.flyway.locations")))
                .isEqualTo("classpath:db/migration");
        assertThat(String.valueOf(prod.getProperty("spring.jpa.hibernate.ddl-auto"))).isEqualTo("validate");
        assertThat(String.valueOf(prod.getProperty("spring.sql.init.mode"))).isEqualTo("never");
    }

    @Test
    @DisplayName("R__reference_data 를 다시 돌려도 행 수가 같고, 바뀐 값은 파일 값으로 복구되며, 파일에 없는 행은 남는다")
    void referenceDataIsIdempotent() {
        int schedulesBefore = countSeedRows("disposal_schedule");
        int detailsBefore = countSeedRows("trash_detail");

        // 운영 중 누군가 기준 데이터를 고쳤고, 사용자가 새 지역을 만들었다고 가정
        jdbc.update("""
                UPDATE trash_detail t JOIN region r ON r.region_id = t.region_id
                SET t.caution = 'edited'
                WHERE r.city = '수원시' AND r.district = '장안구' AND r.dong = '정자동' AND t.category = 'PLASTIC'
                """);
        jdbc.update("INSERT INTO region (city, district, dong) VALUES ('테스트시', '테스트구', '테스트동')");

        runReferenceDataAgain();
        runReferenceDataAgain();

        assertThat(countSeedRegions()).isEqualTo(SEED_REGIONS);
        assertThat(countSeedRows("disposal_schedule")).isEqualTo(schedulesBefore);
        assertThat(countSeedRows("trash_detail")).isEqualTo(detailsBefore);

        String caution = jdbc.queryForObject("""
                SELECT t.caution FROM trash_detail t JOIN region r ON r.region_id = t.region_id
                WHERE r.city = '수원시' AND r.district = '장안구' AND r.dong = '정자동' AND t.category = 'PLASTIC'
                """, String.class);
        assertThat(caution).startsWith("라벨 제거 안 된 것");

        Integer userRegion = jdbc.queryForObject(
                "SELECT COUNT(*) FROM region WHERE city = '테스트시' AND district = '테스트구' AND dong = '테스트동'",
                Integer.class);
        assertThat(userRegion).isEqualTo(1);
    }

    private void runReferenceDataAgain() {
        ResourceDatabasePopulator populator =
                new ResourceDatabasePopulator(new ClassPathResource("db/migration/R__reference_data.sql"));
        populator.setSqlScriptEncoding(StandardCharsets.UTF_8.name());
        populator.execute(dataSource); // 테스트 트랜잭션의 커넥션을 그대로 쓴다 → 끝나면 롤백
    }

    private int countSeedRegions() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM (" + SEED_REGION_IDS + ") s", Integer.class);
    }

    private int countSeedRows(String table) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM " + table + " WHERE region_id IN (" + SEED_REGION_IDS + ")", Integer.class);
    }
}
