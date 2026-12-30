package com.example.RecycleProject.manifest.internal.service;

import com.example.RecycleProject.manifest.ManifestSettlementPort;
import com.example.RecycleProject.manifest.ProcessedManifest;
import com.example.RecycleProject.manifest.internal.domain.Weighing;
import com.example.RecycleProject.manifest.internal.repository.ManifestRepository;
import com.example.RecycleProject.manifest.internal.repository.WeighingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** {@link ManifestSettlementPort} 구현. */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
class ManifestSettlementAdapter implements ManifestSettlementPort {

    private final ManifestRepository manifestRepository;
    private final WeighingRepository weighingRepository;

    @Override
    public List<ProcessedManifest> findProcessed(LocalDateTime from, LocalDateTime to, long afterId, int limit) {
        return manifestRepository.findProcessedBetween(from, to, afterId, PageRequest.of(0, limit));
    }

    @Override
    public List<ProcessedManifest> findProcessed(Collection<Long> manifestIds) {
        return manifestIds.isEmpty() ? List.of() : manifestRepository.findProcessedByIds(manifestIds);
    }

    @Override
    public Map<Long, BigDecimal> findNetKg(Collection<Long> manifestIds) {
        if (manifestIds.isEmpty()) return Map.of();
        return weighingRepository.findByManifestIdIn(manifestIds).stream()
                .collect(Collectors.toMap(Weighing::getManifestId, Weighing::getNetKg));
    }
}
