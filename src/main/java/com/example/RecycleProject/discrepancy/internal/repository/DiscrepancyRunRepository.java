package com.example.RecycleProject.discrepancy.internal.repository;

import com.example.RecycleProject.discrepancy.internal.domain.RunStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

/** 대사 실행 기록. 실행마다 1행이고, 같은 달의 RUNNING 은 UNIQUE(running_period) 가 하나로 막는다. */
@Repository
@RequiredArgsConstructor
public class DiscrepancyRunRepository {

    public record Run(long id, String period, RunStatus status, BigDecimal tolerance, int baselineN, int manifestCount,
                      int discrepancyCount, LocalDateTime startedAt, LocalDateTime finishedAt) {
    }

    private final JdbcTemplate jdbc;

    /**
     * 실행권 얻기: RUNNING 행을 넣는 데 성공한 요청만 잡을 돌린다. 이미 있으면 비어 있다.
     * staleBefore 보다 먼저 시작한 RUNNING 은 앱이 도중에 꺼진 것으로 보고 FAILED 로 닫은 뒤 새로 시작한다
     * (혹시 살아 있어도 UNIQUE(manifest_id, method) 가 같은 불일치의 두 번 기록을 막는다).
     */
    public Optional<Long> start(YearMonth period, BigDecimal tolerance, int baselineN, LocalDateTime startedAt, LocalDateTime staleBefore) {
        jdbc.update("UPDATE discrepancy_run SET status = 'FAILED', finished_at = ? WHERE running_period = ? AND started_at < ?",
                startedAt, period.toString(), staleBefore);
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        try {
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO discrepancy_run (period, status, tolerance, baseline_n, manifest_count, discrepancy_count, started_at)
                        VALUES (?, 'RUNNING', ?, ?, 0, 0, ?)""", Statement.RETURN_GENERATED_KEYS);
                ps.setString(1, period.toString());
                ps.setBigDecimal(2, tolerance);
                ps.setInt(3, baselineN);
                ps.setObject(4, startedAt);
                return ps;
            }, key);
        } catch (DuplicateKeyException e) {
            return Optional.empty();
        }
        return Optional.of(key.getKey().longValue());
    }

    public boolean existsBefore(YearMonth period, long runId) {
        return jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM discrepancy_run WHERE period = ? AND run_id < ?)",
                Boolean.class, period.toString(), runId);
    }

    /** RUNNING 일 때만 끝낸다: 실행권을 넘겨준 옛 실행이 자기 기록을 COMPLETED 로 되살리지 않는다. */
    public void finish(long runId, RunStatus status, int manifestCount, int discrepancyCount, LocalDateTime finishedAt) {
        jdbc.update("""
                UPDATE discrepancy_run SET status = ?, manifest_count = ?, discrepancy_count = ?, finished_at = ?
                WHERE run_id = ? AND status = 'RUNNING'""", status.name(), manifestCount, discrepancyCount, finishedAt, runId);
    }

    /** 최신 먼저. period 가 null 이면 전체. */
    public List<Run> findAll(YearMonth period) {
        String where = period == null ? "" : " WHERE period = ?";
        Object[] args = period == null ? new Object[0] : new Object[]{period.toString()};
        return jdbc.query("SELECT * FROM discrepancy_run" + where + " ORDER BY run_id DESC", (rs, n) -> new Run(rs.getLong("run_id"),
                rs.getString("period"), RunStatus.valueOf(rs.getString("status")), rs.getBigDecimal("tolerance"), rs.getInt("baseline_n"),
                rs.getInt("manifest_count"), rs.getInt("discrepancy_count"),
                rs.getObject("started_at", LocalDateTime.class), rs.getObject("finished_at", LocalDateTime.class)), args);
    }
}
