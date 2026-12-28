package com.example.RecycleProject.dispatch.internal.controller;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.dispatch.internal.dto.DispatchDTO;
import com.example.RecycleProject.dispatch.internal.service.DispatchService;
import com.example.RecycleProject.manifest.ManifestSummary;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 배차 API (docs/w4-api-contract.md §4, §4b, §4c).
 * 검사 순서 401 → 404 → 403 → 400 → 409 (§4c-2) 를 지키려고, 배차 · 차량을 읽어야 하는 요청은 역할 · 소속 검사를 서비스에서 한다.
 * 미배정 목록은 읽을 대상이 없어(404 없음) 역할만 @PreAuthorize 로 본다.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/dispatches")
public class DispatchController {

    private final DispatchService dispatchService;

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<DispatchDTO.DispatchView>> list(@RequestParam(required = false) String date, // 없거나 틀리면 400 INVALID_INPUT
                                                               @RequestParam(required = false) Long vehicleId,
                                                               Authentication authentication) {
        return ResponseEntity.ok(dispatchService.list(date, vehicleId, AuthenticatedActor.from(authentication)));
    }

    @GetMapping("/unassigned")
    @PreAuthorize("hasAnyRole('ADMIN', 'TRANSPORTER_STAFF')")
    public ResponseEntity<List<ManifestSummary>> unassigned(@RequestParam(required = false) Long processorId,
                                                            @RequestParam(required = false) String date) { // 틀리면 400 INVALID_INPUT
        return ResponseEntity.ok(dispatchService.unassigned(processorId, date));
    }

    @PostMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DispatchDTO.DispatchView> create(@RequestBody DispatchDTO.CreateRequest request,
                                                           Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(dispatchService.create(request, AuthenticatedActor.from(authentication)));
    }

    @PostMapping("/plan")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DispatchDTO.PlanResult> plan(@RequestBody DispatchDTO.PlanRequest request,
                                                       Authentication authentication) {
        return ResponseEntity.ok(dispatchService.plan(request, AuthenticatedActor.from(authentication)));
    }

    @PostMapping("/{id}/stops")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DispatchDTO.DispatchView> addStop(@PathVariable Long id,
                                                            @RequestBody DispatchDTO.AddStopRequest request,
                                                            Authentication authentication) {
        return ResponseEntity.ok(dispatchService.addStop(id, request, AuthenticatedActor.from(authentication)));
    }

    @DeleteMapping("/{id}/stops/{manifestId}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DispatchDTO.DispatchView> removeStop(@PathVariable Long id, @PathVariable Long manifestId,
                                                               @RequestParam(required = false) Long version, // 없으면 400 INVALID_INPUT
                                                               Authentication authentication) {
        return ResponseEntity.ok(dispatchService.removeStop(id, manifestId, version, AuthenticatedActor.from(authentication)));
    }

    @PostMapping("/{id}/confirm")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DispatchDTO.DispatchView> confirm(@PathVariable Long id,
                                                            @RequestBody DispatchDTO.ConfirmRequest request,
                                                            Authentication authentication) {
        return ResponseEntity.ok(dispatchService.confirm(id, request, AuthenticatedActor.from(authentication)));
    }
}
