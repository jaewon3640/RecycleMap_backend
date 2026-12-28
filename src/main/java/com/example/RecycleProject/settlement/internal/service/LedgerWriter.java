package com.example.RecycleProject.settlement.internal.service;

import com.example.RecycleProject.settlement.internal.domain.NewLedgerEntry;
import com.example.RecycleProject.settlement.internal.repository.BalanceRepository;
import com.example.RecycleProject.settlement.internal.repository.LedgerRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 원장에 쓰는 유일한 통로 (정산 잡 · 지급 · 입금 · 조정). 순서: 회사 잔액 행 잠금 → 원장 INSERT → 스냅샷 더하기.
 * 셋이 호출한 쪽의 한 트랜잭션이라 원장과 스냅샷은 함께 커밋되고 함께 롤백된다.
 */
@Component
@RequiredArgsConstructor
public class LedgerWriter {

    private final LedgerRepository ledgerRepository;
    private final BalanceRepository balanceRepository;

    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> append(List<NewLedgerEntry> entries) {
        if (entries.isEmpty()) return List.of();
        Map<Long, Long> deltas = entries.stream().collect(Collectors.groupingBy(NewLedgerEntry::companyId, TreeMap::new,
                Collectors.summingLong(NewLedgerEntry::amount)));
        balanceRepository.lock(deltas.keySet());
        List<Long> ids = ledgerRepository.insertAll(entries);
        deltas.forEach(balanceRepository::add);
        return ids;
    }
}
