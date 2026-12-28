package com.example.RecycleProject.discrepancy.internal.controller;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.discrepancy.internal.dto.DiscrepancyDTO;
import com.example.RecycleProject.discrepancy.internal.service.ClaimService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** 클레임 API (docs/w6-api-contract.md §4). 수락 · 거절은 404 가 403 보다 먼저라 관리자 검사를 서비스에서 한다. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/claims")
public class ClaimController {

    private final ClaimService claimService;

    @PostMapping
    @PreAuthorize("hasRole('EMITTER_STAFF')")
    public ResponseEntity<DiscrepancyDTO.ClaimView> create(@RequestBody DiscrepancyDTO.ClaimRequest request, Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(claimService.create(request, AuthenticatedActor.from(authentication)));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('EMITTER_STAFF', 'ADMIN')")
    public ResponseEntity<DiscrepancyDTO.PageView<DiscrepancyDTO.ClaimView>> list(@RequestParam(required = false) String status,
                                                                                   @RequestParam(required = false) Integer page,
                                                                                   @RequestParam(required = false) Integer size,
                                                                                   Authentication authentication) {
        return ResponseEntity.ok(claimService.list(status, page, size, AuthenticatedActor.from(authentication)));
    }

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DiscrepancyDTO.ClaimView> get(@PathVariable Long id, Authentication authentication) {
        return ResponseEntity.ok(claimService.get(id, AuthenticatedActor.from(authentication)));
    }

    /** memo 는 선택이라 본문이 없어도 된다. */
    @PostMapping("/{id}/accept")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DiscrepancyDTO.ClaimView> accept(@PathVariable Long id, @RequestBody(required = false) DiscrepancyDTO.MemoRequest request,
                                                           Authentication authentication) {
        return ResponseEntity.ok(claimService.accept(id, request, AuthenticatedActor.from(authentication)));
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DiscrepancyDTO.ClaimView> reject(@PathVariable Long id, @RequestBody DiscrepancyDTO.MemoRequest request,
                                                           Authentication authentication) {
        return ResponseEntity.ok(claimService.reject(id, request, AuthenticatedActor.from(authentication)));
    }
}
