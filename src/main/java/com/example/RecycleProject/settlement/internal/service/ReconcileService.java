package com.example.RecycleProject.settlement.internal.service;

import com.example.RecycleProject.settlement.internal.dto.SettlementDTO;
import com.example.RecycleProject.settlement.internal.repository.BalanceRepository;
import com.example.RecycleProject.settlement.internal.repository.BalanceRepository.Difference;
import com.example.RecycleProject.settlement.internal.repository.LedgerRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Set;

/** 대사: 원장 합 ≠ 스냅샷인 회사를 찾아 원장 기준으로 스냅샷을 고친다. */
@Slf4j
@Service
public class ReconcileService {

    private final BalanceRepository balanceRepository;
    private final LedgerRepository ledgerRepository;
    private final TransactionTemplate tx;

    public ReconcileService(BalanceRepository balanceRepository, LedgerRepository ledgerRepository, PlatformTransactionManager transactionManager) {
        this.balanceRepository = balanceRepository;
        this.ledgerRepository = ledgerRepository;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED); // 잠금 뒤의 합계는 최신이어야 한다 (MoneyService 와 같은 이유)
    }

    public SettlementDTO.ReconcileResult reconcile() {
        int checked = balanceRepository.countCompanies();
        List<SettlementDTO.Mismatch> mismatches = balanceRepository.findDifferences().stream().map(this::fix).toList();
        return new SettlementDTO.ReconcileResult(checked, mismatches);
    }

    /** 찾은 뒤 고치기 전에 지급이 끼어들 수 있으므로, 잠근 다음 원장 합을 다시 구해 그 값으로 고친다. 회사마다 짧은 트랜잭션. */
    private SettlementDTO.Mismatch fix(Difference found) {
        tx.executeWithoutResult(s -> {
            balanceRepository.lock(Set.of(found.companyId()));
            balanceRepository.overwrite(found.companyId(), ledgerRepository.sum(found.companyId()));
        });
        log.warn("[대사] 회사 {} 원장 합 {} ≠ 스냅샷 {} → 원장 기준으로 수정", found.companyId(), found.ledgerSum(), found.snapshot());
        return new SettlementDTO.Mismatch(found.companyId(), found.ledgerSum(), found.snapshot(), true);
    }
}
