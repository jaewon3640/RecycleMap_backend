package com.example.RecycleProject.experiment.discrepancy;

import com.example.RecycleProject.SettlementFixture;
import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.discrepancy.internal.dto.DiscrepancyDTO.ClaimRequest;
import com.example.RecycleProject.discrepancy.internal.dto.DiscrepancyDTO.ClaimView;
import com.example.RecycleProject.discrepancy.internal.dto.DiscrepancyDTO.RunResult;
import com.example.RecycleProject.discrepancy.internal.service.ClaimService;
import com.example.RecycleProject.discrepancy.internal.service.DiscrepancyRunService;
import com.example.RecycleProject.experiment.discrepancy.DetectionExperimentTest.Judged;
import com.example.RecycleProject.experiment.discrepancy.SyntheticWeighings.Point;
import com.example.RecycleProject.settlement.internal.service.ReconcileService;
import com.example.RecycleProject.settlement.internal.service.SettlementRunService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * W6 실험 4 · 5 (docs/w6-discrepancy-experiments.md): 실제 MySQL · Spring Batch 로 재실행 동일성, 묶음 실패 뒤 재시작, 클레임 → 원장까지.
 * ./gradlew discrepancyExperiment 로만 돈다. 자기 회사 · 폐기물 종류를 만들어 쓰고 끝에 지운다.
 */
@SpringBootTest(properties = "logging.level.com.example.RecycleProject=error")
@Tag("discrepancy-experiment")
class DiscrepancyExperimentTest {

    private static final int GENERATORS = 20, POINTS = 200, BIAS_FROM = 100;
    private static final List<String> MONTHS = List.of("2001-01", "2001-02", "2001-03", "2001-04"); // 배출자마다 한 달 50건

    @Autowired private JdbcTemplate jdbc;
    @Autowired private DiscrepancyRunService runService;
    @Autowired private ClaimService claimService;
    @Autowired private SettlementRunService settlementRunService;
    @Autowired private ReconcileService reconcileService;

    private SettlementFixture fx;
    private final List<Long> generators = new ArrayList<>();
    private final Set<String> expected = new HashSet<>(); // DB 없이 같은 데이터를 판정한 결과: "인계서 방식"

    @BeforeEach
    void setUp() {
        fx = new SettlementFixture(jdbc);
        MONTHS.forEach(fx::period);
        insert();
    }

    @AfterEach
    void cleanUp() {
        fx.cleanUp();
    }

