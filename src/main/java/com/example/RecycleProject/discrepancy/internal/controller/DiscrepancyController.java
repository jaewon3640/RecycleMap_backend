package com.example.RecycleProject.discrepancy.internal.controller;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.discrepancy.internal.dto.DiscrepancyDTO;
import com.example.RecycleProject.discrepancy.internal.service.DiscrepancyRunService;
import com.example.RecycleProject.discrepancy.internal.service.DiscrepancyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 계근 불일치 · 대사 잡 API (docs/w6-api-contract.md §3, §4).
 * 목록 · 잡은 역할을 @PreAuthorize 로 먼저 막는다. {id} 가 있는 경로는 404 가 403 보다 먼저라 서비스에서 행을 읽은 뒤 검사한다.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/discrepancies")
public class DiscrepancyController {

    private final DiscrepancyService discrepancyService;
    private final DiscrepancyRunService runService;

    @GetMapping
    @PreAuthorize("hasAnyRole('EMITTER_STAFF', 'ADMIN')")
    public ResponseEntity<DiscrepancyDTO.PageView<DiscrepancyDTO.DiscrepancyView>> list(@RequestParam(required = false) String period,
                                                                                         @RequestParam(required = false) Long generatorId,
                                                                                         @RequestParam(required = false) String method,
                                                                                         @RequestParam(required = false) String status,
                                                                                         @RequestParam(required = false) Integer page,
                                                                                         @RequestParam(required = false) Integer size,
                                                                                         Authentication authentication) {
        return ResponseEntity.ok(discrepancyService.list(period, generatorId, method, status, page, size, AuthenticatedActor.from(authentication)));
    }

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DiscrepancyDTO.DiscrepancyView> get(@PathVariable Long id, Authentication authentication) {
        return ResponseEntity.ok(discrepancyService.get(id, AuthenticatedActor.from(authentication)));
    }

    @PostMapping("/{id}/dismiss")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DiscrepancyDTO.DiscrepancyView> dismiss(@PathVariable Long id, @RequestBody DiscrepancyDTO.MemoRequest request,
                                                                  Authentication authentication) {
        return ResponseEntity.ok(discrepancyService.dismiss(id, request, AuthenticatedActor.from(authentication)));
    }

    /** period 는 필수지만 required = false 로 받아 서비스에서 400 INVALID_INPUT 으로 답한다. */
    @PostMapping("/runs")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<DiscrepancyDTO.RunResult> run(@RequestParam(required = false) String period) {
        return ResponseEntity.ok(runService.run(period));
    }

    @GetMapping("/runs")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<DiscrepancyDTO.RunView>> runs(@RequestParam(required = false) String period) {
        return ResponseEntity.ok(runService.runs(period));
    }
}
