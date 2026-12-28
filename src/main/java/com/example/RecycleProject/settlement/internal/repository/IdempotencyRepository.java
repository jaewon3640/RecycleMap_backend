package com.example.RecycleProject.settlement.internal.repository;

import com.example.RecycleProject.settlement.internal.domain.Settlements;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/** 멱등 기록. 성공 응답만, 원장과 같은 트랜잭션에서 남긴다 (계약 §2b-1). */
@Repository
@RequiredArgsConstructor
public class IdempotencyRepository {

    public record Saved(String requestHash, int responseStatus, String responseBody) {
    }

    private final JdbcTemplate jdbc;

    public Optional<Saved> find(String key) {
        return jdbc.query("SELECT request_hash, response_status, response_body FROM idempotency_record WHERE idempotency_key = ?",
                (rs, n) -> new Saved(rs.getString(1), rs.getInt(2), rs.getString(3)), key).stream().findFirst();
    }

    public void save(String key, String requestHash, int responseStatus, String responseBody) {
        jdbc.update("""
                INSERT INTO idempotency_record (idempotency_key, request_hash, response_status, response_body, created_at)
                VALUES (?, ?, ?, ?, ?)""", key, requestHash, responseStatus, responseBody, Settlements.now());
    }
}
