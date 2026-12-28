package com.example.RecycleProject.discrepancy.internal.repository;

import com.example.RecycleProject.discrepancy.internal.domain.Claim;
import com.example.RecycleProject.discrepancy.internal.domain.ClaimStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ClaimRepository extends JpaRepository<Claim, Long> {

    /** 최신 먼저. generatorId · status 가 null 이면 전체. */
    @Query("""
            select c from Claim c
            where (:generatorId is null or c.generatorId = :generatorId) and (:status is null or c.status = :status)
            order by c.id desc""")
    Page<Claim> findPage(@Param("generatorId") Long generatorId, @Param("status") ClaimStatus status, Pageable pageable);

    /** 인계서의 불일치 행이 여러 개(방식마다 1행)여도 열린 클레임은 인계서당 하나다 (계약 §4b-4). */
    @Query(nativeQuery = true, value = """
            SELECT COUNT(*) FROM claim c JOIN weighing_discrepancy d ON d.discrepancy_id = c.discrepancy_id
            WHERE d.manifest_id = :manifestId AND c.status = 'OPEN'""")
    long countOpenByManifest(@Param("manifestId") long manifestId);
}
