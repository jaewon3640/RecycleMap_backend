package com.example.RecycleProject.settlement.internal.service;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.company.CompanyQueryPort;
import com.example.RecycleProject.company.CompanyRole;
import com.example.RecycleProject.company.CompanyView;
import com.example.RecycleProject.settlement.internal.domain.LedgerType;
import com.example.RecycleProject.settlement.internal.domain.NewLedgerEntry;
import com.example.RecycleProject.settlement.internal.domain.Settlements;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO;
import com.example.RecycleProject.settlement.internal.repository.BalanceRepository;
import com.example.RecycleProject.settlement.internal.repository.IdempotencyRepository;
import com.example.RecycleProject.settlement.internal.repository.LedgerRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 돈이 움직이는 쓰기: 지급(PAYMENT) · 입금(RECEIPT) · 조정(ADJUST). 모두 Idempotency-Key 로 멱등이다.
 * <pre>
 * 400 검사 → [트랜잭션] 회사 잔액 행 잠금 → 멱등 기록 확인 → OVERPAYMENT 검사 → 원장 + 스냅샷 → 멱등 기록 저장
 * </pre>
 * 같은 키의 두 요청이 동시에 오면 본문이 같으니 잠그는 회사도 같다. 늦은 쪽은 잠금에서 기다렸다가 앞선 쪽의 기록을 보고 재응답한다.
 * 본문이 달라 서로 다른 회사를 잠갔다면 멱등 기록의 PK 가 한쪽을 막고, 그쪽은 롤백 뒤 다시 돌아 IDEMPOTENCY_KEY_REUSED 가 된다.
 */
@Service
public class MoneyService {

    /** 응답 상태까지 멱등 기록에서 되살린다 (지급 · 입금 200, 조정 201). */
    public record Outcome(int status, SettlementDTO.WriteResult body) {
    }

    private static final int MAX_KEY = 100;
    private static final int MAX_ATTEMPTS = 3;
    private static final Set<CompanyRole> PAYEES = Set.of(CompanyRole.TRANSPORTER, CompanyRole.PROCESSOR);
    private static final Set<CompanyRole> PAYERS = Set.of(CompanyRole.EMITTER);

    private final CompanyQueryPort companyQueryPort;
    private final LedgerRepository ledgerRepository;
    private final BalanceRepository balanceRepository;
    private final IdempotencyRepository idempotencyRepository;
    private final LedgerWriter ledgerWriter;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate tx;

