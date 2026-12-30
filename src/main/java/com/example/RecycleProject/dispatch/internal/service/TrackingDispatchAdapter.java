package com.example.RecycleProject.dispatch.internal.service;

import com.example.RecycleProject.company.CompanyLocation;
import com.example.RecycleProject.company.CompanyQueryPort;
import com.example.RecycleProject.dispatch.DispatchStatus;
import com.example.RecycleProject.dispatch.TrackingDispatchPort;
import com.example.RecycleProject.dispatch.internal.domain.Dispatch;
import com.example.RecycleProject.dispatch.internal.domain.Dispatches;
import com.example.RecycleProject.dispatch.internal.domain.RouteStop;
import com.example.RecycleProject.dispatch.internal.domain.Vehicle;
import com.example.RecycleProject.dispatch.internal.repository.DispatchRepository;
import com.example.RecycleProject.dispatch.internal.repository.VehicleRepository;
import com.example.RecycleProject.manifest.DispatchableManifest;
import com.example.RecycleProject.manifest.ManifestDispatchPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
class TrackingDispatchAdapter implements TrackingDispatchPort {

    private final VehicleRepository vehicleRepository;
    private final DispatchRepository dispatchRepository;
    private final ManifestDispatchPort manifestPort;
    private final CompanyQueryPort companyQueryPort;

    @Override
    public Optional<TrackedVehicle> findVehicle(Long vehicleId) {
        return vehicleRepository.findById(vehicleId).map(TrackingDispatchAdapter::view);
    }

    @Override
    public List<TrackedVehicle> findVehicles(Long transporterId) {
        List<Vehicle> vehicles = (transporterId == null) ? vehicleRepository.findAllByOrderByIdAsc()
                : vehicleRepository.findByTransporterIdOrderByIdAsc(transporterId);
        return vehicles.stream().map(TrackingDispatchAdapter::view).toList();
    }

    @Override
    public Map<Long, Long> confirmedDispatchIds(Collection<Long> vehicleIds, LocalDate date) {
        if (vehicleIds.isEmpty()) return Map.of();
        return dispatchRepository.findByDateAndVehicles(date, vehicleIds).stream() // UNIQUE(vehicle, date) → 차량마다 최대 1건
                .filter(d -> d.getStatus() == DispatchStatus.CONFIRMED)
                .collect(Collectors.toMap(d -> d.getVehicle().getId(), Dispatch::getId));
    }

    /** 인계서 상태와 사업장(배출 회사 · 처리시설) 위치는 배차가 몇 건이든 한 번에 모아 읽는다. */
    @Override
    public List<Route> findRoutes(LocalDate date, Long transporterId) {
        List<Dispatch> dispatches = (transporterId == null) ? dispatchRepository.findByDate(date)
                : dispatchRepository.findByDateAndTransporter(date, transporterId);
        Map<Long, DispatchableManifest> manifests = manifestPort.findManifests(
                dispatches.stream().flatMap(d -> d.manifestIds().stream()).collect(Collectors.toSet()));
        Map<Long, CompanyLocation> companies = companyQueryPort.findLocations(Stream.concat(
                manifests.values().stream().map(DispatchableManifest::emitterId), dispatches.stream().map(Dispatch::getProcessorId)).collect(Collectors.toSet()));
        return dispatches.stream()
                .map(d -> new Route(d.getId(), d.getVehicle().getId(), d.getVehicle().getPlate(), d.getStatus(),
                        new Depot(d.getVehicle().getDepotLat(), d.getVehicle().getDepotLng()),
                        d.getStops().stream().map(s -> stop(s, manifests, companies)).toList(), processor(companies.get(d.getProcessorId()))))
                .toList();
    }

    private static Processor processor(CompanyLocation c) {
        return (c == null) ? null : new Processor(c.id(), c.name(), c.lat(), c.lng());
    }

    private static Stop stop(RouteStop s, Map<Long, DispatchableManifest> manifests, Map<Long, CompanyLocation> companies) {
        DispatchableManifest m = manifests.get(s.getManifestId());
        CompanyLocation e = (m == null) ? null : companies.get(m.emitterId());
        return new Stop(s.getSeq(), s.getManifestId(), (e == null) ? null : e.lat(), (e == null) ? null : e.lng(),
                Dispatches.toOffset(s.getEta()), (m == null) ? null : m.status());
    }

    private static TrackedVehicle view(Vehicle v) {
        return new TrackedVehicle(v.getId(), v.getPlate(), v.getTransporterId());
    }
}
