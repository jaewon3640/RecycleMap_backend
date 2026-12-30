package com.example.RecycleProject.settlement.internal.repository;

import com.example.RecycleProject.settlement.internal.domain.LedgerType;
import com.example.RecycleProject.settlement.internal.domain.NewLedgerEntry;
import com.example.RecycleProject.settlement.internal.domain.Settlements;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 원장. 추가(INSERT)와 조회만 있다 — UPDATE · DELETE 메서드를 만들지 않는다.
 * JPA 대신 SQL 을 쓰는 까닭: IDENTITY 키는 Hibernate 가 묶음 INSERT 를 못 하고, 조회는 대부분 합계다.
 */
@Repository
@RequiredArgsConstructor
public class LedgerRepository {

    public record Row(long id, long companyId, LedgerType type, long amount, Long manifestId, String period,
                      String memo, LocalDateTime createdAt) {
    }

    public record CompanySum(long companyId, long sum) {
    }

    public record CompanyTypeSum(long companyId, LedgerType type, long sum) {
    }

    public record PeriodSum(YearMonth period, long sum) {
    }

    public record CompanyManifest(long companyId, long manifestId) {
    }

    public record Charge(long manifestId, long amount, YearMonth period) {
    }

    public record SettledCount(int manifests, int rows) {
    }

    private static final RowMapper<Row> ROW = (rs, n) -> new Row(rs.getLong("ledger_id"), rs.getLong("company_id"),
            LedgerType.valueOf(rs.getString("type")), rs.getLong("amount"), rs.getObject("manifest_id", Long.class),
            rs.getString("period"), rs.getString("memo"), rs.getObject("created_at", LocalDateTime.class));
    private static final RowMapper<CompanySum> COMPANY_SUM = (rs, n) -> new CompanySum(rs.getLong(1), rs.getLong(2));

    private final NamedParameterJdbcTemplate jdbc;

