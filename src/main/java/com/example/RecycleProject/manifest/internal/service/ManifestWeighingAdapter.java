package com.example.RecycleProject.manifest.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.manifest.ManifestDetailView;
import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.manifest.ManifestSummary;
import com.example.RecycleProject.manifest.ManifestWeighingPort;
import com.example.RecycleProject.manifest.ScaleWeighing;
import com.example.RecycleProject.manifest.WeighableManifest;
import com.example.RecycleProject.manifest.WeighedShare;
import com.example.RecycleProject.manifest.internal.domain.Allocation;
import com.example.RecycleProject.manifest.internal.domain.Manifest;
import com.example.RecycleProject.manifest.internal.domain.ManifestHistory;
import com.example.RecycleProject.manifest.internal.domain.ManifestStatusChanged;
import com.example.RecycleProject.manifest.internal.domain.Weighing;
import com.example.RecycleProject.manifest.internal.repository.ManifestHistoryRepository;
import com.example.RecycleProject.manifest.internal.repository.ManifestRepository;
import com.example.RecycleProject.manifest.internal.repository.WeighingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** {@link ManifestWeighingPort} 구현. 전이는 수기 계근과 같은 경로(Manifest.transitTo → 이력 이벤트)를 탄다. */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
class ManifestWeighingAdapter implements ManifestWeighingPort {

    private final ManifestRepository manifestRepository;
    private final WeighingRepository weighingRepository;
    private final ManifestHistoryRepository historyRepository;
    private final ManifestViewAssembler assembler;
    private final ApplicationEventPublisher events;

    @Override
    public Map<Long, WeighableManifest> findManifests(Collection<Long> manifestIds) {
        if (manifestIds.isEmpty()) return Map.of();
        return manifestRepository.findAllById(manifestIds).stream()
                .collect(Collectors.toMap(Manifest::getId, m -> new WeighableManifest(m.getId(), m.getProcessorId(), m.getStatus())));
    }

    @Override
    public List<Long> findInTransit(Long processorId, Long transporterId) {
        return manifestRepository.findIdsByParties(ManifestStatus.IN_TRANSIT, processorId, transporterId);
    }

    @Override
    public Map<Long, List<ManifestSummary>> inTransitSummaries(Collection<Long> processorIds) {
        if (processorIds.isEmpty()) return Map.of();
        List<Manifest> rows = manifestRepository.findByStatusAndProcessorIdInOrderByIdAsc(ManifestStatus.IN_TRANSIT, processorIds);
        return assembler.summaries(rows).stream().collect(Collectors.groupingBy(s -> s.processor().id()));
    }

    @Override
    @Transactional
    public void receive(ScaleWeighing w, List<Long> manifestIds, Long actorUserId, String memo) {
        Map<Long, Manifest> byId = load(manifestIds);
        List<Manifest> manifests = manifestIds.stream().map(byId::get).toList(); // 나머지를 받을 마지막 건이 바뀌지 않게 받은 순서 그대로
        for (Manifest m : manifests) check(m, w.processorId());

        // 잠금 순서: 인계서 UPDATE(X)를 id 순으로 모두 끝낸 뒤 INSERT (이유는 ManifestService.flush 주석)
        AuthenticatedActor processor = new AuthenticatedActor(actorUserId, Role.PROCESSOR_STAFF, w.processorId());
        Map<Long, ManifestStatusChanged> changes = new HashMap<>();
        for (Manifest m : manifests.stream().sorted(Comparator.comparing(Manifest::getId)).toList()) {
            changes.put(m.getId(), m.transitTo(ManifestStatus.RECEIVED, processor, memo));
            flush();
        }

        Allocation allocation = manifests.size() == 1 ? Allocation.SINGLE : Allocation.PROPORTIONAL;
        List<BigDecimal> shares = Allocation.split(w.grossKg().subtract(w.tareKg()),
                manifests.stream().map(Manifest::getDeclaredKg).toList());
        List<Weighing> rows = new ArrayList<>();
        for (int i = 0; i < manifests.size(); i++) {
            rows.add(Weighing.scale(manifests.get(i), w, allocation, shares.get(i)));
        }
        try {
            weighingRepository.saveAllAndFlush(rows);
        } catch (DataIntegrityViolationException e) { // 안전망: manifest_id UNIQUE
            throw new ApiException(ErrorCode.ALREADY_WEIGHED);
        }
        for (Manifest m : manifests) events.publishEvent(changes.get(m.getId()));
    }

    @Override
    @Transactional
    public void warn(Collection<Long> manifestIds, Long actorUserId, String memo) {
        load(manifestIds).values().stream().sorted(Comparator.comparing(Manifest::getId))
                .forEach(m -> historyRepository.save(ManifestHistory.warning(m, actorUserId, memo)));
    }

    @Override
    public List<ManifestDetailView> details(List<Long> manifestIds, AuthenticatedActor actor) {
        Map<Long, Manifest> byId = load(manifestIds);
        return manifestIds.stream().map(id -> (ManifestDetailView) assembler.detail(byId.get(id), actor)).toList();
    }

    @Override
    public Map<String, List<WeighedShare>> findShares(Collection<String> messageIds) {
        if (messageIds.isEmpty()) return Map.of();
        return weighingRepository.findByMessageIdInOrderByIdAsc(messageIds).stream()
                .collect(Collectors.groupingBy(Weighing::getMessageId,
                        Collectors.mapping(w -> new WeighedShare(w.getManifestId(), w.getNetKg()), Collectors.toList())));
    }

    private Map<Long, Manifest> load(Collection<Long> manifestIds) {
        Map<Long, Manifest> byId = manifestRepository.findAllById(manifestIds).stream()
                .collect(Collectors.toMap(Manifest::getId, Function.identity()));
        if (!byId.keySet().containsAll(manifestIds)) throw new ApiException(ErrorCode.MANIFEST_NOT_FOUND);
        return byId;
    }

    private void check(Manifest m, Long processorId) {
        if (!m.getProcessorId().equals(processorId)) {
            throw new ApiException(ErrorCode.ILLEGAL_TRANSITION, "인계서 " + m.getId() + " 는 이 처리 회사로 가는 인계서가 아닙니다.");
        }
        if (weighingRepository.existsByManifestId(m.getId())) {
            throw new ApiException(ErrorCode.ALREADY_WEIGHED, "인계서 " + m.getId() + " 는 이미 계근되었습니다.");
        }
        if (!m.getStatus().canTransitTo(ManifestStatus.RECEIVED)) {
            throw new ApiException(ErrorCode.ILLEGAL_TRANSITION, "인계서 " + m.getId() + " 는 " + m.getStatus() + " 상태라 계근할 수 없습니다.");
        }
    }

    private void flush() {
        try {
            manifestRepository.flush();
        } catch (OptimisticLockingFailureException | jakarta.persistence.OptimisticLockException e) {
            throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }
}
