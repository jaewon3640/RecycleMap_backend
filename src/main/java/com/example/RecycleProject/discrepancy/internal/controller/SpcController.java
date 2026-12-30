package com.example.RecycleProject.discrepancy.internal.controller;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.discrepancy.internal.dto.DiscrepancyDTO;
import com.example.RecycleProject.discrepancy.internal.service.SpcService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** SPC 관리도 API (docs/w6-api-contract.md §4). */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/spc")
public class SpcController {

    private final SpcService spcService;

    @GetMapping("/generators/{generatorId}/chart")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DiscrepancyDTO.ChartView> chart(@PathVariable Long generatorId, @RequestParam(required = false) String from,
                                                          @RequestParam(required = false) String to, Authentication authentication) {
        return ResponseEntity.ok(spcService.chart(generatorId, from, to, AuthenticatedActor.from(authentication)));
    }

    @GetMapping("/summary")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<DiscrepancyDTO.SummaryRow>> summary(@RequestParam(required = false) String period) {
        return ResponseEntity.ok(spcService.summary(period));
    }
}
