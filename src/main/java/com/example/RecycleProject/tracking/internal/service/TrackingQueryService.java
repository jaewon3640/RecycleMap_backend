package com.example.RecycleProject.tracking.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.dispatch.TrackingDispatchPort;
import com.example.RecycleProject.dispatch.TrackingDispatchPort.Route;
import com.example.RecycleProject.dispatch.TrackingDispatchPort.TrackedVehicle;
import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.tracking.internal.config.TrackingSettings;
import com.example.RecycleProject.tracking.internal.domain.Position;
import com.example.RecycleProject.tracking.internal.domain.RouteSummary;
import com.example.RecycleProject.tracking.internal.domain.TrackPoint;
import com.example.RecycleProject.tracking.internal.domain.Tracks;
import com.example.RecycleProject.tracking.internal.dto.TrackingDTO;
import com.example.RecycleProject.tracking.internal.dto.TrackingDTO.Source;
import com.example.RecycleProject.tracking.internal.repository.LocationRepository;
import com.example.RecycleProject.tracking.internal.repository.ManifestStatusStore;
import com.example.RecycleProject.tracking.internal.repository.PositionStore;
import com.example.RecycleProject.tracking.internal.repository.RouteSummaryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 관제 화면 조회. 관리자는 전체, 운반자는 자기 회사 차량만. */
@Service
@RequiredArgsConstructor
public class TrackingQueryService {

    private final TrackingDispatchPort dispatchPort;
    private final PositionStore positionStore;
    private final ManifestStatusStore statusStore;
    private final LocationRepository locationRepository;
    private final RouteSummaryRepository summaryRepository;
    private final TrackingSettings settings;

    /** 위치는 Redis 에서만, 번호판과 소속은 차량 표에서 (§3b-7). 위치가 없는 차량은 뺀다. */
    public List<TrackingDTO.PositionView> positions(AuthenticatedActor actor) {
        List<TrackedVehicle> vehicles = dispatchPort.findVehicles(scope(actor));
        Map<Long, Position> positions = positionStore.find(vehicles.stream().map(TrackedVehicle::id).toList());
        Instant staleBefore = Instant.now().minus(settings.staleAfter());
        return vehicles.stream().filter(v -> positions.containsKey(v.id())).map(v -> {
            Position p = positions.get(v.id());
            return new TrackingDTO.PositionView(v.id(), v.plate(), v.transporterId(), p.lat(), p.lng(), p.speedKmh(), p.heading(),
                    Tracks.toOffset(p.recordedAt()), p.dispatchId(), p.recordedAt().isBefore(staleBefore));
        }).toList();
    }

    /** 보존 기간 안(오늘 ~ retentionDays 일 전)은 원본, 그 전은 요약. 정리 잡이 아직 안 돌아 원본만 있으면 원본 (§3b-10). */
    public TrackingDTO.TrackView track(Long vehicleId, String dateParam, AuthenticatedActor actor) {
        TrackedVehicle vehicle = dispatchPort.findVehicle(vehicleId)
                .orElseThrow(() -> new ApiException(ErrorCode.VEHICLE_NOT_FOUND)); // 404
        Long company = scope(actor);                                               // 403
        if (company != null && !company.equals(vehicle.transporterId())) throw new ApiException(ErrorCode.ACCESS_DENIED);
        LocalDate date = Tracks.parseDate(dateParam);                              // 400
        LocalDate today = Tracks.today();
        if (date.isAfter(today)) throw Tracks.invalid("date 는 오늘까지입니다.");

        if (!date.isBefore(today.minusDays(settings.retentionDays()))) {
            return view(vehicleId, date, Source.RAW, locationRepository.findTrack(vehicleId, date), null);
        }
        Optional<RouteSummary> summary = summaryRepository.find(vehicleId, date);
        if (summary.isPresent()) return view(vehicleId, date, Source.SUMMARY, summary.get().simplifiedPath(), summary.get());
        List<TrackPoint> raw = locationRepository.findTrack(vehicleId, date);
        return view(vehicleId, date, raw.isEmpty() ? Source.SUMMARY : Source.RAW, raw, null);
    }

    /** 인계서 상태는 Redis 를 먼저 보고, 없으면 DB 값 (계약 §2-5). */
    public TrackingDTO.ControlView control(String dateParam, AuthenticatedActor actor) {
        Long company = scope(actor);
        LocalDate date = (dateParam == null) ? Tracks.today() : Tracks.parseDate(dateParam);
        List<Route> routes = dispatchPort.findRoutes(date, company);
        Map<Long, ManifestStatus> live = statusStore.find(routes.stream().flatMap(r -> r.stops().stream())
                .map(TrackingDispatchPort.Stop::manifestId).toList());
        return new TrackingDTO.ControlView(date, routes.stream()
                .map(r -> new TrackingDTO.DispatchView(r.dispatchId(), r.vehicleId(), r.plate(), r.status(),
                        new TrackingDTO.DepotView(r.depot().lat(), r.depot().lng()), r.stops().stream()
                        .map(s -> new TrackingDTO.StopView(s.seq(), s.manifestId(), s.lat(), s.lng(), s.eta(),
                                live.getOrDefault(s.manifestId(), s.manifestStatus())))
                        .toList(), processor(r.processor())))
                .toList());
    }

    private static TrackingDTO.ProcessorView processor(TrackingDispatchPort.Processor p) {
        return (p == null) ? null : new TrackingDTO.ProcessorView(p.id(), p.name(), p.lat(), p.lng());
    }

    /** 볼 수 있는 운반 회사. null = 전체(관리자). 그 밖의 역할은 403. */
    private static Long scope(AuthenticatedActor actor) {
        if (actor.isAdmin()) return null;
        if (actor.role() != Role.TRANSPORTER_STAFF || actor.companyId() == null) throw new ApiException(ErrorCode.ACCESS_DENIED);
        return actor.companyId();
    }

    private static TrackingDTO.TrackView view(Long vehicleId, LocalDate date, Source source, List<TrackPoint> points, RouteSummary s) {
        return new TrackingDTO.TrackView(vehicleId, date, source,
                points.stream().map(p -> new TrackingDTO.PointView(Tracks.toOffset(p.recordedAt()), p.lat(), p.lng(), p.speedKmh())).toList(),
                (s == null) ? null : new TrackingDTO.SummaryView(s.pointCount(), BigDecimal.valueOf(s.distanceKm()).setScale(3, RoundingMode.HALF_UP),
                        Tracks.toOffset(s.firstAt()), Tracks.toOffset(s.lastAt()), s.maxSpeedKmh()));
    }
}