    public MoneyService(CompanyQueryPort companyQueryPort, LedgerRepository ledgerRepository, BalanceRepository balanceRepository,
                        IdempotencyRepository idempotencyRepository, LedgerWriter ledgerWriter, ObjectMapper objectMapper,
                        PlatformTransactionManager transactionManager) {
        this.companyQueryPort = companyQueryPort;
        this.ledgerRepository = ledgerRepository;
        this.balanceRepository = balanceRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.ledgerWriter = ledgerWriter;
        this.objectMapper = objectMapper;
        this.tx = new TransactionTemplate(transactionManager);
        // 잠금을 얻은 뒤의 SELECT 는 앞선 요청이 방금 커밋한 행을 봐야 한다 (REPEATABLE READ 는 옛 시점을 볼 수 있다)
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 지급: 줄 돈이 있는 운반 · 처리 회사에 돈을 보냈다 (원장 +). */
    public Outcome pay(String periodParam, String key, SettlementDTO.MoneyRequest request) {
        return transfer(LedgerType.PAYMENT, PAYEES, periodParam, key, request);
    }

    /** 입금: 낼 돈이 있는 배출 회사가 돈을 냈다 (원장 -). */
    public Outcome receive(String periodParam, String key, SettlementDTO.MoneyRequest request) {
        return transfer(LedgerType.RECEIPT, PAYERS, periodParam, key, request);
    }

    public Outcome adjust(String key, SettlementDTO.AdjustRequest request) {
        checkKey(key);
        YearMonth period = Settlements.period(request.period(), "period");
        requireCompanies(List.of(Optional.ofNullable(request.companyId()).orElseThrow(() -> Settlements.invalid("companyId 는 필수입니다."))),
                Set.of(CompanyRole.values()));
        long amount = Settlements.won(request.amount(), "amount");
        if (amount == 0) throw Settlements.invalid("amount 는 0일 수 없습니다.");
        if (request.memo() == null || request.memo().isBlank()) throw Settlements.invalid("memo 는 필수입니다.");
        return write(key, 201, List.of(new NewLedgerEntry(request.companyId(), LedgerType.ADJUST, amount, null, period,
                Settlements.memo(request.memo()), key + "#0")));
    }

    private Outcome transfer(LedgerType type, Set<CompanyRole> roles, String periodParam, String key, SettlementDTO.MoneyRequest request) {
        checkKey(key);
        YearMonth period = Settlements.period(periodParam, "period");
        List<SettlementDTO.MoneyItem> items = request.items();
        if (items == null || items.isEmpty()) throw Settlements.invalid("items 는 비어 있을 수 없습니다.");
        List<NewLedgerEntry> entries = new ArrayList<>();
        for (SettlementDTO.MoneyItem item : items) {
            if (item == null || item.companyId() == null) throw Settlements.invalid("companyId 는 필수입니다.");
            long amount = Settlements.won(item.amount(), "amount");
            if (amount <= 0) throw Settlements.invalid("amount 는 0보다 커야 합니다.");
            entries.add(new NewLedgerEntry(item.companyId(), type, type == LedgerType.PAYMENT ? amount : -amount, null, period,
                    Settlements.memo(item.memo()), key + "#" + entries.size()));
        }
        requireCompanies(entries.stream().map(NewLedgerEntry::companyId).toList(), roles);
        return write(key, 200, entries);
    }

    private Outcome write(String key, int status, List<NewLedgerEntry> entries) {
        String hash = hash(entries);
        for (int attempt = 1; ; attempt++) {
            try {
                return tx.execute(s -> writeOnce(key, hash, status, entries));
            } catch (DuplicateKeyException | PessimisticLockingFailureException e) { // 같은 키 동시 요청 · 교착: 롤백됐으니 처음부터 다시
                // 다른 모듈의 트랜잭션에 합류했으면(클레임 수락) 그 전체가 이미 롤백 대상이라 여기서 다시 하지 않는다
                if (attempt == MAX_ATTEMPTS || TransactionSynchronizationManager.isActualTransactionActive()) throw e;
            }
        }
    }

    private Outcome writeOnce(String key, String hash, int status, List<NewLedgerEntry> entries) {
        Map<Long, List<NewLedgerEntry>> byCompany = entries.stream().collect(Collectors.groupingBy(NewLedgerEntry::companyId));
        balanceRepository.lock(byCompany.keySet());

        Optional<IdempotencyRepository.Saved> saved = idempotencyRepository.find(key);
        if (saved.isPresent()) {
            if (!saved.get().requestHash().equals(hash)) throw new ApiException(ErrorCode.IDEMPOTENCY_KEY_REUSED);
            return new Outcome(saved.get().responseStatus(),
                    new SettlementDTO.WriteResult(read(saved.get().responseBody()).ledgerIds(), true));
        }

        byCompany.forEach(this::checkOverpayment);
        SettlementDTO.WriteResult result = new SettlementDTO.WriteResult(ledgerWriter.append(entries), false);
        idempotencyRepository.save(key, hash, status, json(result));
        return new Outcome(status, result);
    }

    /** 지급 · 입금은 잔액을 0 쪽으로만 옮긴다. 0 을 지나치면 409. 스냅샷이 틀렸을 수도 있으니 원장 합으로 본다. */
    private void checkOverpayment(Long companyId, List<NewLedgerEntry> entries) {
        LedgerType type = entries.get(0).type(); // 요청 하나의 종류는 모두 같다
        if (type == LedgerType.ADJUST) return;
        long before = ledgerRepository.sum(companyId);
        long after = before + entries.stream().mapToLong(NewLedgerEntry::amount).sum();
        if (type == LedgerType.PAYMENT ? after > 0 : after < 0) {
            throw new ApiException(ErrorCode.OVERPAYMENT, "회사 " + companyId + " 의 잔액 " + before + "원을 넘는 금액입니다.");
        }
    }

    private static void checkKey(String key) {
        if (key == null || key.isBlank() || key.length() > MAX_KEY) {
            throw Settlements.invalid("Idempotency-Key 헤더가 필요합니다 (" + MAX_KEY + "자 이하).");
        }
    }

    private void requireCompanies(List<Long> companyIds, Set<CompanyRole> roles) {
        Map<Long, CompanyView> companies = companyQueryPort.findCompanies(Set.copyOf(companyIds));
        for (Long id : companyIds) {
            CompanyView company = companies.get(id);
            if (company == null || !roles.contains(company.role())) {
                throw Settlements.invalid("companyId " + id + " 는 없거나 이 요청의 대상 역할이 아닙니다.");
            }
        }
    }

    /** 검사를 마친 값으로 계산한다: 공백 · 필드 순서 · 350000 과 350000.0 의 차이는 같은 요청으로 본다. */
    private String hash(List<NewLedgerEntry> entries) {
        List<List<String>> values = entries.stream().map(e -> List.of(e.type().name(), e.period().toString(),
                String.valueOf(e.companyId()), String.valueOf(e.amount()), Objects.toString(e.memo(), "\0"))).toList();
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json(values).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private SettlementDTO.WriteResult read(String body) {
        try {
            return objectMapper.readValue(body, SettlementDTO.WriteResult.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
