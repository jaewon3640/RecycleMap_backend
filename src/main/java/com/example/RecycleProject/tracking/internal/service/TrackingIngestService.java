package com.example.RecycleProject.tracking.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.dispatch.TrackingDispatchPort;
import com.example.RecycleProject.dispatch.TrackingDispatchPort.TrackedVehicle;
import com.example.RecycleProject.tracking.internal.config.TrackingSettings;
import com.example.RecycleProject.tracking.internal.domain.PointCheck;
import com.example.RecycleProject.tracking.internal.domain.Tracks;
import com.example.RecycleProject.tracking.internal.dto.TrackingDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;

/** 위치 수집. 일부러 @Transactional 이 없다: 브로커 응답을 기다리는 동안 DB 커넥션을 쥐고 있지 않기 위해서다. */
@Service
@RequiredArgsConstructor
public class TrackingIngestService {

    private final TrackingDispatchPort dispatchPort;
    private final LocationPublisher publisher;
    private final TrackingSettings settings;

    /** 404 → 403 (자기 회사 차량의 운반자만, 관리자도 안 된다) → 400 */
    public TrackingDTO.BatchResult ingest(TrackingDTO.BatchRequest request, AuthenticatedActor actor) {
        TrackedVehicle vehicle = (request.vehicleId() == null) ? null : dispatchPort.findVehicle(request.vehicleId())
                .orElseThrow(() -> new ApiException(ErrorCode.VEHICLE_NOT_FOUND));
        if (actor.role() != Role.TRANSPORTER_STAFF || actor.companyId() == null
                || (vehicle != null && !actor.companyId().equals(vehicle.transporterId()))) {
            throw new ApiException(ErrorCode.ACCESS_DENIED);
        }
        if (vehicle == null) throw Tracks.invalid("vehicleId 는 필수입니다.");
        if (request.points() == null || request.points().isEmpty() || request.points().size() > settings.maxBatch()) {
            throw Tracks.invalid("points 는 1개 이상 " + settings.maxBatch() + "개 이하입니다.");
        }
        PointCheck check = PointCheck.of(vehicle.id(), request.points(), Instant.now());
        if (!check.accepted().isEmpty()) publisher.publish(check.accepted());
        return new TrackingDTO.BatchResult(check.accepted().size(), check.rejected());
    }
}
