package com.example.RecycleProject.outbox.internal.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class OutboxRepository {

    public record Row(long id, String aggregateType, long aggregateId, String eventType, String payload) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public void insert(String aggregateType, long aggregateId, String eventType, String payload, LocalDateTime createdAt) {
        jdbc.update("""
                INSERT INTO outbox (aggregate_type, aggregate_id, event_type, payload, created_at)
                VALUES (:aggregateType, :aggregateId, :eventType, :payload, :createdAt)""",
                new MapSqlParameterSource("aggregateType", aggregateType).addValue("aggregateId", aggregateId)
                        .addValue("eventType", eventType).addValue("payload", payload).addValue("createdAt", createdAt));
    }

    /** 아직 발행하지 않은 행을 id 순으로 잠근다. 다른 인스턴스가 잠근 행은 기다리지 않고 건너뛴다. */
    public List<Row> lockUnpublished(int limit) {
        return jdbc.query("""
                SELECT id, aggregate_type, aggregate_id, event_type, payload FROM outbox
                WHERE published_at IS NULL ORDER BY id LIMIT :limit FOR UPDATE SKIP LOCKED""",
                new MapSqlParameterSource("limit", limit),
                (rs, n) -> new Row(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5)));
    }

    public void markPublished(Collection<Long> ids, LocalDateTime at) {
        if (ids.isEmpty()) return;
        jdbc.update("UPDATE outbox SET published_at = :at WHERE id IN (:ids)", new MapSqlParameterSource("at", at).addValue("ids", ids));
    }

    /** 미발행 행은 published_at 이 NULL 이라 비교가 참이 되지 않는다. */
    public int deletePublishedBefore(LocalDateTime before, int limit) {
        return jdbc.update("DELETE FROM outbox WHERE published_at < :before ORDER BY published_at, id LIMIT :limit",
                new MapSqlParameterSource("before", before).addValue("limit", limit));
    }
}
