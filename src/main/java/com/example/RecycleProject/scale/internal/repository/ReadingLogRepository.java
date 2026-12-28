package com.example.RecycleProject.scale.internal.repository;

import com.example.RecycleProject.scale.internal.domain.PendingReason;
import com.example.RecycleProject.scale.internal.domain.PendingStatus;
import com.example.RecycleProject.scale.internal.domain.Reading;
import com.example.RecycleProject.scale.internal.domain.ReadingResult;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

/** 수신 기록 (reading_log). 추가만 한다: 받을 때마다 한 줄, 중복도 남긴다 (§5b-1). */
@Repository
@RequiredArgsConstructor
public class ReadingLogRepository {

    public record Row(long id, String messageId, Long scaleId, String plate, BigDecimal netKg, LocalDateTime measuredAt,
                      LocalDateTime receivedAt, ReadingResult result, List<Long> manifestIds, Long pendingId,
                      PendingStatus pendingStatus, PendingReason reason) {
    }

    private static final RowMapper<Row> ROW = (rs, n) -> new Row(rs.getLong("reading_log_id"), rs.getString("message_id"),
            rs.getObject("scale_id", Long.class), rs.getString("plate"), rs.getBigDecimal("net_kg"),
            rs.getObject("measured_at", LocalDateTime.class), rs.getObject("received_at", LocalDateTime.class),
            ReadingResult.valueOf(rs.getString("result")), ids(rs.getString("manifest_ids")), rs.getObject("pending_id", Long.class),
            rs.getString("status") == null ? null : PendingStatus.valueOf(rs.getString("status")),
            rs.getString("reason") == null ? null : PendingReason.valueOf(rs.getString("reason")));

    private final JdbcTemplate jdbc;

    public void insert(Reading r, ReadingResult result, List<Long> manifestIds, Long pendingId) {
        jdbc.update("""
                INSERT INTO reading_log (message_id, processor_id, scale_id, plate, net_kg, measured_at, received_at, result, manifest_ids, pending_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", r.messageId(), r.processorId(), r.scaleId(), r.plate(), r.netKg(),
                r.measuredAt(), r.receivedAt(), result.name(), manifestIds.toString(), pendingId); // [1, 2] = JSON 배열
    }

    /** 최신순. 보류 상태 · 사유는 PENDING 행에만 붙인다 (중복 수신 행은 null, §5d-7). */
    public List<Row> findPage(long processorId, Long scaleId, ReadingResult result, long cursor, int limit) {
        String resultName = result == null ? null : result.name();
        return jdbc.query("""
                SELECT l.*, p.status, p.reason FROM reading_log l
                LEFT JOIN pending_reading p ON p.pending_id = l.pending_id AND l.result = 'PENDING'
                WHERE l.processor_id = ? AND l.reading_log_id < ? AND (? IS NULL OR l.scale_id = ?) AND (? IS NULL OR l.result = ?)
                ORDER BY l.reading_log_id DESC LIMIT ?""", ROW, processorId, cursor, scaleId, scaleId, resultName, resultName, limit);
    }

    private static List<Long> ids(String json) {
        String inner = json.substring(1, json.length() - 1).strip();
        return inner.isEmpty() ? List.of() : Arrays.stream(inner.split(",")).map(s -> Long.valueOf(s.strip())).toList();
    }
}
