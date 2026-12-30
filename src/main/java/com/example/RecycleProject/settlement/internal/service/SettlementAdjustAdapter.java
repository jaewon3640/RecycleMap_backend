package com.example.RecycleProject.settlement.internal.service;

import com.example.RecycleProject.company.CompanyRole;
import com.example.RecycleProject.manifest.ManifestSettlementPort;
import com.example.RecycleProject.manifest.ProcessedManifest;
import com.example.RecycleProject.settlement.SettledCharge;
import com.example.RecycleProject.settlement.SettlementAdjustPort;
import com.example.RecycleProject.settlement.internal.domain.Settlements;
import com.example.RecycleProject.settlement.internal.domain.UnitPrice;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO;
import com.example.RecycleProject.settlement.internal.repository.LedgerRepository;
import com.example.RecycleProject.settlement.internal.repository.LedgerRepository.Charge;
import com.example.RecycleProject.settlement.internal.repository.UnitPriceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** {@link SettlementAdjustPort} 구현. */
@Service
@RequiredArgsConstructor
class SettlementAdjustAdapter implements SettlementAdjustPort {

    private final LedgerRepository ledgerRepository;
    private final UnitPriceRepository unitPriceRepository;
    private final ManifestSettlementPort manifestPort;
    private final MoneyService moneyService;

    @Override
    @Transactional(readOnly = true)
    public Map<Long, SettledCharge> findCharges(Collection<Long> manifestIds) {
        List<Charge> charges = ledgerRepository.findCharges(manifestIds);
        Map<Long, ProcessedManifest> manifests = manifestPort.findProcessed(charges.stream().map(Charge::manifestId).toList()).stream()
                .collect(Collectors.toMap(ProcessedManifest::id, Function.identity()));
        List<UnitPrice> prices = unitPriceRepository.findByPartyRoleAndWasteTypeIdInOrderByValidFromDesc(CompanyRole.EMITTER,
                manifests.values().stream().map(ProcessedManifest::wasteTypeId).collect(Collectors.toSet()));
        Map<Long, SettledCharge> result = new HashMap<>();
        for (Charge charge : charges) {
            ProcessedManifest m = manifests.get(charge.manifestId());
            result.put(m.id(), new SettledCharge(m.id(), m.emitterId(), charge.period(), m.netKg(), usedPrice(charge, m, prices)));
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, YearMonth> findExpectedPeriods(Collection<Long> manifestIds) {
        return manifestPort.findProcessed(manifestIds).stream()
                .collect(Collectors.toMap(ProcessedManifest::id, m -> YearMonth.from(m.processedAt())));
    }

    /**
     * 정산에 쓴 단가. 원장에는 금액만 있고, 정산한 뒤에 과거 적용일의 단가가 추가될 수도 있다.
     * 그래서 처리일에 유효한 단가 중 원장 금액이 그대로 나오는 가장 최근 것을 고른다. 없으면 원장 금액에서 거꾸로 구한다.
     */
    private static BigDecimal usedPrice(Charge charge, ProcessedManifest m, List<UnitPrice> latestFirst) {
        return latestFirst.stream()
                .filter(p -> p.getWasteTypeId().equals(m.wasteTypeId()) && !p.getValidFrom().isAfter(m.processedAt().toLocalDate()))
                .filter(p -> Settlements.amount(m.netKg(), p.getPricePerTon()) == charge.amount())
                .findFirst().map(p -> BigDecimal.valueOf(p.getPricePerTon()))
                .orElseGet(() -> BigDecimal.valueOf(charge.amount()).multiply(BigDecimal.valueOf(1000)).divide(m.netKg(), 6, RoundingMode.HALF_UP));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Long adjust(String idempotencyKey, Long companyId, long amount, YearMonth period, String memo) {
        return moneyService.adjust(idempotencyKey, new SettlementDTO.AdjustRequest(companyId, BigDecimal.valueOf(amount), period.toString(), memo))
                .body().ledgerIds().get(0);
    }
}
