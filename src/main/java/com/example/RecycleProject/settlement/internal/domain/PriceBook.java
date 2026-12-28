package com.example.RecycleProject.settlement.internal.domain;

import com.example.RecycleProject.company.CompanyRole;
import com.example.RecycleProject.manifest.ProcessedManifest;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;

/** 단가표: 처리일 이전(당일 포함)에 시작한 단가 중 가장 최근 것을 고른다 (계약 §1). */
public class PriceBook {

    private record Key(Long wasteTypeId, CompanyRole role) {
    }

    private final Map<Key, NavigableMap<LocalDate, Long>> prices = new HashMap<>();

    public PriceBook(Collection<UnitPrice> unitPrices) {
        for (UnitPrice p : unitPrices) {
            prices.computeIfAbsent(new Key(p.getWasteTypeId(), p.getPartyRole()), k -> new TreeMap<>())
                    .put(p.getValidFrom(), p.getPricePerTon());
        }
    }

    public Optional<Long> priceOn(Long wasteTypeId, CompanyRole role, LocalDate date) {
        NavigableMap<LocalDate, Long> byDate = prices.get(new Key(wasteTypeId, role));
        return Optional.ofNullable(byDate == null ? null : byDate.floorEntry(date)).map(Map.Entry::getValue);
    }

    /** 인계서 1건 → 원장 3행 (배출 CHARGE +, 운반 · 처리 PAYABLE -). 단가가 하나라도 없으면 비어 있다 (일부만 정산하지 않는다). */
    public Optional<List<NewLedgerEntry>> settle(ProcessedManifest m, YearMonth period) {
        LocalDate date = m.processedAt().toLocalDate();
        Optional<Long> emitter = priceOn(m.wasteTypeId(), CompanyRole.EMITTER, date);
        Optional<Long> transporter = priceOn(m.wasteTypeId(), CompanyRole.TRANSPORTER, date);
        Optional<Long> processor = priceOn(m.wasteTypeId(), CompanyRole.PROCESSOR, date);
        if (emitter.isEmpty() || transporter.isEmpty() || processor.isEmpty()) return Optional.empty();
        return Optional.of(List.of(
                NewLedgerEntry.settled(m.emitterId(), LedgerType.CHARGE, Settlements.amount(m.netKg(), emitter.get()), m.id(), period),
                NewLedgerEntry.settled(m.transporterId(), LedgerType.PAYABLE, -Settlements.amount(m.netKg(), transporter.get()), m.id(), period),
                NewLedgerEntry.settled(m.processorId(), LedgerType.PAYABLE, -Settlements.amount(m.netKg(), processor.get()), m.id(), period)));
    }
}
