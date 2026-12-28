package com.example.RecycleProject.settlement.internal.domain;

import com.example.RecycleProject.company.CompanyRole;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

import java.time.LocalDate;

/** 톤당 단가. 고치지 않고 새 validFrom 으로 추가한다 (@Immutable: Hibernate 가 UPDATE 하지 않는다). */
@Entity
@Immutable
@Table(name = "unit_price")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UnitPrice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "unit_price_id")
    private Long id;

    @Column(name = "waste_type_id", nullable = false)
    private Long wasteTypeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "party_role", nullable = false)
    private CompanyRole partyRole;

    @Column(name = "price_per_ton", nullable = false)
    private long pricePerTon;

    @Column(name = "valid_from", nullable = false)
    private LocalDate validFrom;

    public static UnitPrice of(Long wasteTypeId, CompanyRole partyRole, long pricePerTon, LocalDate validFrom) {
        UnitPrice p = new UnitPrice();
        p.wasteTypeId = wasteTypeId;
        p.partyRole = partyRole;
        p.pricePerTon = pricePerTon;
        p.validFrom = validFrom;
        return p;
    }
}
