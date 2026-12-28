package com.example.RecycleProject.dispatch.internal.service;

import com.example.RecycleProject.dispatch.DispatchStatus;
import com.example.RecycleProject.dispatch.VehicleDispatchPort;
import com.example.RecycleProject.dispatch.internal.repository.DispatchRepository;
import com.example.RecycleProject.dispatch.internal.repository.RouteStopRepository;
import com.example.RecycleProject.dispatch.internal.repository.VehicleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
class VehicleDispatchAdapter implements VehicleDispatchPort {

    private final VehicleRepository vehicleRepository;
    private final DispatchRepository dispatchRepository;
    private final RouteStopRepository routeStopRepository;

    @Override
    public Optional<VehicleRef> findVehicle(String plate) {
        return vehicleRepository.findByPlate(plate).map(v -> new VehicleRef(v.getId(), v.getTransporterId()));
    }

    @Override
    public List<Long> confirmedManifestIds(Long vehicleId, LocalDate date) {
        return dispatchRepository.findByDateAndVehicles(date, List.of(vehicleId)).stream() // UNIQUE(vehicle, date) → 최대 1건
                .filter(d -> d.getStatus() == DispatchStatus.CONFIRMED)
                .flatMap(d -> d.manifestIds().stream())
                .toList();
    }

    @Override
    public Set<Long> dispatchedAmong(Collection<Long> manifestIds) {
        return manifestIds.isEmpty() ? Set.of() : new HashSet<>(routeStopRepository.findDispatchedAmong(manifestIds));
    }
}
