package com.example.RecycleProject.settlement.internal.repository;

import com.example.RecycleProject.settlement.internal.domain.Settlements;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/** 잔액 스냅샷(settlement_balance). 원장에 쓰는 쪽은 반드시 {@link #lock} 을 먼저 부른다. */
@Repository
@RequiredArgsConstructor
public class BalanceRepository {

    public record Snapshot(long companyId, long balance, LocalDateTime updatedAt) {
    }

    /** 원장 합과 스냅샷이 다른 회사. */
    public record Difference(long companyId, long ledgerSum, long snapshot) {
    }

    private static final RowMapper<Snapshot> SNAPSHOT = (rs, n) ->
            new Snapshot(rs.getLong("company_id"), rs.getLong("balance"), rs.getObject("updated_at", LocalDateTime.class));

    private final JdbcTemplate jdbc;

    /**
     * 회사별 잔액 행을 잠근다 (없으면 0 으로 만들면서 잠근다). 트랜잭션이 끝날 때까지 같은 회사의 원장 쓰기는 기다린다.
     * 항상 회사 id 오름차순으로 잠가서, 여러 회사를 함께 쓰는 두 요청이 서로를 기다리는 교착을 막는다.
     */
    public void lock(Collection<Long> companyIds) {
        LocalDateTime now = Settlements.now();
        for (Long id : new TreeSet<>(companyIds)) {
            jdbc.update("""
                    INSERT INTO settlement_balance (company_id, balance, updated_at) VALUES (?, 0, ?)
                    ON DUPLICATE KEY UPDATE company_id = settlement_balance.company_id""", id, now);
        }
    }

    public void add(long companyId, long delta) {
        jdbc.update("UPDATE settlement_balance SET balance = balance + ?, updated_at = ? WHERE company_id = ?",
                delta, Settlements.now(), companyId);
    }

    /** 대사가 원장 합으로 고칠 때만 쓴다. */
    public void overwrite(long companyId, long balance) {
        jdbc.update("UPDATE settlement_balance SET balance = ?, updated_at = ? WHERE company_id = ?",
                balance, Settlements.now(), companyId);
    }

    public List<Snapshot> findAll() {
        return jdbc.query("SELECT * FROM settlement_balance ORDER BY company_id", SNAPSHOT);
    }

    public Optional<Snapshot> find(long companyId) {
        return jdbc.query("SELECT * FROM settlement_balance WHERE company_id = ?", SNAPSHOT, companyId).stream().findFirst();
    }

    /**
     * 원장 합 ≠ 스냅샷인 회사. 한 문장(한 시점의 스냅샷 읽기)이라, 원장과 잔액을 함께 커밋하는 중인 요청을 불일치로 잘못 보지 않는다.
     * 한쪽에만 있는 회사도 잡는다 (없는 쪽은 0).
     */
    public List<Difference> findDifferences() {
        return jdbc.query("""
                SELECT c.company_id, COALESCE(l.total, 0) AS total, COALESCE(b.balance, 0) AS balance
                FROM (SELECT company_id FROM settlement_ledger UNION SELECT company_id FROM settlement_balance) c
                LEFT JOIN (SELECT company_id, SUM(amount) AS total FROM settlement_ledger GROUP BY company_id) l ON l.company_id = c.company_id
                LEFT JOIN settlement_balance b ON b.company_id = c.company_id
                WHERE COALESCE(l.total, 0) <> COALESCE(b.balance, 0)
                ORDER BY c.company_id""",
                (rs, n) -> new Difference(rs.getLong(1), rs.getLong(2), rs.getLong(3)));
    }

    /** 대사 대상 회사 수 (원장이나 스냅샷이 있는 회사). */
    public int countCompanies() {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM (SELECT company_id FROM settlement_ledger UNION SELECT company_id FROM settlement_balance) c""",
                Integer.class);
    }
}
