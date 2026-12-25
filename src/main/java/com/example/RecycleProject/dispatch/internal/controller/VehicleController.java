package com.example.RecycleProject.dispatch.internal.controller;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.dispatch.internal.dto.DispatchDTO;
import com.example.RecycleProject.dispatch.internal.service.VehicleService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 차량 API (docs/w4-api-contract.md §4). 404 대상이 없으므로 역할은 @PreAuthorize 로 먼저 막는다. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/vehicles")
public class VehicleController {

    private final VehicleService vehicleService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'TRANSPORTER_STAFF')")
    public ResponseEntity<List<DispatchDTO.VehicleView>> vehicles(@RequestParam(required = false) Long transporterId,
                                                                  Authentication authentication) {
        return ResponseEntity.ok(vehicleService.list(transporterId, AuthenticatedActor.from(authentication)));
    }
}
