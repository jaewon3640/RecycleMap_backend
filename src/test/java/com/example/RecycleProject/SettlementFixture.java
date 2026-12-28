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
    public final long wasteTypeId;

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

    /** PROCESSED 인계서 + 계근 + PROCESSED 이력(at). */
    public long processed(long emitter, long transporter, long processor, double netKg, LocalDateTime at) {
        jdbc.update("""
                INSERT INTO manifest (emitter_id, transporter_id, processor_id, waste_type_id, declared_kg, status, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'PROCESSED', 4, ?, ?)""", emitter, transporter, processor, wasteTypeId, netKg, at, at);
        long id = lastId("manifest", "manifest_id");
        jdbc.update("""
                INSERT INTO weighing (manifest_id, gross_kg, tare_kg, net_kg, weighed_at, processor_id, source, created_at)
                VALUES (?, ? + 10000, 10000, ?, ?, ?, 'MANUAL', ?)""", id, netKg, netKg, at, processor, at);
        jdbc.update("""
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

    /** 이 기간의 settlement_run 행도 끝에 지운다. */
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
        for (Long id : companies) jdbc.update("DELETE FROM company WHERE company_id = ?", id);
    }

    /** 커넥션 풀에서는 LAST_INSERT_ID() 가 다른 커넥션일 수 있어 자연키 대신 최대 id 를 쓴다 (테스트는 한 스레드로 넣는다). */
    private long lastId(String table, String column) {
        return jdbc.queryForObject("SELECT MAX(" + column + ") FROM " + table, Long.class);
    }
}
