package com.example.RecycleProject.dispatch.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.company.CompanyLocation;
import com.example.RecycleProject.company.CompanyQueryPort;
import com.example.RecycleProject.company.CompanyRole;
import com.example.RecycleProject.dispatch.internal.algorithm.Location;
import com.example.RecycleProject.dispatch.internal.domain.Dispatch;
import com.example.RecycleProject.dispatch.internal.domain.Dispatches;
import com.example.RecycleProject.dispatch.internal.domain.Vehicle;
import com.example.RecycleProject.dispatch.internal.dto.DispatchDTO;
import com.example.RecycleProject.dispatch.internal.repository.DispatchRepository;
import com.example.RecycleProject.dispatch.internal.repository.RouteStopRepository;
import com.example.RecycleProject.dispatch.internal.repository.VehicleRepository;
import com.example.RecycleProject.manifest.DispatchableManifest;
import com.example.RecycleProject.manifest.ManifestDispatchPort;
import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.manifest.ManifestSummary;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 배차: 조회 · 빈 배차 · 자동 배차 · 수동 배정(정지점 추가 · 삭제) · 확정.
 * 검사 순서 (docs/w4-api-contract.md §4c-2, W3 와 같은 원칙):
 * 401(Security entryPoint) → 404 → 403 → 400 INVALID_INPUT
 * → 409 ILLEGAL_TRANSITION → ALREADY_DISPATCHED → CAPACITY_EXCEEDED → TIME_WINDOW_VIOLATION → NOTHING_TO_DISPATCH
 * → 409 CONCURRENT_MODIFICATION (§4f-8).
 * 그래서 역할 · 소속 검사는 컨트롤러 @PreAuthorize 가 아니라 배차 · 차량을 읽은 뒤 여기서 한다.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class DispatchService {

    private final VehicleRepository vehicleRepository;
    private final DispatchRepository dispatchRepository;
    private final RouteStopRepository routeStopRepository;
    private final ManifestDispatchPort manifestPort;
    private final CompanyQueryPort companyQueryPort;
    private final DispatchViewAssembler assembler;
    private final RoutePlanner planner;

    // ───────────────────────── 조회 ─────────────────────────

    /** GET /api/dispatches?date=&vehicleId= : 관리자는 전체, 운반자는 자기 회사 차량만. */
    public List<DispatchDTO.DispatchView> list(String dateParam, Long vehicleId, AuthenticatedActor actor) {
        Vehicle vehicle = (vehicleId == null) ? null : loadVehicle(vehicleId); // 404
        checkVehicleActor(actor, vehicle);                                    // 403
        LocalDate date = parseDate(dateParam);                                // 400

        List<Dispatch> rows;
        if (vehicle != null) rows = dispatchRepository.findByDateAndVehicles(date, List.of(vehicle.getId()));
        else if (actor.isAdmin()) rows = dispatchRepository.findByDate(date);
        else rows = dispatchRepository.findByDateAndTransporter(date, actor.companyId());
        return assembler.views(rows);
    }

    /**
     * GET /api/dispatches/unassigned?processorId=&date= (§4b-1, §4c-5, §4e): REQUESTED 이면서 어느 배차에도 없는 인계서, id 오름차순.
     * date 가 있으면 pickupDate 가 null 이거나 그날인 것만. 역할(ADMIN · TRANSPORTER_STAFF)은 컨트롤러가 본다. W3 의 당사자 제한은 적용하지 않는다.
     */
    public List<ManifestSummary> unassigned(Long processorId, String dateParam) {
        LocalDate date = (dateParam == null) ? null : parseDate(dateParam);  // 400
        List<Long> requested = manifestPort.findRequested(processorId, date).stream().map(DispatchableManifest::id).toList();
        if (requested.isEmpty()) return List.of();
        Set<Long> dispatched = new HashSet<>(routeStopRepository.findDispatchedAmong(requested));
        return manifestPort.summaries(requested.stream().filter(id -> !dispatched.contains(id)).toList());
    }

    // ───────────────────────── 빈 배차 (§4b-3) ─────────────────────────

    @Transactional
    public DispatchDTO.DispatchView create(DispatchDTO.CreateRequest request, AuthenticatedActor actor) {
        Vehicle vehicle = (request.vehicleId() == null) ? null : loadVehicle(request.vehicleId()); // 404
        checkVehicleActor(actor, vehicle);                                                          // 403
        if (vehicle == null) throw Dispatches.invalid("vehicleId 는 필수입니다.");                  // 400
        if (request.date() == null) throw Dispatches.invalid("date 는 필수입니다.");
        requireProcessor(request.processorId());

        if (dispatchRepository.existsByVehicleIdAndDate(vehicle.getId(), request.date())) {      // 409
            throw new ApiException(ErrorCode.ALREADY_DISPATCHED, "이 차량은 " + request.date() + " 에 이미 배차가 있습니다.");
        }
        Dispatch dispatch = Dispatch.plan(vehicle, request.date(), request.processorId());
        try {
            dispatchRepository.saveAndFlush(dispatch);
        } catch (DataIntegrityViolationException e) { // 안전망: UNIQUE(vehicle_id, dispatch_date), 동시에 만든 경우
            throw new ApiException(ErrorCode.ALREADY_DISPATCHED, "이 차량은 " + request.date() + " 에 이미 배차가 있습니다.");
        }
        return assembler.view(dispatch);
    }

    // ───────────────────────── 자동 배차 ─────────────────────────

    /**
     * POST /api/dispatches/plan (ADMIN). 대상 = 그 처리 회사의 REQUESTED 인계서 중 어느 배차에도 없고 pickupDate 가 null 이거나 운행일인 것 (§4e).
     * timeWindows(기본 true)면 시간창 · 근무 시간을 지키며 짠다. stats 의 *WithoutTw 는 같은 입력을 시간창 없이 돌린 결과.
     * 같은 날짜 · 차량의 PLANNED 배차는 지우고 새로 짜고(그 안의 인계서도 다시 대상), CONFIRMED · DONE 차량은 뺀다.
     * 다 못 실으면 오류가 아니라 실을 수 있는 만큼 만들고 나머지를 unassigned 로 준다.
     */
    @Transactional
    public DispatchDTO.PlanResult plan(DispatchDTO.PlanRequest request, AuthenticatedActor actor) {
        List<Vehicle> fleet = (request.vehicleIds() == null)
                ? vehicleRepository.findAllByOrderByIdAsc()
                : loadVehicles(request.vehicleIds());                                   // 404
        if (!actor.isAdmin()) throw new ApiException(ErrorCode.ACCESS_DENIED);         // 403
        if (request.date() == null) throw Dispatches.invalid("date 는 필수입니다.");    // 400
        if (request.vehicleIds() != null && request.vehicleIds().isEmpty()) {
            throw Dispatches.invalid("vehicleIds 는 비어 있을 수 없습니다 (모든 차량이면 생략).");
        }
        CompanyLocation processor = requireProcessor(request.processorId());
        LocalDate date = request.date();

        List<Dispatch> existing = fleet.isEmpty() ? List.of()
                : dispatchRepository.findByDateAndVehicles(date, fleet.stream().map(Vehicle::getId).toList());
        List<Dispatch> replaced = existing.stream().filter(d -> d.getStatus().isEditable()).toList();
        Set<Long> locked = new HashSet<>();
        for (Dispatch d : existing) if (!d.getStatus().isEditable()) locked.add(d.getVehicle().getId());
        Set<Long> freed = new HashSet<>();
        for (Dispatch d : replaced) freed.addAll(d.manifestIds());

        List<DispatchableManifest> requested = manifestPort.findRequested(processor.id(), date);
        Set<Long> dispatched = requested.isEmpty() ? new HashSet<>()
                : new HashSet<>(routeStopRepository.findDispatchedAmong(requested.stream().map(DispatchableManifest::id).toList()));
        dispatched.removeAll(freed);
        List<DispatchableManifest> targets = requested.stream().filter(m -> !dispatched.contains(m.id())).toList();
        if (targets.isEmpty()) {                                                         // 409
            throw new ApiException(ErrorCode.NOTHING_TO_DISPATCH, "처리 회사 " + processor.id() + " 로 갈 REQUESTED 인계서가 없습니다.");
        }

        // 기존 PLANNED 배차를 먼저 지우고 DB 에 반영한다 (같은 인계서를 새 정지점으로 넣기 전에 UNIQUE(manifest_id) 를 비운다)
        dispatchRepository.deleteAll(replaced);
        flush();

        Map<Long, CompanyLocation> emitters = companyQueryPort.findLocations(
                targets.stream().map(DispatchableManifest::emitterId).toList());
        List<RoutePlanner.Stop> stops = new ArrayList<>();
        List<Long> unassigned = new ArrayList<>();
        for (DispatchableManifest m : targets) {
            CompanyLocation e = emitters.get(m.emitterId());
            if (e == null || !e.hasCoordinates()) unassigned.add(m.id()); // 좌표 없는 배출 회사는 경로에 넣을 수 없다
            else stops.add(stop(m, new Location(e.lat(), e.lng())));
        }
        int noCoordinates = unassigned.size();
        List<Vehicle> available = fleet.stream().filter(v -> !locked.contains(v.getId())).toList();
        RoutePlanner.AutoPlan plan = planner.plan(available, location(processor), stops, date, request.useTimeWindows());
        unassigned.addAll(plan.unassigned());
        unassigned.sort(Long::compareTo);

        Map<Long, BigDecimal> kg = new HashMap<>();
        for (DispatchableManifest m : targets) kg.put(m.id(), m.declaredKg());
        List<Dispatch> created = new ArrayList<>();
        long waitMinutes = 0;
        for (RoutePlanner.Route route : plan.routes()) {
            Dispatch d = Dispatch.plan(route.vehicle(), date, processor.id());
            d.applyRoute(route.manifestIds(), route.times(), sum(route.manifestIds(), kg), route.totalMeters(), route.processorArrival());
            created.add(dispatchRepository.save(d));
            waitMinutes += route.waitMinutes();
        }
        flushNew();
        return new DispatchDTO.PlanResult(date, assembler.views(created), unassigned,
                new DispatchDTO.PlanStats(plan.totalMeters(), created.size(), plan.elapsedMs(), plan.savingsOnlyMeters(),
                        plan.vehicleCountWithoutTw(), plan.totalMetersWithoutTw(), waitMinutes,
                        unassigned.size(), noCoordinates + plan.unassignedCountWithoutTw()));
    }

    // ───────────────────────── 수동 배정 ─────────────────────────

    /**
     * POST /api/dispatches/{id}/stops : seq 가 null 이면 시간창을 지키는 자리 중 cheapest insertion, 아니면 그 자리(1..n+1).
     * 넣은 뒤 경로가 시간창 · 근무 시간을 어기면 409 TIME_WINDOW_VIOLATION — timeWindows=false 로 짠 배차도 검사한다 (§4f-6).
     */
    @Transactional
    public DispatchDTO.DispatchView addStop(Long dispatchId, DispatchDTO.AddStopRequest request, AuthenticatedActor actor) {
        Dispatch dispatch = loadDispatch(dispatchId);                         // 404
        checkVehicleActor(actor, dispatch.getVehicle());                      // 403

        // 400
        if (request.manifestId() == null) throw Dispatches.invalid("manifestId 는 필수입니다.");
        if (request.version() == null) throw Dispatches.invalid("version 은 필수입니다.");
        DispatchableManifest manifest = manifestPort.findManifests(List.of(request.manifestId())).get(request.manifestId());
        if (manifest == null) throw Dispatches.invalid("manifestId " + request.manifestId() + " 인계서가 없습니다.");
        if (!manifest.processorId().equals(dispatch.getProcessorId())) {
            throw Dispatches.invalid("인계서의 처리 회사가 배차의 처리 회사와 다릅니다.");
        }
        if (manifest.pickupDate() != null && !manifest.pickupDate().equals(dispatch.getDate())) { // §4f-7
            throw Dispatches.invalid("인계서의 수거 희망일 " + manifest.pickupDate() + " 이 배차 운행일 " + dispatch.getDate() + " 과 다릅니다.");
        }
        int size = dispatch.getStops().size();
        if (request.seq() != null && (request.seq() < 1 || request.seq() > size + 1)) {
            throw Dispatches.invalid("seq 는 1 이상 " + (size + 1) + " 이하입니다.");
        }

        // 409
        dispatch.checkEditable();
        if (manifest.status() != ManifestStatus.REQUESTED) {
            throw new ApiException(ErrorCode.ILLEGAL_TRANSITION, manifest.status() + " 인계서는 배차할 수 없습니다 (REQUESTED 만).");
        }
        if (routeStopRepository.existsByManifestId(manifest.id())) throw new ApiException(ErrorCode.ALREADY_DISPATCHED);
        BigDecimal assigned = dispatch.getAssignedKg().add(manifest.declaredKg());
        if (assigned.compareTo(dispatch.getVehicle().getCapacityKg()) > 0) {
            throw new ApiException(ErrorCode.CAPACITY_EXCEEDED,
                    "적재 " + assigned + "kg 이 차량 용량 " + dispatch.getVehicle().getCapacityKg() + "kg 을 넘습니다.");
        }

        List<Long> order = new ArrayList<>(dispatch.manifestIds());
        Map<Long, DispatchableManifest> manifests = new HashMap<>(manifestPort.findManifests(order));
        manifests.put(manifest.id(), manifest);
        Map<Long, CompanyLocation> places = locations(manifests.values(), dispatch.getProcessorId());
        Location processor = location(places.get(dispatch.getProcessorId()));
        List<RoutePlanner.Stop> current = order.stream().map(id -> stop(manifests.get(id), places)).toList();
        int index = (request.seq() != null)
                ? request.seq() - 1
                : planner.cheapestFeasibleIndex(dispatch.getVehicle(), processor, current, stop(manifest, places));
        if (index < 0) {                                                       // 409 TIME_WINDOW_VIOLATION
            throw new ApiException(ErrorCode.TIME_WINDOW_VIOLATION,
                    "인계서 " + manifest.id() + " 를 시간창 · 근무 시간을 지키며 넣을 자리가 없습니다.");
        }
        order.add(index, manifest.id());
        RoutePlanner.Route route = planner.route(dispatch.getVehicle(), processor,
                order.stream().map(id -> stop(manifests.get(id), places)).toList(), dispatch.getDate());
        if (route.violation() != null) throw timeWindowViolation(route.violation());
        checkVersion(dispatch, request.version());                            // 409 CONCURRENT_MODIFICATION

        apply(dispatch, route, manifests);
        flushNew();
        return assembler.view(dispatch);
    }

    /** DELETE /api/dispatches/{id}/stops/{manifestId}?version= */
    @Transactional
    public DispatchDTO.DispatchView removeStop(Long dispatchId, Long manifestId, Long version, AuthenticatedActor actor) {
        Dispatch dispatch = loadDispatch(dispatchId);                         // 404
        checkVehicleActor(actor, dispatch.getVehicle());                      // 403
        if (version == null) throw Dispatches.invalid("version 은 필수입니다."); // 400
        if (!dispatch.contains(manifestId)) {
            throw Dispatches.invalid("인계서 " + manifestId + " 는 이 배차의 정지점이 아닙니다.");
        }
        dispatch.checkEditable();                                             // 409
        checkVersion(dispatch, version);

        detach(dispatch, manifestId);
        flush();
        return assembler.view(dispatch);
    }

    /**
     * 인계서 취소(W3 /transitions → CANCELLED)의 뒤처리 (계약 §4d). {@link ManifestCancelledListener} 가 같은 트랜잭션에서 부른다.
     * PLANNED 배차에 들어 있으면 정지점을 빼고 seq · assignedKg · totalMeters · eta 를 다시 계산한다(version 이 오른다).
     * CONFIRMED · DONE 배차는 수정할 수 없으므로 그대로 둔다. 배차 version 충돌이면 409 → 취소까지 함께 롤백.
     */
    @Transactional
    public void onManifestCancelled(Long manifestId) {
        routeStopRepository.findByManifestId(manifestId)
                .map(stop -> stop.getDispatch())
                .filter(d -> d.getStatus().isEditable())
                .ifPresent(d -> {
                    detach(d, manifestId);
                    flush();
                });
    }

    /** 정지점 하나를 빼고 남은 순서 그대로 다시 잰다. */
    private void detach(Dispatch dispatch, Long manifestId) {
        List<Long> order = new ArrayList<>(dispatch.manifestIds());
        order.remove(manifestId);
        Map<Long, DispatchableManifest> manifests = manifestPort.findManifests(order);
        Map<Long, CompanyLocation> places = locations(manifests.values(), dispatch.getProcessorId());
        reroute(dispatch, order, manifests, places, location(places.get(dispatch.getProcessorId())));
    }

    // ───────────────────────── 확정 ─────────────────────────

    /**
     * POST /api/dispatches/{id}/confirm (ADMIN): PLANNED → CONFIRMED, 정지점의 인계서를 모두 REQUESTED → ASSIGNED
     * (운반 회사 = 차량 소속). 한 트랜잭션이라 인계서 하나라도 실패하면 배차 상태 · 다른 인계서 전이 · 이력이 모두 롤백된다.
     */
    @Transactional
    public DispatchDTO.DispatchView confirm(Long dispatchId, DispatchDTO.ConfirmRequest request, AuthenticatedActor actor) {
        Dispatch dispatch = loadDispatch(dispatchId);                         // 404
        if (!actor.isAdmin()) throw new ApiException(ErrorCode.ACCESS_DENIED); // 403
        if (request.version() == null) throw Dispatches.invalid("version 은 필수입니다."); // 400

        // 409
        dispatch.checkEditable();
        List<Long> manifestIds = dispatch.manifestIds();
        if (manifestIds.isEmpty()) throw new ApiException(ErrorCode.NOTHING_TO_DISPATCH, "정지점이 없는 배차는 확정할 수 없습니다.");
        Map<Long, DispatchableManifest> manifests = manifestPort.findManifests(manifestIds);
        for (Long id : manifestIds) {
            DispatchableManifest m = manifests.get(id);
            if (m == null || m.status() != ManifestStatus.REQUESTED) {
                throw new ApiException(ErrorCode.ILLEGAL_TRANSITION,
                        "인계서 " + id + " 가 REQUESTED 가 아니라 확정할 수 없습니다" + (m == null ? "." : " (" + m.status() + ")."));
            }
        }
        checkVersion(dispatch, request.version());                            // 409 CONCURRENT_MODIFICATION

        dispatch.confirm();
        flush(); // 배차 UPDATE(version) 먼저: 동시에 확정한 다른 요청은 여기서 409
        Long transporterId = dispatch.getVehicle().getTransporterId();
        String memo = "배차 #" + dispatch.getId() + " 확정";
        for (Long id : manifestIds) {
            manifestPort.assign(id, transporterId, actor, memo); // 실패하면 예외 → 전체 롤백
        }
        return assembler.view(dispatch);
    }

    // ───────────────────────── helpers ─────────────────────────

    /** 남은 순서 그대로 다시 잰다. 빼기 · 취소는 시간창을 어겨도 막지 않는다(이미 늦던 경로일 수 있다). */
    private void reroute(Dispatch dispatch, List<Long> order, Map<Long, DispatchableManifest> manifests,
                         Map<Long, CompanyLocation> places, Location processor) {
        RoutePlanner.Route route = planner.route(dispatch.getVehicle(), processor,
                order.stream().map(id -> stop(manifests.get(id), places)).toList(), dispatch.getDate());
        apply(dispatch, route, manifests);
    }

    private static void apply(Dispatch dispatch, RoutePlanner.Route route, Map<Long, DispatchableManifest> manifests) {
        Map<Long, BigDecimal> kg = new HashMap<>();
        manifests.values().forEach(m -> kg.put(m.id(), m.declaredKg()));
        dispatch.applyRoute(route.manifestIds(), route.times(), sum(route.manifestIds(), kg), route.totalMeters(),
                route.processorArrival());
    }

    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");

    /** 409 메시지: 어느 정지점이 몇 분 늦는지 (§4e) */
    private static ApiException timeWindowViolation(RoutePlanner.Violation v) {
        String where = (v.manifestId() == null)
                ? "처리시설 도착 " + v.arrival().format(HHMM) + " 이 차량 근무 종료 " + v.limit().format(HHMM)
                : "정지점 seq " + (v.index() + 1) + " (인계서 " + v.manifestId() + ") 도착 " + v.arrival().format(HHMM)
                  + " 이 시간창 마감 " + v.limit().format(HHMM);
        return new ApiException(ErrorCode.TIME_WINDOW_VIOLATION, where + " 보다 " + v.lateMinutes() + "분 늦습니다.");
    }

    private static RoutePlanner.Stop stop(DispatchableManifest m, Location location) {
        return new RoutePlanner.Stop(m.id(), location, m.declaredKg().doubleValue(),
                m.windowOpen(), m.windowClose(), m.serviceMinutes());
    }

    private static RoutePlanner.Stop stop(DispatchableManifest m, Map<Long, CompanyLocation> places) {
        return stop(m, stopLocation(m, places));
    }

    private Map<Long, CompanyLocation> locations(Iterable<DispatchableManifest> manifests, Long processorId) {
        Set<Long> ids = new HashSet<>();
        ids.add(processorId);
        manifests.forEach(m -> ids.add(m.emitterId()));
        return companyQueryPort.findLocations(ids);
    }

    private static Location stopLocation(DispatchableManifest m, Map<Long, CompanyLocation> places) {
        CompanyLocation e = (m == null) ? null : places.get(m.emitterId());
        if (e == null || !e.hasCoordinates()) {
            throw Dispatches.invalid("인계서 " + (m == null ? "?" : m.id()) + " 의 배출 회사 좌표가 없습니다.");
        }
        return new Location(e.lat(), e.lng());
    }

    private static Location location(CompanyLocation c) {
        if (c == null || !c.hasCoordinates()) throw Dispatches.invalid("처리 회사 좌표가 없습니다.");
        return new Location(c.lat(), c.lng());
    }

    private static BigDecimal sum(List<Long> manifestIds, Map<Long, BigDecimal> kg) {
        BigDecimal total = BigDecimal.ZERO;
        for (Long id : manifestIds) total = total.add(kg.getOrDefault(id, BigDecimal.ZERO));
        return total;
    }

    /** 관리자, 또는 그 차량 소속 회사의 운반자(차량이 정해지지 않았으면 운반자 역할만 본다). 아니면 403. */
    static void checkVehicleActor(AuthenticatedActor actor, Vehicle vehicle) {
        if (actor.isAdmin()) return;
        boolean ok = actor.role() == Role.TRANSPORTER_STAFF && actor.companyId() != null
                && (vehicle == null || vehicle.belongsTo(actor.companyId()));
        if (!ok) throw new ApiException(ErrorCode.ACCESS_DENIED);
    }

    /** processorId 필수 · PROCESSOR 사업장 · 좌표 있음. 아니면 400 (W3 와 같이 본문의 참조 id 오류는 400). */
    private CompanyLocation requireProcessor(Long processorId) {
        CompanyLocation c = (processorId == null) ? null
                : companyQueryPort.findLocations(List.of(processorId)).get(processorId);
        if (c == null || c.role() != CompanyRole.PROCESSOR) {
            throw Dispatches.invalid("processorId 가 없거나 PROCESSOR 사업장이 아닙니다.");
        }
        if (!c.hasCoordinates()) throw Dispatches.invalid("처리 회사 좌표가 없습니다.");
        return c;
    }

    private Vehicle loadVehicle(Long vehicleId) {
        return vehicleRepository.findById(vehicleId).orElseThrow(() -> new ApiException(ErrorCode.VEHICLE_NOT_FOUND));
    }

    private List<Vehicle> loadVehicles(List<Long> vehicleIds) {
        List<Vehicle> vehicles = new ArrayList<>();
        for (Long id : new LinkedHashSet<>(vehicleIds)) {
            if (id == null) throw Dispatches.invalid("vehicleIds 에 null 이 있습니다.");
            vehicles.add(loadVehicle(id));
        }
        return vehicles;
    }

    private Dispatch loadDispatch(Long dispatchId) {
        return dispatchRepository.findById(dispatchId).orElseThrow(() -> new ApiException(ErrorCode.DISPATCH_NOT_FOUND));
    }

    private static LocalDate parseDate(String date) {
        if (date == null || date.isBlank()) throw Dispatches.invalid("date 는 필수입니다.");
        try {
            return LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            throw Dispatches.invalid("date 는 yyyy-MM-dd 형식입니다.");
        }
    }

    private static void checkVersion(Dispatch dispatch, Long expected) {
        if (!dispatch.getVersion().equals(expected)) throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION);
    }

    /** 배차 UPDATE / DELETE 를 지금 보낸다. 다른 트랜잭션이 먼저 바꿨으면(@Version) 409 CONCURRENT_MODIFICATION. */
    private void flush() {
        try {
            dispatchRepository.flush();
        } catch (OptimisticLockingFailureException | jakarta.persistence.OptimisticLockException e) {
            throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }

    /** 정지점 INSERT 가 섞인 flush. 동시에 같은 인계서를 다른 배차에 넣었으면 UNIQUE(manifest_id) → 409 ALREADY_DISPATCHED. */
    private void flushNew() {
        try {
            flush();
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(ErrorCode.ALREADY_DISPATCHED);
        }
    }
}
