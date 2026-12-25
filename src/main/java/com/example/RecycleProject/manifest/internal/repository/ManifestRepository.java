package com.example.RecycleProject.manifest.internal.repository;

import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.manifest.internal.domain.Manifest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface ManifestRepository extends JpaRepository<Manifest, Long> {

    /** 관리자: 전체. id 내림차순 커서 (id < cursor). */
    @Query("""
            select m from Manifest m
            where (:status is null or m.status = :status) and m.id < :cursor
            order by m.id desc""")
    List<Manifest> findPage(@Param("status") ManifestStatus status, @Param("cursor") long cursor, Pageable pageable);

    /** 당사자: 내 회사가 배출 · 운반 · 처리 중 하나인 인계서만. */
    @Query("""
            select m from Manifest m
            where (m.emitterId = :companyId or m.transporterId = :companyId or m.processorId = :companyId)
              and (:status is null or m.status = :status) and m.id < :cursor
            order by m.id desc""")
    List<Manifest> findPageForCompany(@Param("companyId") Long companyId, @Param("status") ManifestStatus status,
                                      @Param("cursor") long cursor, Pageable pageable);

    /** 배차 대상: 상태(REQUESTED) · 처리 회사(null 이면 전체) · 수거일(null 이면 전체, 아니면 pickupDate 가 null 이거나 같은 날), id 오름차순. */
    @Query("""
            select m from Manifest m
            where m.status = :status and (:processorId is null or m.processorId = :processorId)
              and (:date is null or m.pickupDate is null or m.pickupDate = :date)
            order by m.id asc""")
    List<Manifest> findByStatusForProcessor(@Param("status") ManifestStatus status, @Param("processorId") Long processorId,
                                            @Param("date") LocalDate date);
}
