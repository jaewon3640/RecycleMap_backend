package com.example.RecycleProject.settlement.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.catalog.WasteTypeQueryPort;
import com.example.RecycleProject.catalog.WasteTypeView;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.company.CompanyRole;
import com.example.RecycleProject.settlement.internal.domain.Settlements;
import com.example.RecycleProject.settlement.internal.domain.UnitPrice;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO;
import com.example.RecycleProject.settlement.internal.repository.UnitPriceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 단가 조회 · 추가. 고치거나 지우는 기능은 없다 (바뀐 단가는 새 validFrom 으로). */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class UnitPriceService {

    private final UnitPriceRepository unitPriceRepository;
    private final WasteTypeQueryPort wasteTypeQueryPort;

    /** 관리자는 전체, 다른 역할은 자기 역할 단가만 (partyRole 인자 무시). */
    public List<SettlementDTO.PriceView> list(Long wasteTypeId, String partyRole, AuthenticatedActor actor) {
        CompanyRole role = actor.isAdmin() ? parseRole(partyRole) : companyRole(actor.role());
        List<UnitPrice> prices = unitPriceRepository.search(wasteTypeId, role);
        Map<Long, WasteTypeView> wasteTypes = wasteTypeQueryPort.findWasteTypes(
                prices.stream().map(UnitPrice::getWasteTypeId).collect(Collectors.toSet()));
        return prices.stream().map(p -> view(p, wasteTypes.get(p.getWasteTypeId()))).toList();
    }

    @Transactional
    public SettlementDTO.PriceView create(SettlementDTO.PriceRequest request) {
        WasteTypeView wasteType = wasteTypeQueryPort.findWasteType(request.wasteTypeId())
                .orElseThrow(() -> Settlements.invalid("wasteTypeId 가 없거나 존재하지 않는 폐기물 종류입니다."));
        if (request.partyRole() == null) throw Settlements.invalid("partyRole 은 필수입니다.");
        long price = Settlements.won(request.pricePerTon(), "pricePerTon");
        if (price < 0) throw Settlements.invalid("pricePerTon 은 음수일 수 없습니다.");
        if (request.validFrom() == null) throw Settlements.invalid("validFrom 은 필수입니다.");

        if (unitPriceRepository.existsByWasteTypeIdAndPartyRoleAndValidFrom(wasteType.id(), request.partyRole(), request.validFrom())) {
            throw new ApiException(ErrorCode.DUPLICATE_PRICE);
        }
        try {
            return view(unitPriceRepository.saveAndFlush(
                    UnitPrice.of(wasteType.id(), request.partyRole(), price, request.validFrom())), wasteType);
        } catch (DataIntegrityViolationException e) { // 안전망: uk_unit_price, 동시에 추가한 경우
            throw new ApiException(ErrorCode.DUPLICATE_PRICE);
        }
    }

    private static SettlementDTO.PriceView view(UnitPrice p, WasteTypeView wasteType) {
        return new SettlementDTO.PriceView(p.getId(), wasteType, p.getPartyRole(), p.getPricePerTon(), p.getValidFrom());
    }

    private static CompanyRole parseRole(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return CompanyRole.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw Settlements.invalid("partyRole 값 '" + value + "' 은(는) 유효하지 않습니다.");
        }
    }

    private static CompanyRole companyRole(Role role) {
        return switch (role) {
            case EMITTER_STAFF -> CompanyRole.EMITTER;
            case TRANSPORTER_STAFF -> CompanyRole.TRANSPORTER;
            case PROCESSOR_STAFF -> CompanyRole.PROCESSOR;
            default -> throw new ApiException(ErrorCode.ACCESS_DENIED);
        };
    }
}
