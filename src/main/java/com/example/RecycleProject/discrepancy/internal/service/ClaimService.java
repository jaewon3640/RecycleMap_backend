package com.example.RecycleProject.discrepancy.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.company.CompanyQueryPort;
import com.example.RecycleProject.company.CompanyView;
import com.example.RecycleProject.discrepancy.internal.domain.Claim;
import com.example.RecycleProject.discrepancy.internal.domain.ClaimStatus;
import com.example.RecycleProject.discrepancy.internal.domain.Discrepancies;
import com.example.RecycleProject.discrepancy.internal.domain.Discrepancy;
import com.example.RecycleProject.discrepancy.internal.domain.DiscrepancyStatus;
import com.example.RecycleProject.discrepancy.internal.dto.DiscrepancyDTO;
import com.example.RecycleProject.discrepancy.internal.repository.ClaimRepository;
import com.example.RecycleProject.discrepancy.internal.repository.DiscrepancyRepository;
import com.example.RecycleProject.discrepancy.internal.service.DiscrepancyAccess.PageRequest;
import com.example.RecycleProject.settlement.SettledCharge;
import com.example.RecycleProject.settlement.SettlementAdjustPort;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 클레임 만들기 · 수락 · 거절. 검사 순서: 404 → 403 → 400 → 409 (w3 §4b-2).
 * 쓰기는 모두 인계서의 불일치 행을 먼저 잠근다 (잠금 순서: 불일치 → 회사 잔액 → 클레임). 잠금 뒤의 조회가 최신이도록 READ COMMITTED 로 돈다.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class ClaimService {

    private final ClaimRepository claimRepository;
    private final DiscrepancyRepository discrepancyRepository;
    private final SettlementAdjustPort settlementPort;
    private final CompanyQueryPort companyQueryPort;

    public DiscrepancyDTO.PageView<DiscrepancyDTO.ClaimView> list(String statusParam, Integer page, Integer size, AuthenticatedActor actor) {
        Long generatorId = DiscrepancyAccess.scope(null, actor);
        ClaimStatus status = Discrepancies.parse(ClaimStatus.class, statusParam, "status");
        PageRequest request = PageRequest.of(page, size);
        Page<Claim> claims = claimRepository.findPage(generatorId, status, org.springframework.data.domain.PageRequest.of(request.page(), request.size()));
        return DiscrepancyDTO.PageView.of(views(claims.getContent()), request.page(), request.size(), claims.getTotalElements());
    }

    public DiscrepancyDTO.ClaimView get(Long id, AuthenticatedActor actor) {
        Claim claim = load(id);
        DiscrepancyAccess.requireAdminOrOwner(actor, claim.getGeneratorId());
        return view(claim);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DiscrepancyDTO.ClaimView create(DiscrepancyDTO.ClaimRequest request, AuthenticatedActor actor) {
        if (request.discrepancyId() == null) throw Discrepancies.invalid("discrepancyId 는 필수입니다.");
        Discrepancy discrepancy = discrepancyRepository.find(request.discrepancyId())
                .orElseThrow(() -> new ApiException(ErrorCode.DISCREPANCY_NOT_FOUND));    // 404
        DiscrepancyAccess.requireOwner(actor, discrepancy.generatorId());                 // 403
        BigDecimal claimedKg = Discrepancies.claimedKg(request.claimedKg());              // 400
        String reason = Discrepancies.requiredText(request.reason(), "reason");

        List<Discrepancy> locked = discrepancyRepository.lockByManifest(discrepancy.manifestId());
        if (claimRepository.countOpenByManifest(discrepancy.manifestId()) > 0) throw new ApiException(ErrorCode.CLAIM_EXISTS); // 409
        DiscrepancyService.requireOpen(locked, discrepancy.id());
        discrepancyRepository.updateStatus(discrepancy.id(), DiscrepancyStatus.CLAIMED);
        return view(claimRepository.saveAndFlush(Claim.open(discrepancy, claimedKg, reason, actor.userId())));
    }

    /**
     * 수락: 불일치 닫기 + ADJUST 원장 + 클레임 결정이 한 트랜잭션이다.
     * 동시에 온 두 결정은 불일치 잠금에서 한 줄로 서고, 늦은 쪽은 마지막 UPDATE 의 version 이 어긋나 원장까지 모두 롤백된다 (409 CONCURRENT_MODIFICATION).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DiscrepancyDTO.ClaimView accept(Long id, DiscrepancyDTO.MemoRequest request, AuthenticatedActor actor) {
        Claim claim = load(id);                                                                          // 404
        DiscrepancyAccess.requireAdmin(actor);                                                           // 403
        String memo = Discrepancies.optionalText(request == null ? null : request.memo(), "memo");       // 400
        claim.requireOpen();                                                                             // 409
        long manifestId = discrepancyRepository.find(claim.getDiscrepancyId()).orElseThrow().manifestId();
        SettledCharge charge = Optional.ofNullable(settlementPort.findCharges(Set.of(manifestId)).get(manifestId))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_SETTLED));

        discrepancyRepository.lockByManifest(manifestId);
        discrepancyRepository.resolveManifest(manifestId);
        long amount = charge.adjustmentFor(claim.getClaimedKg());
        Long ledgerId = amount == 0 ? null : settlementPort.adjust("claim-" + id, charge.companyId(), amount, charge.period(),
                "클레임 #" + id + " 수락 (인계서 #" + manifestId + ")");
        claim.accept(ledgerId, actor.userId(), memo);
        return view(claimRepository.saveAndFlush(claim));
    }

    /** 거절: 불일치는 OPEN 으로 돌아가 다시 클레임할 수 있다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DiscrepancyDTO.ClaimView reject(Long id, DiscrepancyDTO.MemoRequest request, AuthenticatedActor actor) {
        Claim claim = load(id);                                               // 404
        DiscrepancyAccess.requireAdmin(actor);                                // 403
        String memo = Discrepancies.requiredText(request.memo(), "memo");     // 400
        claim.requireOpen();                                                  // 409
        discrepancyRepository.lockByManifest(discrepancyRepository.find(claim.getDiscrepancyId()).orElseThrow().manifestId());
        discrepancyRepository.updateStatus(claim.getDiscrepancyId(), DiscrepancyStatus.OPEN);
        claim.reject(actor.userId(), memo);
        return view(claimRepository.saveAndFlush(claim));
    }

    private Claim load(Long id) {
        return claimRepository.findById(id).orElseThrow(() -> new ApiException(ErrorCode.CLAIM_NOT_FOUND));
    }

    private DiscrepancyDTO.ClaimView view(Claim claim) {
        return views(List.of(claim)).get(0);
    }

    private List<DiscrepancyDTO.ClaimView> views(List<Claim> claims) {
        Map<Long, Discrepancy> discrepancies = discrepancyRepository.findAll(claims.stream().map(Claim::getDiscrepancyId).toList());
        Set<Long> manifestIds = discrepancies.values().stream().map(Discrepancy::manifestId).collect(Collectors.toSet());
        Map<Long, SettledCharge> charges = settlementPort.findCharges(manifestIds);
        Map<Long, YearMonth> expectedPeriods = settlementPort.findExpectedPeriods(manifestIds);
        Map<Long, CompanyView> companies = companyQueryPort.findCompanies(claims.stream().map(Claim::getGeneratorId).collect(Collectors.toSet()));
        return claims.stream().map(c -> {
            Discrepancy d = discrepancies.get(c.getDiscrepancyId());
            SettledCharge charge = charges.get(d.manifestId());
            YearMonth expectedPeriod = charge == null ? expectedPeriods.get(d.manifestId()) : charge.period();
            return new DiscrepancyDTO.ClaimView(c.getId(), d.id(), d.manifestId(), c.getGeneratorId(), companies.get(c.getGeneratorId()).name(),
                    d.declaredKg(), d.netKg(), d.errorRate(), d.method(), c.getClaimedKg(), c.getReason(), c.getStatus(),
                    charge == null ? null : charge.adjustmentFor(c.getClaimedKg()),
                    charge == null ? null : charge.period().toString(), expectedPeriod == null ? null : expectedPeriod.toString(),
                    c.getDecidedBy(), Discrepancies.toOffset(c.getDecidedAt()),
                    c.getDecisionMemo(), c.getAdjustLedgerId(), c.getCreatedBy(), Discrepancies.toOffset(c.getCreatedAt()), c.getVersion());
        }).toList();
    }
}
