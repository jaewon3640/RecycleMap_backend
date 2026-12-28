package com.example.RecycleProject.manifest.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.company.CompanyQueryPort;
import com.example.RecycleProject.company.PickupDefaults;
import com.example.RecycleProject.manifest.DispatchableManifest;
import com.example.RecycleProject.manifest.ManifestDispatchPort;
import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.manifest.ManifestSummary;
import com.example.RecycleProject.manifest.internal.domain.Manifest;
import com.example.RecycleProject.manifest.internal.domain.ManifestStatusChanged;
import com.example.RecycleProject.manifest.internal.domain.Pickup;
import com.example.RecycleProject.manifest.internal.repository.ManifestRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * {@link ManifestDispatchPort} 구현. 배정은 W3 의 관리자 배차와 같은 경로(Manifest.assign → 이력 이벤트)를 탄다.
 * 트랜잭션은 호출한 쪽(배차 확정)에 합류하므로, 여러 건 중 하나라도 실패하면 모두 롤백된다.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
class ManifestDispatchAdapter implements ManifestDispatchPort {

    private final ManifestRepository manifestRepository;
    private final ManifestViewAssembler assembler;
    private final ApplicationEventPublisher events;
    private final CompanyQueryPort companyQueryPort;

    @Override
    public List<DispatchableManifest> findRequested(Long processorId, LocalDate date) {
        return views(manifestRepository.findByStatusForProcessor(ManifestStatus.REQUESTED, processorId, date));
    }

    @Override
    public Map<Long, DispatchableManifest> findManifests(Collection<Long> manifestIds) {
        if (manifestIds.isEmpty()) return Map.of();
        return views(manifestRepository.findAllById(manifestIds)).stream()
                .collect(Collectors.toMap(DispatchableManifest::id, Function.identity()));
    }

    @Override
    public List<ManifestSummary> summaries(List<Long> manifestIds) {
        if (manifestIds.isEmpty()) return List.of();
        Map<Long, Manifest> byId = manifestRepository.findAllById(manifestIds).stream()
                .collect(Collectors.toMap(Manifest::getId, Function.identity()));
        return assembler.summaries(manifestIds.stream().map(byId::get).filter(m -> m != null).toList());
    }

    @Override
    @Transactional
    public void assign(Long manifestId, Long transporterCompanyId, AuthenticatedActor actor, String memo) {
        Manifest manifest = manifestRepository.findById(manifestId)
                .orElseThrow(() -> new ApiException(ErrorCode.MANIFEST_NOT_FOUND));
        ManifestStatusChanged changed = manifest.assign(transporterCompanyId, actor, memo); // 403 · 400 · 409 ILLEGAL_TRANSITION
        try {
            manifestRepository.flush(); // UPDATE 먼저, 이력 INSERT 는 그 뒤 (ManifestService.flush 의 잠금 순서와 같다)
        } catch (OptimisticLockingFailureException | jakarta.persistence.OptimisticLockException e) {
            throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        events.publishEvent(changed);
    }

    /** 배출 회사 기본 시간창은 한 번에 모아 읽는다. */
    private List<DispatchableManifest> views(List<Manifest> manifests) {
        if (manifests.isEmpty()) return List.of();
        Map<Long, PickupDefaults> defaults = companyQueryPort.findPickupDefaults(
                manifests.stream().map(Manifest::getEmitterId).collect(Collectors.toSet()));
        return manifests.stream().map(m -> {
            Pickup p = Pickup.of(m, defaults.get(m.getEmitterId()));
            return new DispatchableManifest(m.getId(), m.getEmitterId(), m.getProcessorId(), m.getDeclaredKg(), m.getStatus(),
                    p.date(), p.open(), p.close(), p.serviceMinutes());
        }).toList();
    }
}
