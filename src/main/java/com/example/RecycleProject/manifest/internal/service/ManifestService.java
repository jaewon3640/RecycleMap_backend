package com.example.RecycleProject.manifest.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.catalog.WasteTypeQueryPort;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.company.CompanyQueryPort;
import com.example.RecycleProject.company.CompanyRole;
import com.example.RecycleProject.company.CompanyView;
import com.example.RecycleProject.company.PickupDefaults;
import com.example.RecycleProject.manifest.DispatchMembershipPort;
import com.example.RecycleProject.manifest.ManifestCancelled;
import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.manifest.internal.domain.Manifest;
import com.example.RecycleProject.manifest.internal.domain.ManifestStatusChanged;
import com.example.RecycleProject.manifest.internal.domain.Manifests;
import com.example.RecycleProject.manifest.internal.domain.Pickup;
import com.example.RecycleProject.manifest.internal.domain.Weighing;
import com.example.RecycleProject.manifest.internal.dto.ManifestDTO;
import com.example.RecycleProject.manifest.internal.repository.ManifestRepository;
import com.example.RecycleProject.manifest.internal.repository.WeighingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 인계서 생성 · 조회 · 전이 · 수기 계근.
 * 전이 / 계근 요청의 검사 순서 (계약 §4b-2):
 * 404 MANIFEST_NOT_FOUND → 403 ACCESS_DENIED(당사자·역할) → 400 INVALID_INPUT → 409 ILLEGAL_TRANSITION(계근: ALREADY_WEIGHED, 배차 중 ASSIGNED: ALREADY_DISPATCHED)
 * → 409 CONCURRENT_MODIFICATION(version 불일치, 또는 커밋 직전 @Version 충돌). 401 은 Security entryPoint 가 먼저 막는다.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class ManifestService {

    static final int DEFAULT_SIZE = 20;
    static final int MAX_SIZE = 100;
    private static final int MAX_MEMO = 500;

    private final ManifestRepository manifestRepository;
    private final WeighingRepository weighingRepository;
    private final CompanyQueryPort companyQueryPort;
    private final WasteTypeQueryPort wasteTypeQueryPort;
    private final ManifestViewAssembler assembler;
    private final ApplicationEventPublisher events;
    private final DispatchMembershipPort dispatchMembership; // 구현은 dispatch 모듈 (의존 방향 dispatch → manifest)

    /** 수거 요청. 배출 회사 = 로그인 사용자의 회사 (역할 검사는 컨트롤러 @PreAuthorize). */
    @Transactional
    public ManifestDTO.Detail create(ManifestDTO.CreateRequest request, AuthenticatedActor actor) {
        CompanyView emitter = companyQueryPort.findCompany(actor.companyId())
                .filter(c -> c.role() == CompanyRole.EMITTER)
                .orElseThrow(() -> new ApiException(ErrorCode.ACCESS_DENIED, "배출 사업장 소속이 아닙니다."));

        if (request.wasteTypeId() == null || wasteTypeQueryPort.findWasteType(request.wasteTypeId()).isEmpty()) {
            throw Manifests.invalid("wasteTypeId 가 없거나 존재하지 않는 폐기물 종류입니다.");
        }
        BigDecimal declaredKg = Manifests.kg(request.declaredKg(), "declaredKg");
        if (declaredKg.signum() == 0) throw Manifests.invalid("declaredKg 는 0보다 커야 합니다.");
        requireCompany(request.processorId(), CompanyRole.PROCESSOR, "processorId");
        checkMemo(request.memo());
        Integer serviceMinutes = serviceMinutes(request.serviceMinutes());
        PickupDefaults defaults = companyQueryPort.findPickupDefaults(List.of(emitter.id())).get(emitter.id());
        Pickup pickup = Pickup.of(request.pickupDate(), request.windowOpen(), request.windowClose(), serviceMinutes, defaults);
        if (!pickup.open().isBefore(pickup.close())) { // 한쪽만 준 경우도 회사 기본값을 채운 뒤 본다 (§4f-1)
            throw Manifests.invalid("시간창 " + pickup.open() + " ~ " + pickup.close() + " 은(는) 시작이 끝보다 빨라야 합니다 (빈 쪽은 회사 기본값).");
        }

        Manifest manifest = manifestRepository.save(
                Manifest.request(emitter.id(), request.processorId(), request.wasteTypeId(), declaredKg, request.memo())
                        .withPickup(request.pickupDate(), request.windowOpen(), request.windowClose(), serviceMinutes));
        events.publishEvent(manifest.requestedEvent(actor));
        flush();
        return assembler.detail(manifest, actor);
    }

    /** 목록. 관리자는 전체, 그 외는 내 회사가 당사자인 인계서만. id 내림차순, cursor = 직전 페이지 마지막 id. */
    public ManifestDTO.Page list(String statusParam, String cursor, Integer size, AuthenticatedActor actor) {
        ManifestStatus status = parseStatus(statusParam);
        int pageSize = (size == null) ? DEFAULT_SIZE : size;
        if (pageSize < 1 || pageSize > MAX_SIZE) {
            throw Manifests.invalid("size 는 1 이상 " + MAX_SIZE + " 이하입니다.");
        }
        long after = parseCursor(cursor);
        PageRequest limit = PageRequest.of(0, pageSize + 1); // 한 건 더 읽어서 다음 페이지가 있는지 본다

        List<Manifest> rows;
        if (actor.isAdmin()) {
            rows = manifestRepository.findPage(status, after, limit);
        } else if (actor.companyId() != null) {
            rows = manifestRepository.findPageForCompany(actor.companyId(), status, after, limit);
        } else {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "소속 사업장이 없습니다.");
        }

        boolean hasNext = rows.size() > pageSize;
        List<Manifest> page = hasNext ? rows.subList(0, pageSize) : rows;
        String nextCursor = hasNext ? String.valueOf(page.get(page.size() - 1).getId()) : null;
        return new ManifestDTO.Page(assembler.summaries(page), nextCursor);
    }

    /** 상세: 404 → 403(관리자도 당사자도 아님). */
    public ManifestDTO.Detail detail(Long manifestId, AuthenticatedActor actor) {
        Manifest manifest = load(manifestId);
        checkViewer(manifest, actor);
        return assembler.detail(manifest, actor);
    }

    /** 전이 (RECEIVED 제외 — 계근으로만). */
    @Transactional
    public ManifestDTO.Detail transit(Long manifestId, ManifestDTO.TransitionRequest request, AuthenticatedActor actor) {
        Manifest manifest = load(manifestId);                       // 404
        checkViewer(manifest, actor);                                // 403 당사자
        ManifestStatus to = request.to();
        if (to == null) throw Manifests.invalid("to 는 필수입니다."); // 역할을 따질 대상이 없으므로 여기서 400
        manifest.checkActor(to, actor);                              // 403 역할 · 역할별 회사

        // 400
        if (request.version() == null) throw Manifests.invalid("version 은 필수입니다.");
        checkMemo(request.memo());
        if (to == ManifestStatus.REJECTED && (request.memo() == null || request.memo().isBlank())) {
            throw Manifests.invalid("반려(REJECTED)에는 memo 가 필수입니다.");
        }
        if (to == ManifestStatus.ASSIGNED) {
            requireCompany(request.transporterId(), CompanyRole.TRANSPORTER, "transporterId");
        }

        // 409 ILLEGAL_TRANSITION
        if (to == ManifestStatus.RECEIVED) {
            throw new ApiException(ErrorCode.ILLEGAL_TRANSITION, "RECEIVED 는 /weighing 으로만 갈 수 있습니다.");
        }
        if (!manifest.getStatus().canTransitTo(to)) {
            throw new ApiException(ErrorCode.ILLEGAL_TRANSITION, manifest.getStatus() + " → " + to + " 전이는 허용되지 않습니다.");
        }

        // 409 ALREADY_DISPATCHED: PLANNED 배차에 든 인계서는 배차 확정으로만 ASSIGNED 가 된다 (계약 §4d)
        if (to == ManifestStatus.ASSIGNED && dispatchMembership.isInPlannedDispatch(manifestId)) {
            throw new ApiException(ErrorCode.ALREADY_DISPATCHED, "배차(PLANNED)에 든 인계서입니다. 배차 확정으로 배정하세요.");
        }

        // 409 CONCURRENT_MODIFICATION
        checkVersion(manifest, request.version());

        ManifestStatusChanged changed = (to == ManifestStatus.ASSIGNED)
                ? manifest.assign(request.transporterId(), actor, request.memo())
                : manifest.transitTo(to, actor, request.memo());
        flush();                      // 인계서 UPDATE 먼저 (아래 flush() 주석의 잠금 순서)
        events.publishEvent(changed); // 그다음 이력 INSERT, 같은 트랜잭션
        if (to == ManifestStatus.CANCELLED) {
            events.publishEvent(new ManifestCancelled(manifestId)); // 배차 모듈이 PLANNED 배차에서 정지점을 뺀다 (같은 트랜잭션)
        }
        return assembler.detail(manifest, actor);
    }

    /** 수기 계근 + RECEIVED 전이 (한 트랜잭션). */
    @Transactional
    public ManifestDTO.Detail weigh(Long manifestId, ManifestDTO.WeighingRequest request, AuthenticatedActor actor) {
        Manifest manifest = load(manifestId);                       // 404
        checkViewer(manifest, actor);                                // 403 당사자
        manifest.checkActor(ManifestStatus.RECEIVED, actor);         // 403 처리자 · 처리 회사

        // 400
        BigDecimal gross = Manifests.kg(request.grossKg(), "grossKg");
        BigDecimal tare = Manifests.kg(request.tareKg(), "tareKg");
        if (tare.compareTo(gross) > 0) throw Manifests.invalid("tareKg 는 grossKg 보다 클 수 없습니다.");
        if (request.version() == null) throw Manifests.invalid("version 은 필수입니다.");
        LocalDateTime now = Manifests.now();
        LocalDateTime weighedAt = (request.weighedAt() == null) ? now : Manifests.toLocal(request.weighedAt());
        if (weighedAt.isAfter(now)) throw Manifests.invalid("weighedAt 은 미래 시각일 수 없습니다.");

        // 409 ALREADY_WEIGHED / ILLEGAL_TRANSITION
        if (weighingRepository.existsByManifestId(manifestId)) {
            throw new ApiException(ErrorCode.ALREADY_WEIGHED);
        }
        if (!manifest.getStatus().canTransitTo(ManifestStatus.RECEIVED)) {
            throw new ApiException(ErrorCode.ILLEGAL_TRANSITION, manifest.getStatus() + " 상태에서는 계근할 수 없습니다.");
        }

        // 409 CONCURRENT_MODIFICATION
        checkVersion(manifest, request.version());

        ManifestStatusChanged received = manifest.transitTo(ManifestStatus.RECEIVED, actor, null);
        flush(); // 인계서 UPDATE 먼저: 동시에 계근한 다른 요청은 여기서 409 CONCURRENT_MODIFICATION
        try {
            weighingRepository.saveAndFlush(Weighing.manual(manifest, gross, tare, weighedAt));
        } catch (DataIntegrityViolationException e) { // 안전망: manifest_id UNIQUE
            throw new ApiException(ErrorCode.ALREADY_WEIGHED);
        }
        events.publishEvent(received);
        return assembler.detail(manifest, actor);
    }

    private Manifest load(Long manifestId) {
        return manifestRepository.findById(manifestId)
                .orElseThrow(() -> new ApiException(ErrorCode.MANIFEST_NOT_FOUND));
    }

    private static void checkViewer(Manifest manifest, AuthenticatedActor actor) {
        if (!manifest.canView(actor)) throw new ApiException(ErrorCode.ACCESS_DENIED);
    }

    private static void checkVersion(Manifest manifest, Long expected) {
        if (!manifest.getVersion().equals(expected)) {
            throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }

    /** serviceMinutes: 선택, 1 이상 정수 (0 · 음수 · 소수는 400, §4f-2). 하루(1440분)를 넘을 수 없다. */
    private static Integer serviceMinutes(BigDecimal value) {
        if (value == null) return null;
        if (value.signum() <= 0 || value.stripTrailingZeros().scale() > 0 || value.compareTo(BigDecimal.valueOf(1440)) > 0) {
            throw Manifests.invalid("serviceMinutes 는 1 이상 1440 이하의 정수입니다.");
        }
        return value.intValueExact();
    }

    private static void checkMemo(String memo) {
        if (memo != null && memo.length() > MAX_MEMO) throw Manifests.invalid("memo 는 " + MAX_MEMO + "자 이하입니다.");
    }

    private void requireCompany(Long companyId, CompanyRole role, String field) {
        boolean ok = companyId != null
                && companyQueryPort.findCompany(companyId).map(c -> c.role() == role).orElse(false);
        if (!ok) throw Manifests.invalid(field + " 가 없거나 " + role + " 사업장이 아닙니다.");
    }

    /** 생략·빈 값이면 전체. 없는 값이면 400 INVALID_INPUT (전역 타입 변환 오류 INVALID_PARAMETER 가 아니라 계약 §4b-5). */
    private static ManifestStatus parseStatus(String status) {
        if (status == null || status.isBlank()) return null;
        try {
            return ManifestStatus.valueOf(status);
        } catch (IllegalArgumentException e) {
            throw Manifests.invalid("status 값 '" + status + "' 은(는) 유효하지 않습니다.");
        }
    }

    private static long parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) return Long.MAX_VALUE;
        try {
            long id = Long.parseLong(cursor);
            if (id < 1) throw new NumberFormatException();
            return id;
        } catch (NumberFormatException e) {
            throw Manifests.invalid("cursor 값이 올바르지 않습니다.");
        }
    }

    /**
     * 인계서 변경(UPDATE ... WHERE version = ?)을 지금 DB 에 보낸다.
     * 다른 트랜잭션이 먼저 같은 인계서를 바꿨으면 0 행 갱신 → 낙관적 락 예외 → 409 로 바꾼다 (트랜잭션은 롤백).
     * <p>
     * 잠금 순서: 이력 · 계근 INSERT 는 FK 검사로 인계서 행에 공유(S) 잠금을 건다. INSERT 를 먼저 하면
     * 두 트랜잭션이 S 를 나눠 갖고 서로의 UPDATE(X)를 기다리는 교착이 생겨 409 대신 교착 오류가 난다.
     * 그래서 항상 UPDATE(X 잠금)를 먼저 하고, INSERT 는 그 뒤에 한다. 진 쪽은 UPDATE 에서 기다렸다가 0 행 → 409.
     * 응답의 version · updatedAt 도 flush 뒤 값이어야 한다.
     */
    private void flush() {
        try {
            manifestRepository.flush();
        } catch (OptimisticLockingFailureException | jakarta.persistence.OptimisticLockException e) {
            throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }
}
