package com.example.RecycleProject.scale.internal.repository;

import com.example.RecycleProject.scale.internal.dto.ScaleDTO.ScaleStatus;
import com.example.RecycleProject.scale.internal.dto.ScaleDTO.ScaleView;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
@RequiredArgsConstructor
public class ScaleRepository {

    private final JdbcTemplate jdbc;

    /** processorId 가 null 이면 전체. */
    public List<ScaleView> findAll(Long processorId) {
        return jdbc.query("""
                SELECT scale_id, processor_id, name, status FROM scale
                WHERE ? IS NULL OR processor_id = ? ORDER BY processor_id, scale_id""",
                (rs, n) -> new ScaleView(rs.getLong(1), rs.getLong(2), rs.getString(3), ScaleStatus.valueOf(rs.getString(4))),
                processorId, processorId);
    }

    public boolean belongsTo(Long scaleId, long processorId) {
        return scaleId != null && !jdbc.queryForList("SELECT 1 FROM scale WHERE scale_id = ? AND processor_id = ?",
                Integer.class, scaleId, processorId).isEmpty();
    }
}
