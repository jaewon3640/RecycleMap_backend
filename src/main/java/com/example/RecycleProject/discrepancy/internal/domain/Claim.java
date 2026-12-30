package com.example.RecycleProject.discrepancy.internal.domain;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 배출자의 이의제기. OPEN 에서 한 번만 결정된다: 동시에 결정하면 version 이 어긋난 쪽이 409 CONCURRENT_MODIFICATION. */
@Entity
@Table(name = "claim")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Claim {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "claim_id")
    private Long id;

    @Column(name = "discrepancy_id", nullable = false, updatable = false)
    private Long discrepancyId;

    @Column(name = "generator_id", nullable = false, updatable = false)
    private Long generatorId;

    @Column(name = "claimed_kg", nullable = false, updatable = false, precision = 12, scale = 3)
    private BigDecimal claimedKg;

    @Column(nullable = false, updatable = false, length = 500)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ClaimStatus status;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    @Column(name = "decision_memo", length = 500)
    private String decisionMemo;

    @Column(name = "adjust_ledger_id")
    private Long adjustLedgerId;

    @Column(name = "created_by", nullable = false, updatable = false)
    private Long createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Version
    @Column(nullable = false)
    private Long version;

    public static Claim open(Discrepancy discrepancy, BigDecimal claimedKg, String reason, Long userId) {
        Claim c = new Claim();
        c.discrepancyId = discrepancy.id();
        c.generatorId = discrepancy.generatorId();
        c.claimedKg = claimedKg;
        c.reason = reason;
        c.status = ClaimStatus.OPEN;
        c.createdBy = userId;
        c.createdAt = Discrepancies.now();
        return c;
    }

    public void requireOpen() {
        if (status != ClaimStatus.OPEN) throw new ApiException(ErrorCode.INVALID_CLAIM_STATUS);
    }

    /** @param ledgerId 조정액이 0 이라 원장을 쓰지 않았으면 null */
    public void accept(Long ledgerId, Long userId, String memo) {
        decide(ClaimStatus.ACCEPTED, userId, memo);
        this.adjustLedgerId = ledgerId;
    }

    public void reject(Long userId, String memo) {
        decide(ClaimStatus.REJECTED, userId, memo);
    }

    private void decide(ClaimStatus to, Long userId, String memo) {
        requireOpen();
        this.status = to;
        this.decidedBy = userId;
        this.decidedAt = Discrepancies.now();
        this.decisionMemo = memo;
    }
}
