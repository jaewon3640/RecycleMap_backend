package com.example.RecycleProject.manifest.internal.domain;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.manifest.ManifestStatus;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * 전자인계서. 상태는 {@link #transitTo} 만 바꾼다 (setter 없음). 규칙은 {@link ManifestStatus} 가 갖는다.
 * 사업장 · 폐기물 종류는 다른 모듈이라 JPA 연관관계 없이 id 만 둔다.
 * version = 낙관적 락. 동시에 두 전이가 오면 늦게 커밋하는 쪽이 409 CONCURRENT_MODIFICATION.
 */
@Entity
@Table(name = "manifest")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Manifest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "manifest_id")
    private Long id;

    @Column(name = "emitter_id", nullable = false)
    private Long emitterId;

    @Column(name = "transporter_id")
    private Long transporterId;

    @Column(name = "processor_id", nullable = false)
    private Long processorId;

    @Column(name = "waste_type_id", nullable = false)
    private Long wasteTypeId;

    @Column(name = "declared_kg", nullable = false, precision = 10, scale = 1)
    private BigDecimal declaredKg;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ManifestStatus status;

    @Column(length = 500)
    private String memo;

    /** 수거 희망일 (null = 날짜 무관) · 시간창 · 상차 시간 (null = 배출 회사 기본값). §4e */
    @Column(name = "pickup_date")
    private LocalDate pickupDate;

    @Column(name = "window_open")
    private LocalTime windowOpen;

    @Column(name = "window_close")
    private LocalTime windowClose;

    @Column(name = "service_minutes")
    private Integer serviceMinutes;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void prePersist() {
        this.createdAt = Manifests.now();
        this.updatedAt = this.createdAt;
    }

    @PreUpdate
    void preUpdate() {
        this.updatedAt = Manifests.now();
    }

    /** 수거 요청 = 인계서 생성 (REQUESTED). 저장 뒤 {@link #requestedEvent} 로 첫 이력을 남긴다. */
    public static Manifest request(Long emitterId, Long processorId, Long wasteTypeId, BigDecimal declaredKg, String memo) {
        Manifest m = new Manifest();
        m.emitterId = Objects.requireNonNull(emitterId);
        m.processorId = Objects.requireNonNull(processorId);
        m.wasteTypeId = Objects.requireNonNull(wasteTypeId);
        m.declaredKg = Objects.requireNonNull(declaredKg);
        m.memo = memo;
        m.status = ManifestStatus.REQUESTED;
        return m;
    }

    /** 수거 조건 (생성 때만, 검사는 서비스가 회사 기본값과 합쳐서 한다). null 은 "회사 기본값 / 날짜 무관". */
    public Manifest withPickup(LocalDate pickupDate, LocalTime windowOpen, LocalTime windowClose, Integer serviceMinutes) {
        this.pickupDate = pickupDate;
        this.windowOpen = windowOpen;
        this.windowClose = windowClose;
        this.serviceMinutes = serviceMinutes;
        return this;
    }

    public ManifestStatusChanged requestedEvent(AuthenticatedActor actor) {
        return new ManifestStatusChanged(id, null, ManifestStatus.REQUESTED, actor.userId(), null, createdAt);
    }

    /** 배출 · 운반 · 처리 중 하나라도 이 회사면 당사자. */
    public boolean isParty(Long companyId) {
        return companyId != null
                && (companyId.equals(emitterId) || companyId.equals(transporterId) || companyId.equals(processorId));
    }

    /** 관리자이거나 당사자면 조회할 수 있다. */
    public boolean canView(AuthenticatedActor actor) {
        return actor.isAdmin() || isParty(actor.companyId());
    }

    /** 역할이 대표하는 쪽의 회사가 맞는가 (운반자 = 지정된 운반 회사 …). 관리자는 항상 참. */
    public boolean actsFor(AuthenticatedActor actor) {
        Role role = actor.role();
        if (role == Role.ADMIN) return true;
        Long side = switch (role) {
            case EMITTER_STAFF -> emitterId;
            case TRANSPORTER_STAFF -> transporterId;
            case PROCESSOR_STAFF -> processorId;
            default -> null;
        };
        return side != null && side.equals(actor.companyId());
    }

    /** to 로 가는 전이를 이 사용자가 할 자격이 있는가 (역할 + 당사자). 상태 규칙은 보지 않는다. 아니면 403. */
    public void checkActor(ManifestStatus to, AuthenticatedActor actor) {
        if (!ManifestStatus.rolesAllowedToReach(to).contains(actor.role()) || !actsFor(actor)) {
            throw new ApiException(ErrorCode.ACCESS_DENIED);
        }
    }

    /** 지금 상태에서 이 사용자가 할 수 있는 전이. RECEIVED 는 계근으로만 가므로 넣지 않는다 (계약 §4 allowedTransitions). */
    public Set<ManifestStatus> allowedTransitionsFor(AuthenticatedActor actor) {
        Set<ManifestStatus> allowed = EnumSet.noneOf(ManifestStatus.class);
        for (ManifestStatus to : status.nextStatuses()) {
            if (to != ManifestStatus.RECEIVED && status.allowedRoles(to).contains(actor.role()) && actsFor(actor)) {
                allowed.add(to);
            }
        }
        return allowed;
    }

    /**
     * 상태를 바꾸는 유일한 메서드. 검사 순서: 403(역할·당사자) → 400(REJECTED 의 memo) → 409(상태 규칙).
     * 이력은 돌려준 이벤트로 같은 트랜잭션에서 남긴다.
     */
    public ManifestStatusChanged transitTo(ManifestStatus to, AuthenticatedActor actor, String memo) {
        Objects.requireNonNull(to);
        checkActor(to, actor);
        if (to == ManifestStatus.REJECTED && (memo == null || memo.isBlank())) {
            throw Manifests.invalid("반려(REJECTED)에는 memo 가 필수입니다.");
        }
        if (!status.canTransitTo(to)) {
            throw new ApiException(ErrorCode.ILLEGAL_TRANSITION, status + " → " + to + " 전이는 허용되지 않습니다.");
        }
        if (!status.allowedRoles(to).contains(actor.role())) { // 전이별 역할이 도착 상태별 역할보다 좁을 때를 위한 안전망
            throw new ApiException(ErrorCode.ACCESS_DENIED);
        }
        if (to == ManifestStatus.ASSIGNED && transporterId == null) {
            throw Manifests.invalid("배차(ASSIGNED)에는 transporterId 가 필수입니다.");
        }
        ManifestStatus from = this.status;
        this.status = to;
        return new ManifestStatusChanged(id, from, to, actor.userId(), memo, Manifests.now());
    }

    /** 관리자 배차: 운반 회사를 지정하고 ASSIGNED 로 전이한다. 검사를 먼저 마친 뒤에만 운반 회사를 바꾼다. */
    public ManifestStatusChanged assign(Long transporterCompanyId, AuthenticatedActor actor, String memo) {
        checkActor(ManifestStatus.ASSIGNED, actor);
        if (transporterCompanyId == null) {
            throw Manifests.invalid("배차(ASSIGNED)에는 transporterId 가 필수입니다.");
        }
        if (!status.canTransitTo(ManifestStatus.ASSIGNED)) {
            throw new ApiException(ErrorCode.ILLEGAL_TRANSITION, status + " → ASSIGNED 전이는 허용되지 않습니다.");
        }
        this.transporterId = transporterCompanyId;
        return transitTo(ManifestStatus.ASSIGNED, actor, memo);
    }
}
