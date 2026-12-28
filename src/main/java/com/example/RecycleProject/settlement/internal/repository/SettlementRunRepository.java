package com.example.RecycleProject.settlement.internal.repository;

import com.example.RecycleProject.settlement.internal.dto.SettlementDTO.RunStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;

/** 기간별 실행 기록. 기간마다 1행이고, RUNNING 으로 바꾸는 데 성공한 요청만 잡을 돌린다. */
@Repository
@RequiredArgsConstructor
public class SettlementRunRepository {

    public enum Claim {
        FIRST, RERUN, BUSY
    }

    public record Run(String period, RunStatus status, int manifestCount, LocalDateTime startedAt, LocalDateTime finishedAt) {
    }

    private final JdbcTemplate jdbc;

    /**
     * 실행권 얻기. 검사와 변경이 한 문장이라 동시에 불러도 한 요청만 얻는다.
     * staleBefore 보다 먼저 시작한 RUNNING 은 앱이 도중에 꺼진 것으로 보고 넘겨받는다
     * (혹시 살아 있어도 원장 UNIQUE 가 같은 인계서의 두 번 정산을 막는다).
     */
    public Claim claim(YearMonth period, LocalDateTime startedAt, LocalDateTime staleBefore) {
        try {
            jdbc.update("INSERT INTO settlement_run (period, status, manifest_count, started_at) VALUES (?, 'RUNNING', 0, ?)",
                    period.toString(), startedAt);
            return Claim.FIRST;
        } catch (DuplicateKeyException e) {
            int claimed = jdbc.update("""
                    UPDATE settlement_run SET status = 'RUNNING', started_at = ?, finished_at = NULL
                    WHERE period = ? AND (status <> 'RUNNING' OR started_at < ?)""", startedAt, period.toString(), staleBefore);
            return claimed == 1 ? Claim.RERUN : Claim.BUSY;
        }
    }

    /** startedAt 이 같을 때만 끝낸다: 실행권을 넘겨준 옛 실행이 새 실행의 기록을 덮어쓰지 않는다. */
    public void finish(YearMonth period, LocalDateTime startedAt, RunStatus status, int manifestCount, LocalDateTime finishedAt) {
        jdbc.update("""
                UPDATE settlement_run SET status = ?, manifest_count = ?, finished_at = ?
                WHERE period = ? AND started_at = ? AND status = 'RUNNING'""",
                status.name(), manifestCount, finishedAt, period.toString(), startedAt);
    }

    public List<Run> findAll() {
        return jdbc.query("SELECT * FROM settlement_run ORDER BY period DESC", (rs, n) -> new Run(rs.getString("period"),
                RunStatus.valueOf(rs.getString("status")), rs.getInt("manifest_count"),
                rs.getObject("started_at", LocalDateTime.class), rs.getObject("finished_at", LocalDateTime.class)));
    }
}
