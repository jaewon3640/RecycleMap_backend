package com.example.RecycleProject.manifest.internal.repository;

import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.manifest.ProcessedManifest;
import com.example.RecycleProject.manifest.internal.domain.Manifest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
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

    List<Manifest> findByStatusAndProcessorIdInOrderByIdAsc(ManifestStatus status, Collection<Long> processorIds);

    @Query("select m.id from Manifest m where m.status = :status and m.processorId = :processorId and m.transporterId = :transporterId order by m.id")
    List<Long> findIdsByParties(@Param("status") ManifestStatus status, @Param("processorId") Long processorId,
                                @Param("transporterId") Long transporterId);

    /**
     * 정산 대상: PROCESSED 가 된 시각(이력)이 [from, to) 인 인계서 + 계근 순중량, id 오름차순.
     * 경고 행(kind = WARNING)도 to = PROCESSED 일 수 있으므로 전이 행만 본다. 안 그러면 늦은 계근이 온 인계서가 두 번 정산된다.
     */
    @Query("""
            select new com.example.RecycleProject.manifest.ProcessedManifest(
                m.id, m.emitterId, m.transporterId, m.processorId, m.wasteTypeId, w.netKg, h.at)
            from Manifest m
            join ManifestHistory h on h.manifestId = m.id and h.toStatus = com.example.RecycleProject.manifest.ManifestStatus.PROCESSED
                 and h.kind = com.example.RecycleProject.manifest.internal.domain.HistoryKind.TRANSITION
            join Weighing w on w.manifestId = m.id
            where m.status = com.example.RecycleProject.manifest.ManifestStatus.PROCESSED
              and h.at >= :from and h.at < :to and m.id > :afterId
            order by m.id asc""")
    List<ProcessedManifest> findProcessedBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                                 @Param("afterId") long afterId, Pageable pageable);
}
