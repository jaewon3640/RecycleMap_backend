package com.example.RecycleProject.settlement.internal.repository;

import com.example.RecycleProject.company.CompanyRole;
import com.example.RecycleProject.settlement.internal.domain.UnitPrice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

public interface UnitPriceRepository extends JpaRepository<UnitPrice, Long> {

    /** 종류 · 역할(null 이면 전체), 같은 단가 키 안에서는 최신 적용일 먼저. */
    @Query("""
            select p from UnitPrice p
            where (:wasteTypeId is null or p.wasteTypeId = :wasteTypeId) and (:partyRole is null or p.partyRole = :partyRole)
            order by p.wasteTypeId asc, p.partyRole asc, p.validFrom desc""")
    List<UnitPrice> search(@Param("wasteTypeId") Long wasteTypeId, @Param("partyRole") CompanyRole partyRole);

    boolean existsByWasteTypeIdAndPartyRoleAndValidFrom(Long wasteTypeId, CompanyRole partyRole, LocalDate validFrom);

    List<UnitPrice> findByValidFromLessThanEqual(LocalDate date);

    /** 최신 적용일 먼저. */
    List<UnitPrice> findByPartyRoleAndWasteTypeIdInOrderByValidFromDesc(CompanyRole partyRole, Collection<Long> wasteTypeIds);
}
