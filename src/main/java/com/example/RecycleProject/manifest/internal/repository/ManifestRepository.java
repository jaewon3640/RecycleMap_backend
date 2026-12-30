package com.example.RecycleProject.manifest.internal.repository;

import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.manifest.ProcessedManifest;
import com.example.RecycleProject.manifest.WeighedManifest;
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

    /** 위와 같은 정보를 인계서 id 로 찾는다. PROCESSED 가 아닌 id 는 결과에 없다. */
    @Query("""
            select new com.example.RecycleProject.manifest.ProcessedManifest(
                m.id, m.emitterId, m.transporterId, m.processorId, m.wasteTypeId, w.netKg, h.at)
            from Manifest m
            join ManifestHistory h on h.manifestId = m.id and h.toStatus = com.example.RecycleProject.manifest.ManifestStatus.PROCESSED
                 and h.kind = com.example.RecycleProject.manifest.internal.domain.HistoryKind.TRANSITION
            join Weighing w on w.manifestId = m.id
            where m.id in :ids""")
    List<ProcessedManifest> findProcessedByIds(@Param("ids") Collection<Long> ids);

    /** 계근 대사 대상 (w6 §0): 계근이 [from, to) 에 있고 RECEIVED · PROCESSED, 신고량 > 0. id 오름차순. */
    @Query("""
            select new com.example.RecycleProject.manifest.WeighedManifest(m.id, m.emitterId, m.declaredKg, w.netKg, w.weighedAt)
            from Manifest m join Weighing w on w.manifestId = m.id
            where m.status in (com.example.RecycleProject.manifest.ManifestStatus.RECEIVED,
                               com.example.RecycleProject.manifest.ManifestStatus.PROCESSED)
              and m.declaredKg > 0 and w.weighedAt >= :from and w.weighedAt < :to and m.id > :afterId
            order by m.id asc""")
    List<WeighedManifest> findWeighedBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                             @Param("afterId") long afterId, Pageable pageable);

    /** 배출 회사들의 대사 대상 전체 이력: 계근 시각 오름차순, 같은 시각이면 id 순. */
    @Query("""
            select new com.example.RecycleProject.manifest.WeighedManifest(m.id, m.emitterId, m.declaredKg, w.netKg, w.weighedAt)
            from Manifest m join Weighing w on w.manifestId = m.id
            where m.emitterId in :emitterIds
              and m.status in (com.example.RecycleProject.manifest.ManifestStatus.RECEIVED,
                               com.example.RecycleProject.manifest.ManifestStatus.PROCESSED)
              and m.declaredKg > 0
            order by w.weighedAt asc, m.id asc""")
    List<WeighedManifest> findWeighedByEmitters(@Param("emitterIds") Collection<Long> emitterIds);

    /** 배출 회사별 대사 대상 건수: [회사 id, 건수]. */
    @Query("""
            select m.emitterId, count(m) from Manifest m join Weighing w on w.manifestId = m.id
            where m.status in (com.example.RecycleProject.manifest.ManifestStatus.RECEIVED,
                               com.example.RecycleProject.manifest.ManifestStatus.PROCESSED)
              and m.declaredKg > 0 and w.weighedAt >= :from and w.weighedAt < :to
            group by m.emitterId""")
    List<Object[]> countWeighedByEmitter(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 위와 같지만 기간 없이 전체 이력: [회사 id, 건수]. */
    @Query("""
            select m.emitterId, count(m) from Manifest m join Weighing w on w.manifestId = m.id
            where m.emitterId in :emitterIds
              and m.status in (com.example.RecycleProject.manifest.ManifestStatus.RECEIVED,
                               com.example.RecycleProject.manifest.ManifestStatus.PROCESSED)
              and m.declaredKg > 0
            group by m.emitterId""")
    List<Object[]> countWeighedByEmitters(@Param("emitterIds") Collection<Long> emitterIds);
}