    @Test
    @DisplayName("4,000건: 잡 2회 = 같은 결과, 묶음 실패 뒤 재시작 중복 0, 클레임 → 정산 → 수락 → 원장 대사 통과")
    void jobAndClaim() throws IOException {
        StringBuilder out = new StringBuilder("# 잡 재실행 · 재시작 · E2E (자동 생성)\n\n인계서 " + GENERATORS * POINTS + "건 (한 달 " + GENERATORS * POINTS / MONTHS.size()
                + "건), 묶음 100건\n\n## 재실행\n\n| 달 | 대상 | 첫 실행: 불일치 · ms | 두 번째: 불일치 · ms | 표 내용이 그대로 |\n|---|---:|---:|---:|---|\n");
        for (String month : MONTHS.subList(0, 3)) {
            long t0 = System.nanoTime();
            RunResult first = runService.run(month);
            long t1 = System.nanoTime();
            List<Map<String, Object>> before = rows(month);
            long t2 = System.nanoTime();
            RunResult second = runService.run(month);
            long t3 = System.nanoTime();
            boolean same = rows(month).equals(before);
            out.append(String.format("| %s | %d | %d · %d | %d · %d | %s |%n", month, first.manifestCount(), first.discrepancyCount(), (t1 - t0) / 1_000_000,
                    second.discrepancyCount(), (t3 - t2) / 1_000_000, same ? "예" : "아니오"));
            assertThat(same).isTrue();
            assertThat(second.rerun()).isTrue();
        }

        // 네 번째 달: 여섯 번째 묶음 안의 한 행에서 DB 오류
        String month = MONTHS.get(3);
        long poison = jdbc.queryForList("SELECT m.manifest_id FROM manifest m JOIN weighing w ON w.manifest_id = m.manifest_id WHERE m.waste_type_id = ? AND w.weighed_at >= '2001-04-01' ORDER BY m.manifest_id",
                Long.class, fx.wasteTypeId).stream().skip(500).filter(id -> expected.stream().anyMatch(e -> e.startsWith(id + " "))).findFirst().orElseThrow();
        jdbc.execute("CREATE TRIGGER exp_fail BEFORE INSERT ON weighing_discrepancy FOR EACH ROW BEGIN IF NEW.manifest_id = " + poison
                + " THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'injected'; END IF; END");
        try {
            assertThatThrownBy(() -> runService.run(month)).isInstanceOf(IllegalStateException.class);
        } finally {
            jdbc.execute("DROP TRIGGER exp_fail");
        }
        List<Map<String, Object>> partial = rows(month);
        String failed = jdbc.queryForObject("SELECT status FROM discrepancy_run WHERE period = ?", String.class, month);
        RunResult restarted = runService.run(month);
        List<Map<String, Object>> after = rows(month);
        int duplicates = jdbc.queryForObject("SELECT COUNT(*) - COUNT(DISTINCT manifest_id, method) FROM weighing_discrepancy WHERE period = ?", Integer.class, month);
        out.append(String.format("%n## 묶음 실패 뒤 재시작 (%s)%n%n| 단계 | 상태 | 불일치 행 | 중복 |%n|---|---|---:|---:|%n| 실패한 실행 | %s | %d | 0 |%n| 다시 실행 | %s | %d | %d |%n%n먼저 저장된 %d행은 그대로: %s%n",
                month, failed, partial.size(), restarted.status(), after.size(), duplicates, partial.size(), after.containsAll(partial) ? "예" : "아니오"));
        assertThat(partial).isNotEmpty().hasSizeLessThan(after.size());
        assertThat(after).containsAll(partial);
        assertThat(duplicates).isZero();

        // 달마다 돌린 DB 결과 = 전체 이력을 순수 Java 로 한 번에 판정한 결과
        Set<String> stored = new HashSet<>(jdbc.queryForList("SELECT CONCAT(manifest_id, ' ', method) FROM weighing_discrepancy WHERE period LIKE '2001-%'", String.class));
        out.append(String.format("%nDB 에 저장된 불일치 %d행 = 같은 데이터를 DB 없이 판정한 %d행: %s%n", stored.size(), expected.size(), stored.equals(expected) ? "예" : "아니오"));
        assertThat(stored).isEqualTo(expected);

        claimToLedger(out);
        DetectionExperimentTest.write("3-job.md", out.toString());
    }

    /** 편향된 배출자의 2001-04 불일치 10건: 클레임 → 월 정산 → 수락 → 원장 대사. */
    private void claimToLedger(StringBuilder out) {
        String month = MONTHS.get(3);
        long generator = generators.get(0);
        fx.price("EMITTER", 180_000, LocalDate.of(2001, 1, 1));
        fx.price("TRANSPORTER", 50_000, LocalDate.of(2001, 1, 1));
        fx.price("PROCESSOR", 70_000, LocalDate.of(2001, 1, 1));
        AuthenticatedActor staff = new AuthenticatedActor(fx.staff("EMITTER_STAFF", generator), Role.EMITTER_STAFF, generator);
        AuthenticatedActor admin = new AuthenticatedActor(jdbc.queryForObject("SELECT user_id FROM `user` WHERE email = 'admin@recycle.com'", Long.class), Role.ADMIN, null);
        List<Map<String, Object>> targets = jdbc.queryForList("SELECT MIN(discrepancy_id) id, declared_kg FROM weighing_discrepancy WHERE generator_id = ? AND period = ? GROUP BY manifest_id, declared_kg ORDER BY 1 LIMIT 10", generator, month);
        List<Long> claims = targets.stream().map(t -> claimService.create(new ClaimRequest(((Number) t.get("id")).longValue(), (BigDecimal) t.get("declared_kg"), "신고량이 맞습니다"), staff).id()).toList();
        settlementRunService.run(month);
        long before = fx.ledgerSum(generator);
        long adjusted = 0;
        for (long id : claims) {
            ClaimView view = claimService.accept(id, null, admin);
            adjusted += view.expectedAdjustAmount();
            assertThat(view.adjustLedgerId()).isNotNull();
        }
        int mismatches = reconcileService.reconcile().mismatches().size();
        assertThat(fx.ledgerSum(generator)).isEqualTo(before + adjusted).isEqualTo(fx.snapshot(generator));
        assertThat(mismatches).isZero();
        out.append(String.format("%n## E2E (%s, 편향된 배출자)%n%n| 클레임 | 정산 원장 합 | ADJUST 합 | 조정 뒤 원장 합 | 스냅샷 | 원장 대사 불일치 |%n|---:|---:|---:|---:|---:|---:|%n| %d건 수락 | %,d원 | %,d원 | %,d원 | %,d원 | %d |%n",
                month, claims.size(), before, adjusted, fx.ledgerSum(generator), fx.snapshot(generator), mismatches));
    }

