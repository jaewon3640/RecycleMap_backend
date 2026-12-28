package com.example.RecycleProject.scale.internal.repository;

import com.example.RecycleProject.scale.internal.domain.PendingReading;
import com.example.RecycleProject.scale.internal.domain.PendingReason;
import com.example.RecycleProject.scale.internal.domain.PendingStatus;
import com.example.RecycleProject.scale.internal.domain.Reading;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 보류 큐 (pending_reading, pending_reading_resolution). */
@Repository
@RequiredArgsConstructor
public class PendingReadingRepository {

    private static final RowMapper<PendingReading> ROW = (rs, n) -> new PendingReading(rs.getLong("pending_id"),
            rs.getString("message_id"), rs.getLong("processor_id"), rs.getObject("scale_id", Long.class), rs.getString("plate"),
            rs.getBigDecimal("gross_kg"), rs.getBigDecimal("tare_kg"), rs.getObject("measured_at", LocalDateTime.class),
            PendingReason.valueOf(rs.getString("reason")), rs.getString("raw_payload"), PendingStatus.valueOf(rs.getString("status")),
            rs.getString("memo"), rs.getObject("resolved_by", Long.class), rs.getObject("resolved_at", LocalDateTime.class),
            rs.getObject("created_at", LocalDateTime.class));

    private final NamedParameterJdbcTemplate named;

    public Long insert(Reading r, PendingReason reason) {
        jdbc().update("""
                INSERT INTO pending_reading (message_id, processor_id, scale_id, plate, gross_kg, tare_kg, measured_at, reason, raw_payload, status, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?)""", r.messageId(), r.processorId(), r.scaleId(), r.plate(),
                r.grossKg(), r.tareKg(), r.measuredAt(), reason.name(), r.raw(), r.receivedAt());
        return findIdByMessage(r.messageId());
    }

    public Long findIdByMessage(String messageId) {
        return jdbc().queryForList("SELECT pending_id FROM pending_reading WHERE message_id = ?", Long.class, messageId)
                .stream().findFirst().orElse(null);
    }

    public Optional<PendingReading> find(Long id) {
        return jdbc().query("SELECT * FROM pending_reading WHERE pending_id = ?", ROW, id).stream().findFirst();
    }

    /** 최신순. processorId · reason 이 null 이면 전체. */
    public List<PendingReading> findPage(Long processorId, PendingStatus status, PendingReason reason, long cursor, int limit) {
        String reasonName = reason == null ? null : reason.name();
        return jdbc().query("""
                SELECT * FROM pending_reading
                WHERE pending_id < ? AND status = ? AND (? IS NULL OR processor_id = ?) AND (? IS NULL OR reason = ?)
                ORDER BY pending_id DESC LIMIT ?""", ROW, cursor, status.name(), processorId, processorId, reasonName, reasonName, limit);
    }

    /** PENDING 일 때만 끝낸다. 동시에 둘이 끝내려 하면 한쪽은 0 행 → false. */
    public boolean close(Long id, PendingStatus to, String memo, Long userId, LocalDateTime at) {
        return jdbc().update("""
                UPDATE pending_reading SET status = ?, memo = ?, resolved_by = ?, resolved_at = ?
                WHERE pending_id = ? AND status = 'PENDING'""", to.name(), memo, userId, at, id) == 1;
    }

    public void saveResolution(Long pendingId, List<Long> manifestIds) {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < manifestIds.size(); i++) rows.add(new Object[]{pendingId, manifestIds.get(i), i + 1});
        jdbc().batchUpdate("INSERT INTO pending_reading_resolution (pending_id, manifest_id, seq) VALUES (?, ?, ?)", rows);
    }

    /** 보류 건 → 매칭한 인계서 (요청 순서). 매칭하지 않은 건은 결과에 없다. */
    public Map<Long, List<Long>> findResolutions(Collection<Long> pendingIds) {
        Map<Long, List<Long>> result = new HashMap<>();
        if (pendingIds.isEmpty()) return result;
        named.query("SELECT pending_id, manifest_id FROM pending_reading_resolution WHERE pending_id IN (:ids) ORDER BY pending_id, seq",
                new MapSqlParameterSource("ids", pendingIds), rs -> {
                    result.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getLong(2));
                });
        return result;
    }

    private JdbcTemplate jdbc() {
        return named.getJdbcTemplate();
    }
}
