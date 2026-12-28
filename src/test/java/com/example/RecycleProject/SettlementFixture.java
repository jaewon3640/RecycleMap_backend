package com.example.RecycleProject;

import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 정산 테스트 데이터. 시드와 섞이지 않게 회사 · 폐기물 종류를 새로 만들고 2001년 기간을 쓴다.
 * 커밋하는 테스트는 끝에 {@link #cleanUp} 으로 자기가 만든 행만 지운다 (롤백 테스트는 부르지 않아도 된다).
 */
public class SettlementFixture {

    private final JdbcTemplate jdbc;
    private final String tag = UUID.randomUUID().toString().substring(0, 8);
    private final List<Long> companies = new ArrayList<>();
    private final List<String> periods = new ArrayList<>();
    private final List<Long> users = new ArrayList<>();
    public final long wasteTypeId;
    private Long runId;

    public SettlementFixture(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        jdbc.update("INSERT INTO waste_type (code, name) VALUES (?, '정산테스트')", "T-" + tag);
        this.wasteTypeId = lastId("waste_type", "waste_type_id");
    }

    public String key(String name) {
        return tag + "-" + name;
    }

    public long company(String role) {
        jdbc.update("INSERT INTO company (name, role, biz_no, district, source) VALUES (?, ?, ?, '테스트구', 'SYNTH')",
                "정산" + role + companies.size(), role, "T" + tag + companies.size());
        long id = lastId("company", "company_id");
        companies.add(id);
        return id;
    }

    public void price(String role, long pricePerTon, LocalDate validFrom) {
        jdbc.update("INSERT INTO unit_price (waste_type_id, party_role, price_per_ton, valid_from) VALUES (?, ?, ?, ?)",
                wasteTypeId, role, pricePerTon, validFrom);
    }

    /** 소속 직원 계정 (로그인하지 않고 토큰만 만든다). */
    public long staff(String role, long companyId) {
        jdbc.update("INSERT INTO `user` (email, password_hash, name, role, company_id, created_at, updated_at) VALUES (?, '!', '직원', ?, ?, NOW(), NOW())",
                "staff-" + tag + "-" + users.size() + "@test.com", role, companyId);
        long id = lastId("`user`", "user_id");
        users.add(id);
        return id;
    }

    /** PROCESSED 인계서 + 계근 + PROCESSED 이력(at). */
    public long processed(long emitter, long transporter, long processor, double netKg, LocalDateTime at) {
        return weighed(emitter, transporter, processor, netKg, netKg, at, "PROCESSED");
    }

    /** 신고량과 계근 무게가 다른 인계서. PROCESSED 면 이력도 넣는다. */
    public long weighed(long emitter, long transporter, long processor, double declaredKg, double netKg, LocalDateTime at, String status) {
        jdbc.update("""
                INSERT INTO manifest (emitter_id, transporter_id, processor_id, waste_type_id, declared_kg, status, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 4, ?, ?)""", emitter, transporter, processor, wasteTypeId, declaredKg, status, at, at);
        long id = lastId("manifest", "manifest_id");
        jdbc.update("""
                INSERT INTO weighing (manifest_id, gross_kg, tare_kg, net_kg, weighed_at, processor_id, source, created_at)
                VALUES (?, ? + 10000, 10000, ?, ?, ?, 'MANUAL', ?)""", id, netKg, netKg, at, processor, at);
        if (status.equals("PROCESSED")) jdbc.update("""
                INSERT INTO manifest_history (manifest_id, from_status, to_status, actor_user_id, at)
                SELECT ?, 'RECEIVED', 'PROCESSED', user_id, ? FROM `user` WHERE email = 'admin@recycle.com'""", id, at);
        return id;
    }

    /** 같은 PROCESSED 인계서(계근 · 이력 포함)를 count 건 더 만든다. 한 건씩 넣지 않고 INSERT ... SELECT 로 한 번에. */
    public void copies(long manifestId, int count) {
        String n = "WITH RECURSIVE n (i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < " + count + ") ";
        jdbc.update("INSERT /*+ SET_VAR(cte_max_recursion_depth = 1000000) */ INTO manifest (emitter_id, transporter_id, processor_id, waste_type_id, declared_kg, status, version, created_at, updated_at) " + n
                + "SELECT emitter_id, transporter_id, processor_id, waste_type_id, declared_kg, status, version, created_at, updated_at "
                + "FROM manifest CROSS JOIN n WHERE manifest_id = ?", manifestId);
        String others = " JOIN manifest o ON o.waste_type_id = ? AND o.manifest_id <> ? WHERE s.manifest_id = ?";
        jdbc.update("INSERT INTO weighing (manifest_id, gross_kg, tare_kg, net_kg, weighed_at, processor_id, source, created_at) "
                + "SELECT o.manifest_id, s.gross_kg, s.tare_kg, s.net_kg, s.weighed_at, s.processor_id, s.source, s.created_at FROM weighing s" + others,
                wasteTypeId, manifestId, manifestId);
        jdbc.update("INSERT INTO manifest_history (manifest_id, from_status, to_status, actor_user_id, at) "
                + "SELECT o.manifest_id, s.from_status, s.to_status, s.actor_user_id, s.at FROM manifest_history s" + others,
                wasteTypeId, manifestId, manifestId);
    }

    /** 원장 행 + 스냅샷 (LedgerWriter 를 거치지 않고 과거 기간의 상태를 만든다). */
    public void ledger(long companyId, String type, long amount, String period) {
        jdbc.update("INSERT INTO settlement_ledger (company_id, type, amount, period, created_at) VALUES (?, ?, ?, ?, NOW(6))",
                companyId, type, amount, period);
        jdbc.update("""
                INSERT INTO settlement_balance (company_id, balance, updated_at) VALUES (?, ?, NOW(6))
                ON DUPLICATE KEY UPDATE balance = settlement_balance.balance + ?""", companyId, amount, amount);
    }

    /** 대사 잡을 거치지 않고 만든 불일치 1행 (OPEN). 무게와 달은 인계서의 계근에서 가져온다. */
    public long discrepancy(long manifestId, String method) {
        if (runId == null) {
            jdbc.update("INSERT INTO discrepancy_run (period, status, tolerance, baseline_n, manifest_count, discrepancy_count, started_at) VALUES ('1999-01', 'COMPLETED', 0.1, 20, 0, 0, NOW(6))");
            runId = lastId("discrepancy_run", "run_id");
        }
        jdbc.update("""
                INSERT INTO weighing_discrepancy (manifest_id, generator_id, period, declared_kg, net_kg, error_rate, method, status, detected_at, run_id)
                SELECT m.manifest_id, m.emitter_id, DATE_FORMAT(w.weighed_at, '%Y-%m'), m.declared_kg, w.net_kg,
                       ROUND((w.net_kg - m.declared_kg) / m.declared_kg, 4), ?, 'OPEN', NOW(6), ?
                FROM manifest m JOIN weighing w ON w.manifest_id = m.manifest_id WHERE m.manifest_id = ?""", method, runId, manifestId);
        return lastId("weighing_discrepancy", "discrepancy_id");
    }

    public String discrepancyStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM weighing_discrepancy WHERE discrepancy_id = ?", String.class, id);
    }

    /** 이 기간의 settlement_run · discrepancy_run 행도 끝에 지운다. */
    public String period(String period) {
        periods.add(period);
        return period;
    }

    public int ledgerRows(long companyId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM settlement_ledger WHERE company_id = ?", Integer.class, companyId);
    }

    public long ledgerSum(long companyId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM settlement_ledger WHERE company_id = ?", Long.class, companyId);
    }

    public Long snapshot(long companyId) {
        return jdbc.queryForList("SELECT balance FROM settlement_balance WHERE company_id = ?", Long.class, companyId).stream().findFirst().orElse(null);
    }

    public void cleanUp() {
        for (Long id : companies) { // FK 순서: 클레임 → 불일치 · 원장
            jdbc.update("DELETE i FROM idempotency_record i JOIN claim c ON i.idempotency_key = CONCAT('claim-', c.claim_id) WHERE c.generator_id = ?", id);
            jdbc.update("DELETE FROM claim WHERE generator_id = ?", id);
            jdbc.update("DELETE FROM weighing_discrepancy WHERE generator_id = ?", id);
            jdbc.update("DELETE FROM spc_baseline WHERE generator_id = ?", id);
        }
        if (runId != null) jdbc.update("DELETE FROM discrepancy_run WHERE run_id = ?", runId);
        for (String period : periods) jdbc.update("DELETE FROM discrepancy_run WHERE period = ?", period);
        for (Long id : companies) {
            jdbc.update("DELETE FROM settlement_ledger WHERE company_id = ?", id);
            jdbc.update("DELETE FROM settlement_balance WHERE company_id = ?", id);
        }
        jdbc.update("DELETE FROM idempotency_record WHERE idempotency_key LIKE ?", tag + "-%");
        for (String period : periods) jdbc.update("DELETE FROM settlement_run WHERE period = ?", period);
        for (String table : List.of("manifest_history", "weighing")) {
            jdbc.update("DELETE t FROM " + table + " t JOIN manifest m ON m.manifest_id = t.manifest_id WHERE m.waste_type_id = ?", wasteTypeId);
        }
        jdbc.update("DELETE FROM manifest WHERE waste_type_id = ?", wasteTypeId);
        jdbc.update("DELETE FROM unit_price WHERE waste_type_id = ?", wasteTypeId);
        jdbc.update("DELETE FROM waste_type WHERE waste_type_id = ?", wasteTypeId);
        for (Long id : users) jdbc.update("DELETE FROM `user` WHERE user_id = ?", id);
        for (Long id : companies) jdbc.update("DELETE FROM company WHERE company_id = ?", id);
    }

    /** 커넥션 풀에서는 LAST_INSERT_ID() 가 다른 커넥션일 수 있어 자연키 대신 최대 id 를 쓴다 (테스트는 한 스레드로 넣는다). */
    private long lastId(String table, String column) {
        return jdbc.queryForObject("SELECT MAX(" + column + ") FROM " + table, Long.class);
    }
}
