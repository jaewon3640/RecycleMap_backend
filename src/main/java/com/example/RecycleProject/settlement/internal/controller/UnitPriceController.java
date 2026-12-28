package com.example.RecycleProject.settlement.internal.controller;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO;
import com.example.RecycleProject.settlement.internal.service.UnitPriceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 단가 API (docs/w5-api-contract.md §2 단가). */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/unit-prices")
public class UnitPriceController {

    private final UnitPriceService unitPriceService;

    @GetMapping
    @PreAuthorize("hasAnyRole('EMITTER_STAFF', 'TRANSPORTER_STAFF', 'PROCESSOR_STAFF', 'ADMIN')")
    public ResponseEntity<List<SettlementDTO.PriceView>> list(@RequestParam(required = false) Long wasteTypeId,
                                                              @RequestParam(required = false) String partyRole,
                                                              Authentication authentication) {
        return ResponseEntity.ok(unitPriceService.list(wasteTypeId, partyRole, AuthenticatedActor.from(authentication)));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<SettlementDTO.PriceView> create(@RequestBody SettlementDTO.PriceRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(unitPriceService.create(request));
    }
}