    private List<Map<String, Object>> rows(String month) {
        return jdbc.queryForList("SELECT * FROM weighing_discrepancy WHERE period = ? ORDER BY discrepancy_id", month);
    }

    /** 배출자 20곳 × 200건 (감지율 실험의 시드 1 과 같은 데이터). 배출자마다 한 달 50건, 계근 시각은 건마다 12시간 간격. */
    private void insert() {
        Random random = new Random(1);
        long transporter = fx.company("TRANSPORTER"), processor = fx.company("PROCESSOR");
        record Row(long generator, Point point, LocalDateTime at, Judged judged) {
        }
        List<Row> rows = new ArrayList<>();
        for (int g = 0; g < GENERATORS; g++) {
            long generator = fx.company("EMITTER");
            generators.add(generator);
            List<Judged> judged = DetectionExperimentTest.judge(SyntheticWeighings.generator(random, POINTS, g == 0 ? BIAS_FROM : POINTS, SyntheticWeighings.BIAS, SyntheticWeighings.OUTLIER_RATE));
            for (int i = 0; i < POINTS; i++) {
                rows.add(new Row(generator, judged.get(i).point(), LocalDateTime.of(2001, 1 + i / 50, 1, 6, 0).plusHours(12L * (i % 50)), judged.get(i)));
            }
        }
        rows.sort(java.util.Comparator.comparing(Row::at)); // 실제처럼 여러 배출자가 섞여 들어온다
        jdbc.batchUpdate("INSERT INTO manifest (emitter_id, transporter_id, processor_id, waste_type_id, declared_kg, status, version, created_at, updated_at) VALUES (?, ?, ?, ?, ?, 'PROCESSED', 4, ?, ?)",
                rows, 1000, (ps, r) -> {
                    ps.setLong(1, r.generator());
                    ps.setLong(2, transporter);
                    ps.setLong(3, processor);
                    ps.setLong(4, fx.wasteTypeId);
                    ps.setBigDecimal(5, r.point().declaredKg());
                    ps.setObject(6, r.at());
                    ps.setObject(7, r.at());
                });
        List<Long> ids = jdbc.queryForList("SELECT manifest_id FROM manifest WHERE waste_type_id = ? ORDER BY manifest_id", Long.class, fx.wasteTypeId);
        List<Object[]> weighings = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            long id = ids.get(i);
            BigDecimal net = r.point().netKg();
            weighings.add(new Object[]{id, net.add(BigDecimal.valueOf(10000)), net, r.at(), processor, r.at()});
            if (r.judged().fixed()) expected.add(id + " FIXED");
            if (r.judged().mark().rule1()) expected.add(id + " SPC_RULE1");
            if (r.judged().mark().rule2()) expected.add(id + " SPC_RULE2");
        }
        jdbc.batchUpdate("INSERT INTO weighing (manifest_id, gross_kg, tare_kg, net_kg, weighed_at, processor_id, source, created_at) VALUES (?, ?, 10000, ?, ?, ?, 'MANUAL', ?)", weighings);
        jdbc.update("""
                INSERT INTO manifest_history (manifest_id, from_status, to_status, actor_user_id, at)
                SELECT m.manifest_id, 'RECEIVED', 'PROCESSED', (SELECT user_id FROM `user` WHERE email = 'admin@recycle.com'), m.created_at
                FROM manifest m WHERE m.waste_type_id = ?""", fx.wasteTypeId);
    }
}
