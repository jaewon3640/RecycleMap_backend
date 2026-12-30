package com.example.RecycleProject.tracking.internal.controller;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.tracking.internal.dto.TrackingDTO;
import com.example.RecycleProject.tracking.internal.service.TrackingIngestService;
import com.example.RecycleProject.tracking.internal.service.TrackingQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 위치추적 · 관제 API (docs/w7-api-contract.md §2). 404 가 403 보다 먼저라서 역할 · 소속은 서비스가 본다. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/tracking")
public class TrackingController {

    private final TrackingIngestService ingestService;
    private final TrackingQueryService queryService;

    /** 202: 받아서 Kafka 에 넘겼다는 뜻. DB · 지도 반영은 소비자가 뒤이어 한다. */
    @PostMapping("/batch")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<TrackingDTO.BatchResult> batch(@RequestBody TrackingDTO.BatchRequest request, Authentication authentication) {
        return ResponseEntity.accepted().body(ingestService.ingest(request, AuthenticatedActor.from(authentication)));
    }

    @GetMapping("/positions")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<TrackingDTO.PositionView>> positions(Authentication authentication) {
        return ResponseEntity.ok(queryService.positions(AuthenticatedActor.from(authentication)));
    }

    @GetMapping("/vehicles/{vehicleId}/track")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<TrackingDTO.TrackView> track(@PathVariable Long vehicleId, @RequestParam(required = false) String date, // 없거나 틀리면 400 INVALID_INPUT
                                                       Authentication authentication) {
        return ResponseEntity.ok(queryService.track(vehicleId, date, AuthenticatedActor.from(authentication)));
    }

    @GetMapping("/control")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<TrackingDTO.ControlView> control(@RequestParam(required = false) String date, Authentication authentication) {
        return ResponseEntity.ok(queryService.control(date, AuthenticatedActor.from(authentication)));
    }
}
