package com.example.RecycleProject.scale.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.manifest.ManifestDetailView;
import com.example.RecycleProject.manifest.ManifestSummary;
import com.example.RecycleProject.manifest.ManifestWeighingPort;
import com.example.RecycleProject.manifest.ScaleWeighing;
import com.example.RecycleProject.scale.internal.domain.PendingReading;
import com.example.RecycleProject.scale.internal.domain.PendingReason;
import com.example.RecycleProject.scale.internal.domain.PendingStatus;
import com.example.RecycleProject.scale.internal.domain.Readings;
import com.example.RecycleProject.scale.internal.dto.ScaleDTO;
import com.example.RecycleProject.scale.internal.repository.PendingReadingRepository;
import com.example.RecycleProject.scale.internal.repository.ScaleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** 보류 큐 조회 · 수동 매칭 · 폐기. 검사 순서: 404 → 403 → 400 → 409 (w3 §4b-2). */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class PendingReadingService {

    private final PendingReadingRepository pendingRepository;
    private final ScaleRepository scaleRepository;
    private final ManifestWeighingPort manifestPort;

    /** status 를 생략하면 PENDING, 관리자가 processorId 를 생략하면 모든 처리 회사. */
    public ScaleDTO.PendingPage list(Long processorId, String statusParam, String reasonParam, String cursor, Integer sizeParam,
                                     AuthenticatedActor actor) {
        Long processor = ScaleAccess.scope(processorId, actor);
        PendingStatus status = Objects.requireNonNullElse(ScaleAccess.parse(PendingStatus.class, statusParam, "status"), PendingStatus.PENDING);
        PendingReason reason = ScaleAccess.parse(PendingReason.class, reasonParam, "reason");
        int size = ScaleAccess.size(sizeParam);

        List<PendingReading> rows = pendingRepository.findPage(processor, status, reason, ScaleAccess.cursor(cursor), size + 1);
        boolean hasNext = rows.size() > size;
        List<PendingReading> page = hasNext ? rows.subList(0, size) : rows;
        return new ScaleDTO.PendingPage(items(page), hasNext ? String.valueOf(page.get(page.size() - 1).id()) : null);
    }

    /** 수동 매칭: 한 건이라도 409 면 보류 상태까지 전부 되돌린다 (§5d-5). */
    @Transactional
    public List<ManifestDetailView> resolve(Long id, ScaleDTO.ResolveRequest request, AuthenticatedActor actor) {
        PendingReading pending = load(id);                                    // 404
        ScaleAccess.check(actor, pending.processorId());                      // 403

        // 400
        List<Long> manifestIds = request.manifestIds();
        if (manifestIds == null || manifestIds.isEmpty()) throw Readings.invalid("manifestIds 는 1건 이상이어야 합니다.");
        if (manifestIds.stream().anyMatch(Objects::isNull)) throw Readings.invalid("manifestIds 에 null 이 있습니다.");
        if (new HashSet<>(manifestIds).size() != manifestIds.size()) throw Readings.invalid("manifestIds 에 같은 인계서가 두 번 있습니다.");
        if (manifestPort.findManifests(manifestIds).size() != manifestIds.size()) throw Readings.invalid("manifestIds 에 없는 인계서가 있습니다.");
        boolean usable = pending.reason() != PendingReason.INVALID_PAYLOAD; // 틀린 메시지의 무게는 믿지 않는다
        BigDecimal gross = Readings.kg(request.grossKg() == null && usable ? pending.grossKg() : request.grossKg(), "grossKg");
        BigDecimal tare = Readings.kg(request.tareKg() == null && usable ? pending.tareKg() : request.tareKg(), "tareKg");
        if (tare.compareTo(gross) > 0) throw Readings.invalid("tareKg 는 grossKg 보다 클 수 없습니다.");

        // 409
        close(pending, PendingStatus.RESOLVED, null, actor);
        Long scaleId = scaleRepository.belongsTo(pending.scaleId(), pending.processorId()) ? pending.scaleId() : null;
        LocalDateTime weighedAt = pending.measuredAt() != null ? pending.measuredAt() : pending.createdAt(); // 시각을 못 읽었으면 받은 시각
        manifestPort.receive(new ScaleWeighing(pending.messageId(), pending.processorId(), scaleId, gross, tare, weighedAt),
                manifestIds, actor.userId(), "MQTT 보류 #" + id + " 수동 매칭");
        pendingRepository.saveResolution(id, manifestIds);
        return manifestPort.details(manifestIds, actor);
    }

    @Transactional
    public ScaleDTO.PendingItem discard(Long id, ScaleDTO.DiscardRequest request, AuthenticatedActor actor) {
        PendingReading pending = load(id);                                    // 404
        ScaleAccess.check(actor, pending.processorId());                      // 403
        String memo = request.memo();                                         // 400
        if (memo == null || memo.isBlank()) throw Readings.invalid("폐기에는 memo 가 필수입니다.");
        if (memo.length() > Readings.MAX_MEMO) throw Readings.invalid("memo 는 " + Readings.MAX_MEMO + "자 이하입니다.");
        close(pending, PendingStatus.DISCARDED, memo, actor);                 // 409
        return items(List.of(load(id))).get(0);
    }

    private PendingReading load(Long id) {
        return pendingRepository.find(id).orElseThrow(() -> new ApiException(ErrorCode.PENDING_READING_NOT_FOUND));
    }

    /** 상태 확인과 변경을 UPDATE 한 문장으로 한다: 동시에 온 두 요청 중 하나만 1 행을 바꾼다. */
    private void close(PendingReading pending, PendingStatus to, String memo, AuthenticatedActor actor) {
        if (!pendingRepository.close(pending.id(), to, memo, actor.userId(), Readings.now())) {
            throw new ApiException(ErrorCode.ALREADY_RESOLVED);
        }
    }

    /** candidates 는 아직 고를 수 있는(PENDING) 건에만 채운다. */
    private List<ScaleDTO.PendingItem> items(List<PendingReading> rows) {
        Map<Long, List<Long>> resolutions = pendingRepository.findResolutions(rows.stream().map(PendingReading::id).toList());
        Map<Long, List<ManifestSummary>> candidates = manifestPort.inTransitSummaries(rows.stream()
                .filter(p -> p.status() == PendingStatus.PENDING).map(PendingReading::processorId).collect(Collectors.toSet()));
        return rows.stream().map(p -> new ScaleDTO.PendingItem(p.id(), p.messageId(), p.processorId(), p.scaleId(), p.plate(),
                p.grossKg(), p.tareKg(), Readings.toOffset(p.measuredAt()), p.reason(), p.rawPayload(), p.status(),
                resolutions.getOrDefault(p.id(), List.of()), p.resolvedBy(), Readings.toOffset(p.resolvedAt()), p.memo(),
                Readings.toOffset(p.createdAt()),
                p.status() == PendingStatus.PENDING ? candidates.getOrDefault(p.processorId(), List.of()) : List.of())).toList();
    }
}
