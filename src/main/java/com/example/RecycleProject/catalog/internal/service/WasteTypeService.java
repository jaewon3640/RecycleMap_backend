package com.example.RecycleProject.catalog.internal.service;

import com.example.RecycleProject.catalog.WasteTypeQueryPort;
import com.example.RecycleProject.catalog.WasteTypeView;
import com.example.RecycleProject.catalog.internal.domain.WasteType;
import com.example.RecycleProject.catalog.internal.repository.WasteTypeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class WasteTypeService implements WasteTypeQueryPort {

    private final WasteTypeRepository wasteTypeRepository;

    /** 코드순 전체 목록. */
    public List<WasteTypeView> findAll() {
        return wasteTypeRepository.findAllByOrderByCodeAsc().stream().map(WasteType::toView).toList();
    }

    @Override
    public Optional<WasteTypeView> findWasteType(Long wasteTypeId) {
        if (wasteTypeId == null) return Optional.empty();
        return wasteTypeRepository.findById(wasteTypeId).map(WasteType::toView);
    }

    @Override
    public Map<Long, WasteTypeView> findWasteTypes(Collection<Long> wasteTypeIds) {
        if (wasteTypeIds.isEmpty()) return Map.of();
        return wasteTypeRepository.findAllById(wasteTypeIds).stream()
                .map(WasteType::toView)
                .collect(Collectors.toMap(WasteTypeView::id, Function.identity()));
    }
}
