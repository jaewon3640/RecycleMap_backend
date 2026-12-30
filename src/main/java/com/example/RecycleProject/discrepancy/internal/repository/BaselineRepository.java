package com.example.RecycleProject.discrepancy.internal.repository;

import com.example.RecycleProject.discrepancy.internal.judgement.Baseline;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

/** 배출자별 기준선. 대사 잡이 다시 계산할 때마다 덮어쓴다. */
@Repository
@RequiredArgsConstructor
public class BaselineRepository {

    private final JdbcTemplate jdbc;

    /** baseline 이 null(기준 건수 부족)이면 전에 저장한 행을 지운다 — 반려로 대상이 줄어든 경우. */
    public void save(long generatorId, Baseline baseline, LocalDateTime computedAt) {
        if (baseline == null) {
            jdbc.update("DELETE FROM spc_baseline WHERE generator_id = ?", generatorId);
            return;
        }
        jdbc.update("""
                INSERT INTO spc_baseline (generator_id, baseline_n, center_line, mr_bar, sigma, ucl, lcl, computed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?) AS v
                ON DUPLICATE KEY UPDATE baseline_n = v.baseline_n, center_line = v.center_line, mr_bar = v.mr_bar,
                                        sigma = v.sigma, ucl = v.ucl, lcl = v.lcl, computed_at = v.computed_at""",
                generatorId, baseline.n(), baseline.centerLine(), baseline.mrBar(), baseline.sigma(), baseline.ucl(), baseline.lcl(), computedAt);
    }
}
