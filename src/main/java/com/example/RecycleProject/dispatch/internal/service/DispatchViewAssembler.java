package com.example.RecycleProject.dispatch.internal.service;

import com.example.RecycleProject.company.CompanyLocation;
import com.example.RecycleProject.company.CompanyQueryPort;
import com.example.RecycleProject.dispatch.internal.domain.Dispatch;
import com.example.RecycleProject.dispatch.internal.domain.Dispatches;
import com.example.RecycleProject.dispatch.internal.domain.RouteStop;
import com.example.RecycleProject.dispatch.internal.domain.Vehicle;
import com.example.RecycleProject.dispatch.internal.dto.DispatchDTO;
import com.example.RecycleProject.manifest.DispatchableManifest;
import com.example.RecycleProject.manifest.ManifestDispatchPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 엔티티 → 계약 §4 응답. 다른 모듈 정보(사업장 이름 · 위치, 인계서 신고량 · 배출 회사)는 포트로 한 번에 모아 읽는다
 * (배차 N 건이어도 포트 호출은 종류별 1번).
 */
@Component
@RequiredArgsConstructor
class DispatchViewAssembler {

    private final CompanyQueryPort companyQueryPort;
    private final ManifestDispatchPort manifestPort;

    DispatchDTO.DispatchView view(Dispatch dispatch) {
        return views(List.of(dispatch)).get(0);
    }

    List<DispatchDTO.DispatchView> views(List<Dispatch> dispatches) {
        if (dispatches.isEmpty()) return List.of();
        Set<Long> manifestIds = new HashSet<>();
        for (Dispatch d : dispatches) manifestIds.addAll(d.manifestIds());
        Map<Long, DispatchableManifest> manifests = manifestPort.findManifests(manifestIds);

        Set<Long> companyIds = new HashSet<>();
        for (Dispatch d : dispatches) {
            companyIds.add(d.getProcessorId());
            companyIds.add(d.getVehicle().getTransporterId());
        }
        manifests.values().forEach(m -> companyIds.add(m.emitterId()));
        Map<Long, CompanyLocation> companies = companyQueryPort.findLocations(companyIds);

        return dispatches.stream().map(d -> view(d, manifests, companies)).toList();
    }

    List<DispatchDTO.VehicleView> vehicles(List<Vehicle> vehicles) {
        if (vehicles.isEmpty()) return List.of();
        Map<Long, CompanyLocation> companies = companyQueryPort.findLocations(
                vehicles.stream().map(Vehicle::getTransporterId).toList());
        return vehicles.stream()
                .map(v -> new DispatchDTO.VehicleView(v.getId(), ref(companies.get(v.getTransporterId()), v.getTransporterId()),
                        v.getPlate(), v.getCapacityKg(), depot(v), v.getShiftStart(), v.getShiftEnd()))
                .toList();
    }

    private DispatchDTO.DispatchView view(Dispatch d, Map<Long, DispatchableManifest> manifests,
                                          Map<Long, CompanyLocation> companies) {
        Vehicle v = d.getVehicle();
        DispatchDTO.DispatchVehicle vehicle = new DispatchDTO.DispatchVehicle(v.getId(), v.getPlate(), v.getCapacityKg(),
                ref(companies.get(v.getTransporterId()), v.getTransporterId()), depot(v));

        List<DispatchDTO.StopView> stops = d.getStops().stream().map(s -> stop(s, manifests, companies)).toList();

        CompanyLocation p = companies.get(d.getProcessorId());
        DispatchDTO.ProcessorView processor = (p == null)
                ? new DispatchDTO.ProcessorView(d.getProcessorId(), null, null, null)
                : new DispatchDTO.ProcessorView(p.id(), p.name(), p.lat(), p.lng());

        return new DispatchDTO.DispatchView(d.getId(), d.getDate(), d.getStatus(), d.getVersion(), vehicle,
                d.getAssignedKg(), d.getTotalMeters(), stops, processor, Dispatches.toOffset(d.getProcessorArrival()));
    }

    private static DispatchDTO.StopView stop(RouteStop s, Map<Long, DispatchableManifest> manifests,
                                             Map<Long, CompanyLocation> companies) {
        DispatchableManifest m = manifests.get(s.getManifestId());
        CompanyLocation e = (m == null) ? null : companies.get(m.emitterId());
        return new DispatchDTO.StopView(s.getSeq(), s.getManifestId(),
                (m == null) ? null : ref(e, m.emitterId()),
                (e == null) ? null : e.lat(), (e == null) ? null : e.lng(),
                (m == null) ? null : m.declaredKg(),
                Dispatches.toOffset(s.getEta()),
                Dispatches.toOffset(s.getArrival()), Dispatches.toOffset(s.getEta()), Dispatches.toOffset(s.getDeparture()),
                (m == null) ? null : new DispatchDTO.Window(m.windowOpen(), m.windowClose()),
                s.getWaitMinutes());
    }

    private static DispatchDTO.Ref ref(CompanyLocation c, Long id) {
        return new DispatchDTO.Ref(id, (c == null) ? null : c.name());
    }

    private static DispatchDTO.Point depot(Vehicle v) {
        return new DispatchDTO.Point(v.getDepotLat(), v.getDepotLng());
    }
}
