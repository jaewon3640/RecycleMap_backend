package com.example.RecycleProject.discrepancy.internal.repository;

import com.example.RecycleProject.discrepancy.internal.domain.Discrepancy;
import com.example.RecycleProject.discrepancy.internal.domain.DiscrepancyMethod;
import com.example.RecycleProject.discrepancy.internal.domain.DiscrepancyStatus;
import com.example.RecycleProject.discrepancy.internal.domain.JudgedManifest;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 계근 불일치. 상태를 바꾸는 쪽(클레임 · 수락 · 거절 · dismiss · 대사 잡)은 먼저 인계서의 행들을 잠근다.
 * 그래서 같은 인계서의 변경은 한 줄로 선다. 잠근 뒤의 조회가 최신이려면 트랜잭션이 READ COMMITTED 여야 한다.
 */
@Repository
@RequiredArgsConstructor
public class DiscrepancyRepository {

    public record MethodCount(long generatorId, DiscrepancyMethod method, int count) {
    }

    private static final RowMapper<Discrepancy> ROW = (rs, n) -> new Discrepancy(rs.getLong("discrepancy_id"), rs.getLong("manifest_id"),
            rs.getLong("generator_id"), rs.getString("period"), rs.getBigDecimal("declared_kg"), rs.getBigDecimal("net_kg"),
            rs.getBigDecimal("error_rate"), DiscrepancyMethod.valueOf(rs.getString("method")), DiscrepancyStatus.valueOf(rs.getString("status")),
            rs.getObject("detected_at", LocalDateTime.class), rs.getLong("run_id"), rs.getString("dismiss_memo"));

    private final NamedParameterJdbcTemplate jdbc;

    // ── 조회 ──

    public Optional<Discrepancy> find(long id) {
        return jdbc.query("SELECT * FROM weighing_discrepancy WHERE discrepancy_id = :id", Map.of("id", id), ROW).stream().findFirst();
    }

    public Map<Long, Discrepancy> findAll(Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return jdbc.query("SELECT * FROM weighing_discrepancy WHERE discrepancy_id IN (:ids)", Map.of("ids", ids), ROW).stream()
                .collect(Collectors.toMap(Discrepancy::id, Function.identity()));
    }

    /** 목록 조건. null 은 조건 없음. */
    public record Filter(YearMonth period, Long generatorId, DiscrepancyMethod method, DiscrepancyStatus status) {

        private String where(MapSqlParameterSource params) {
            List<String> conditions = new ArrayList<>();
            add(conditions, params, "period", period);
            add(conditions, params, "generator_id", generatorId);
            add(conditions, params, "method", method);
            add(conditions, params, "status", status);
            return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        }

        private static void add(List<String> conditions, MapSqlParameterSource params, String column, Object value) {
            if (value == null) return;
            conditions.add(column + " = :" + column);
            params.addValue(column, value.toString());
        }
    }

    /** 최신 먼저. */
    public List<Discrepancy> findPage(Filter filter, int page, int size) {
        MapSqlParameterSource params = new MapSqlParameterSource("size", size).addValue("offset", (long) page * size);
        return jdbc.query("SELECT * FROM weighing_discrepancy" + filter.where(params)
                + " ORDER BY discrepancy_id DESC LIMIT :size OFFSET :offset", params, ROW);
    }