    /** 한 묶음으로 INSERT 하고 만들어진 id 를 넣은 순서대로 돌려준다. */
    public List<Long> insertAll(List<NewLedgerEntry> entries) {
        LocalDateTime now = Settlements.now();
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.getJdbcTemplate().batchUpdate(con -> con.prepareStatement("""
                        INSERT INTO settlement_ledger (company_id, type, amount, manifest_id, period, memo, idempotency_key, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS),
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        NewLedgerEntry e = entries.get(i);
                        ps.setLong(1, e.companyId());
                        ps.setString(2, e.type().name());
                        ps.setLong(3, e.amount());
                        ps.setObject(4, e.manifestId());
                        ps.setString(5, e.period().toString());
                        ps.setString(6, e.memo());
                        ps.setString(7, e.idempotencyKey());
                        ps.setObject(8, now);
                    }

                    @Override
                    public int getBatchSize() {
                        return entries.size();
                    }
                }, keys);
        return keys.getKeyList().stream().map(k -> ((Number) k.values().iterator().next()).longValue()).toList();
    }

    /** 이 중 이미 정산된(원장 행이 있는) 인계서. */
    public Set<Long> findSettled(Collection<Long> manifestIds) {
        if (manifestIds.isEmpty()) return Set.of();
        return new HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT manifest_id FROM settlement_ledger WHERE manifest_id IN (:ids)",
                new MapSqlParameterSource("ids", manifestIds), Long.class));
    }

    /** 인계서의 배출 회사 청구(CHARGE) 행. 정산되지 않은 인계서는 결과에 없다. */
    public List<Charge> findCharges(Collection<Long> manifestIds) {
        if (manifestIds.isEmpty()) return List.of();
        return jdbc.query("SELECT manifest_id, amount, period FROM settlement_ledger WHERE manifest_id IN (:ids) AND type = 'CHARGE'",
                new MapSqlParameterSource("ids", manifestIds),
                (rs, n) -> new Charge(rs.getLong(1), rs.getLong(2), YearMonth.parse(rs.getString(3))));
    }

    /** 그 달에 정산된 인계서 수와 잡이 쓴 원장 행 수 (지급 · 입금 · 조정은 manifest_id 가 없어 빠진다). */
    public SettledCount countSettled(YearMonth period) {
        return jdbc.queryForObject("""
                SELECT COUNT(DISTINCT manifest_id), COUNT(manifest_id) FROM settlement_ledger WHERE period = :period""",
                periodParam(period), (rs, n) -> new SettledCount(rs.getInt(1), rs.getInt(2)));
    }

    /** id 내림차순 커서 (id < cursor). null 조건은 뺀다 (":x IS NULL OR ..." 로 쓰면 인덱스를 못 고른다). */
    public List<Row> findPage(Long companyId, YearMonth period, LedgerType type, long cursor, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM settlement_ledger WHERE ledger_id < :cursor");
        MapSqlParameterSource params = new MapSqlParameterSource("cursor", cursor).addValue("limit", limit);
        if (companyId != null) {
            sql.append(" AND company_id = :companyId");
            params.addValue("companyId", companyId);
        }
        if (period != null) {
            sql.append(" AND period = :period");
            params.addValue("period", period.toString());
        }
        if (type != null) {
            sql.append(" AND type = :type");
            params.addValue("type", type.name());
        }
        return jdbc.query(sql.append(" ORDER BY ledger_id DESC LIMIT :limit").toString(), params, ROW);
    }

    /** 회사 잔액 = 원장 합. 행이 없으면 0. */
    public long sum(long companyId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM settlement_ledger WHERE company_id = :companyId",
                new MapSqlParameterSource("companyId", companyId), Long.class);
    }

    /** 원장이 있는 모든 회사의 잔액, 회사 id 순. */
    public List<CompanySum> sumByCompany() {
        return jdbc.query("SELECT company_id, SUM(amount) FROM settlement_ledger GROUP BY company_id ORDER BY company_id", COMPANY_SUM);
    }

    /** 그 달 말까지의 누적 잔액 (모든 회사). */
    public List<CompanySum> sumByCompanyUntil(YearMonth period) {
        return jdbc.query("""
                SELECT company_id, SUM(amount) FROM settlement_ledger WHERE period <= :period
                GROUP BY company_id ORDER BY company_id""", periodParam(period), COMPANY_SUM);
    }

    public List<CompanyTypeSum> sumByCompanyAndType(YearMonth period) {
        return jdbc.query("""
                SELECT company_id, type, SUM(amount) FROM settlement_ledger WHERE period = :period GROUP BY company_id, type""",
                periodParam(period), (rs, n) -> new CompanyTypeSum(rs.getLong(1), LedgerType.valueOf(rs.getString(2)), rs.getLong(3)));
    }

    /** 한 회사의 달별 순변동 (to 까지, 오래된 순). 원장이 없는 달은 나오지 않는다. */
    public List<PeriodSum> sumByPeriodUntil(long companyId, YearMonth to) {
        return jdbc.query("""
                SELECT period, SUM(amount) FROM settlement_ledger WHERE company_id = :companyId AND period <= :period
                GROUP BY period ORDER BY period""", periodParam(to).addValue("companyId", companyId),
                (rs, n) -> new PeriodSum(YearMonth.parse(rs.getString(1)), rs.getLong(2)));
    }

    /** 그 달에 정산된 (회사, 인계서) 짝 — 요약의 netKg 계산용. */
    public List<CompanyManifest> findSettledPairs(YearMonth period) {
        return jdbc.query("""
                SELECT company_id, manifest_id FROM settlement_ledger WHERE period = :period AND manifest_id IS NOT NULL""",
                periodParam(period), (rs, n) -> new CompanyManifest(rs.getLong(1), rs.getLong(2)));
    }

    private static MapSqlParameterSource periodParam(YearMonth period) {
        return new MapSqlParameterSource("period", period.toString());
    }
}
