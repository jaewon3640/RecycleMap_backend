package com.example.RecycleProject.manifest.internal.service;

import com.example.RecycleProject.manifest.ManifestDiscrepancyPort;
import com.example.RecycleProject.manifest.WeighedManifest;
import com.example.RecycleProject.manifest.internal.repository.ManifestRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** {@link ManifestDiscrepancyPort} 구현. */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
class ManifestDiscrepancyAdapter implements ManifestDiscrepancyPort {

    private final ManifestRepository manifestRepository;

    @Override
    public List<WeighedManifest> findWeighed(LocalDateTime from, LocalDateTime to, long afterId, int limit) {
        return manifestRepository.findWeighedBetween(from, to, afterId, PageRequest.of(0, limit));
    }

    @Override
    public Map<Long, List<WeighedManifest>> findHistory(Collection<Long> emitterIds) {
        if (emitterIds.isEmpty()) return Map.of();
        return manifestRepository.findWeighedByEmitters(emitterIds).stream()
                .collect(Collectors.groupingBy(WeighedManifest::emitterId)); // 묶어도 묶음 안의 순서는 그대로다
    }

    @Override
    public Map<Long, Integer> countWeighed(LocalDateTime from, LocalDateTime to) {
        return counts(manifestRepository.countWeighedByEmitter(from, to));
    }

    @Override
    public Map<Long, Integer> countHistory(Collection<Long> emitterIds) {
        return emitterIds.isEmpty() ? Map.of() : counts(manifestRepository.countWeighedByEmitters(emitterIds));
    }

    private static Map<Long, Integer> counts(List<Object[]> rows) {
        return rows.stream().collect(Collectors.toMap(row -> (Long) row[0], row -> ((Long) row[1]).intValue()));
    }
}
