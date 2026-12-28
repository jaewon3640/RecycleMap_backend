package com.example.RecycleProject.manifest.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.auth.UserQueryPort;
import com.example.RecycleProject.catalog.WasteTypeQueryPort;
import com.example.RecycleProject.catalog.WasteTypeView;
import com.example.RecycleProject.company.CompanyQueryPort;
import com.example.RecycleProject.company.CompanyView;
import com.example.RecycleProject.company.PickupDefaults;
import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.manifest.ManifestSummary;
import com.example.RecycleProject.manifest.internal.domain.Manifest;
import com.example.RecycleProject.manifest.internal.domain.ManifestHistory;
import com.example.RecycleProject.manifest.internal.domain.Pickup;
import com.example.RecycleProject.manifest.internal.domain.Weighing;
import com.example.RecycleProject.manifest.internal.dto.ManifestDTO;
import com.example.RecycleProject.manifest.internal.repository.ManifestHistoryRepository;
import com.example.RecycleProject.manifest.internal.repository.WeighingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.example.RecycleProject.manifest.internal.domain.Manifests.toOffset;

/**
 * 엔티티 → 계약 §4 응답. 다른 모듈 정보(사업장 이름, 폐기물 종류, 사용자 이름)는 포트로 한 번에 모아 읽는다
 * (목록 N 건이어도 포트 호출은 종류별 1번).
 */
@Component
@RequiredArgsConstructor
class ManifestViewAssembler {

    private final CompanyQueryPort companyQueryPort;
    private final WasteTypeQueryPort wasteTypeQueryPort;
    private final UserQueryPort userQueryPort;
    private final WeighingRepository weighingRepository;
    private final ManifestHistoryRepository historyRepository;

    List<ManifestSummary> summaries(List<Manifest> manifests) {
        if (manifests.isEmpty()) return List.of();
        Lookups lookups = lookups(manifests);
        Map<Long, Weighing> weighings = weighingRepository
                .findByManifestIdIn(manifests.stream().map(Manifest::getId).toList()).stream()
                .collect(Collectors.toMap(Weighing::getManifestId, Function.identity()));
        return manifests.stream().map(m -> summary(m, lookups, weighings.get(m.getId()))).toList();
    }

    ManifestDTO.Detail detail(Manifest m, AuthenticatedActor actor) {
        Lookups lookups = lookups(List.of(m));
        Weighing weighing = weighingRepository.findByManifestId(m.getId()).orElse(null);
        ManifestSummary s = summary(m, lookups, weighing);

        List<ManifestHistory> rows = historyRepository.findByManifestIdOrderByIdAsc(m.getId());
        Map<Long, String> names = userQueryPort.findNames(rows.stream().map(ManifestHistory::getActorUserId).collect(Collectors.toSet()));
        List<ManifestDTO.HistoryView> history = rows.stream()
                .map(h -> new ManifestDTO.HistoryView(h.getFromStatus(), h.getToStatus(),
                        new ManifestDTO.ActorRef(h.getActorUserId(), names.get(h.getActorUserId())),
                        toOffset(h.getAt()), h.getMemo(), h.getKind()))
                .toList();

        ManifestDTO.WeighingView weighingView = (weighing == null) ? null : new ManifestDTO.WeighingView(
                weighing.getGrossKg(), weighing.getTareKg(), weighing.getNetKg(),
                toOffset(weighing.getWeighedAt()), weighing.getSource(), weighing.getScaleId(),
                weighing.getAllocation(), weighing.getTruckNetKg());

        boolean canWeigh = weighing == null
                && m.getStatus() == ManifestStatus.IN_TRANSIT
                && actor.role() == Role.PROCESSOR_STAFF
                && m.actsFor(actor);

        return new ManifestDTO.Detail(s.id(), s.status(), s.wasteType(), s.emitter(), s.transporter(), s.processor(),
                s.declaredKg(), s.netKg(), s.createdAt(), s.updatedAt(),
                m.getVersion(), m.getMemo(), weighingView, history,
                new ArrayList<>(m.allowedTransitionsFor(actor)), canWeigh,
                s.pickupDate(), s.window(), s.serviceMinutes());
    }

    private ManifestSummary summary(Manifest m, Lookups lookups, Weighing weighing) {
        Pickup pickup = Pickup.of(m, lookups.pickupDefaults.get(m.getEmitterId()));
        return new ManifestSummary(m.getId(), m.getStatus(), lookups.wasteTypes.get(m.getWasteTypeId()),
                lookups.company(m.getEmitterId()), lookups.company(m.getTransporterId()), lookups.company(m.getProcessorId()),
                m.getDeclaredKg(), weighing == null ? null : weighing.getNetKg(),
                toOffset(m.getCreatedAt()), toOffset(m.getUpdatedAt()),
                pickup.date(), new ManifestSummary.Window(pickup.open(), pickup.close()), pickup.serviceMinutes());
    }

    private Lookups lookups(List<Manifest> manifests) {
        Set<Long> companyIds = new HashSet<>();
        Set<Long> wasteTypeIds = new HashSet<>();
        Set<Long> emitterIds = new HashSet<>();
        for (Manifest m : manifests) {
            emitterIds.add(m.getEmitterId());
            companyIds.add(m.getEmitterId());
            companyIds.add(m.getProcessorId());
            if (m.getTransporterId() != null) companyIds.add(m.getTransporterId());
            wasteTypeIds.add(m.getWasteTypeId());
        }
        return new Lookups(companyQueryPort.findCompanies(companyIds), wasteTypeQueryPort.findWasteTypes(wasteTypeIds),
                companyQueryPort.findPickupDefaults(emitterIds));
    }

    private record Lookups(Map<Long, CompanyView> companies, Map<Long, WasteTypeView> wasteTypes,
                           Map<Long, PickupDefaults> pickupDefaults) {
        ManifestSummary.CompanyRef company(Long id) {
            CompanyView c = (id == null) ? null : companies.get(id);
            return (c == null) ? null : new ManifestSummary.CompanyRef(c.id(), c.name());
        }
    }
}