    public long count(Filter filter) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        return jdbc.queryForObject("SELECT COUNT(*) FROM weighing_discrepancy" + filter.where(params), params, Long.class);
    }

    public List<MethodCount> countByGeneratorAndMethod(YearMonth period) {
        return jdbc.query("SELECT generator_id, method, COUNT(*) FROM weighing_discrepancy WHERE period = :period GROUP BY generator_id, method",
                Map.of("period", period.toString()),
                (rs, n) -> new MethodCount(rs.getLong(1), DiscrepancyMethod.valueOf(rs.getString(2)), rs.getInt(3)));
    }

    // ── 상태 변경 ──

    /** 이 인계서의 불일치 행을 모두 잠그고 최신 값을 돌려준다. */
    public List<Discrepancy> lockByManifest(long manifestId) {
        return jdbc.query("SELECT * FROM weighing_discrepancy WHERE manifest_id = :id ORDER BY discrepancy_id FOR UPDATE", Map.of("id", manifestId), ROW);
    }

    public void updateStatus(long id, DiscrepancyStatus status) {
        jdbc.update("UPDATE weighing_discrepancy SET status = :status WHERE discrepancy_id = :id", Map.of("id", id, "status", status.name()));
    }

    /** 수락: 그 인계서의 행을 모두 RESOLVED 로. 관리자가 닫은(DISMISSED) 행은 그대로 둔다 (계약 §4b-4). */
    public void resolveManifest(long manifestId) {
        jdbc.update("UPDATE weighing_discrepancy SET status = 'RESOLVED' WHERE manifest_id = :id AND status <> 'DISMISSED'", Map.of("id", manifestId));
    }

    public void dismiss(long id, String memo, Long userId, LocalDateTime at) {
        jdbc.update("""
                UPDATE weighing_discrepancy SET status = 'DISMISSED', dismiss_memo = :memo, dismissed_by = :userId, dismissed_at = :at
                WHERE discrepancy_id = :id""", Map.of("id", id, "memo", memo, "userId", userId, "at", at));
    }

    // ── 대사 잡 ──

    private record Key(long manifestId, String method) {
    }

    /**
     * 새로 걸린 (인계서, 방식)만 넣는다. 이미 있는 행은 상태가 무엇이든 건드리지 않는다.
     * 수락된 클레임이 있는 인계서는 이미 금액을 고쳤으므로 새 행을 바로 RESOLVED 로 넣는다 (같은 무게를 두 번 조정하지 않게).
     * 기존 행을 먼저 잠그므로, 수락이 진행 중이면 끝나기를 기다렸다가 그 결과를 보고 상태를 정한다.
     */
    public void insertNew(Collection<? extends JudgedManifest> flagged, YearMonth period, long runId, LocalDateTime detectedAt) {
        if (flagged.isEmpty()) return;
        Map<String, Object> ids = Map.of("ids", flagged.stream().map(j -> j.manifest().id()).toList());
        Set<Key> existing = new HashSet<>(jdbc.query("""
                SELECT manifest_id, method FROM weighing_discrepancy WHERE manifest_id IN (:ids)
                ORDER BY manifest_id, method FOR UPDATE""", ids, (rs, n) -> new Key(rs.getLong(1), rs.getString(2))));
        Set<Long> adjusted = new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT d.manifest_id FROM weighing_discrepancy d JOIN claim c ON c.discrepancy_id = d.discrepancy_id
                WHERE d.manifest_id IN (:ids) AND c.status = 'ACCEPTED'""", ids, Long.class));

        List<MapSqlParameterSource> rows = new ArrayList<>();
        for (JudgedManifest j : flagged) {
            for (DiscrepancyMethod method : j.methods()) {
                if (existing.contains(new Key(j.manifest().id(), method.name()))) continue;
                rows.add(new MapSqlParameterSource("manifestId", j.manifest().id())
                        .addValue("generatorId", j.manifest().emitterId()).addValue("period", period.toString())
                        .addValue("declaredKg", j.manifest().declaredKg()).addValue("netKg", j.manifest().netKg())
                        .addValue("errorRate", j.errorRate()).addValue("method", method.name())
                        .addValue("status", (adjusted.contains(j.manifest().id()) ? DiscrepancyStatus.RESOLVED : DiscrepancyStatus.OPEN).name())
                        .addValue("detectedAt", detectedAt).addValue("runId", runId));
            }
        }
        // ON DUPLICATE: 실행권을 넘겨준 옛 실행이 아직 살아 있어 같은 행을 먼저 넣었어도 실패하지 않고 그대로 둔다
        jdbc.batchUpdate("""
                INSERT INTO weighing_discrepancy (manifest_id, generator_id, period, declared_kg, net_kg, error_rate, method, status, detected_at, run_id)
                VALUES (:manifestId, :generatorId, :period, :declaredKg, :netKg, :errorRate, :method, :status, :detectedAt, :runId)
                ON DUPLICATE KEY UPDATE discrepancy_id = weighing_discrepancy.discrepancy_id""", rows.toArray(MapSqlParameterSource[]::new));
    }
}
