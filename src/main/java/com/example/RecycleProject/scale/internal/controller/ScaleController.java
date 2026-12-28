package com.example.RecycleProject.scale.internal.controller;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.manifest.ManifestDetailView;
import com.example.RecycleProject.scale.internal.dto.ScaleDTO;
import com.example.RecycleProject.scale.internal.service.PendingReadingService;
import com.example.RecycleProject.scale.internal.service.ScaleQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 계근기 · 수신 현황 · 보류 큐 API (docs/mqtt-api-contract.md §3).
 * 목록은 역할을 @PreAuthorize 로 먼저 막는다. 수동 매칭 · 폐기는 404 가 403 보다 먼저라 서비스에서 보류 행을 읽은 뒤 검사한다.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class ScaleController {

    private static final String VIEWERS = "hasAnyRole('PROCESSOR_STAFF', 'ADMIN')";

    private final ScaleQueryService queryService;
    private final PendingReadingService pendingService;

    @GetMapping("/scales")
    @PreAuthorize(VIEWERS)
    public ResponseEntity<List<ScaleDTO.ScaleView>> scales(@RequestParam(required = false) Long processorId, Authentication authentication) {
        return ResponseEntity.ok(queryService.scales(processorId, AuthenticatedActor.from(authentication)));
    }

    @GetMapping("/weighing-feed")
    @PreAuthorize(VIEWERS)
    public ResponseEntity<ScaleDTO.FeedPage> feed(@RequestParam(required = false) Long processorId,
                                                  @RequestParam(required = false) Long scaleId,
                                                  @RequestParam(required = false) String result,
                                                  @RequestParam(required = false) String cursor,
                                                  @RequestParam(required = false) Integer size,
                                                  Authentication authentication) {
        return ResponseEntity.ok(queryService.feed(processorId, scaleId, result, cursor, size, AuthenticatedActor.from(authentication)));
    }

    @GetMapping("/pending-readings")
    @PreAuthorize(VIEWERS)
    public ResponseEntity<ScaleDTO.PendingPage> pending(@RequestParam(required = false) Long processorId,
                                                        @RequestParam(required = false) String status,
                                                        @RequestParam(required = false) String reason,
                                                        @RequestParam(required = false) String cursor,
                                                        @RequestParam(required = false) Integer size,
                                                        Authentication authentication) {
        return ResponseEntity.ok(pendingService.list(processorId, status, reason, cursor, size, AuthenticatedActor.from(authentication)));
    }

    @PostMapping("/pending-readings/{id}/resolve")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<ManifestDetailView>> resolve(@PathVariable Long id, @RequestBody ScaleDTO.ResolveRequest request,
                                                            Authentication authentication) {
        return ResponseEntity.ok(pendingService.resolve(id, request, AuthenticatedActor.from(authentication)));
    }

    @PostMapping("/pending-readings/{id}/discard")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ScaleDTO.PendingItem> discard(@PathVariable Long id, @RequestBody ScaleDTO.DiscardRequest request,
                                                        Authentication authentication) {
        return ResponseEntity.ok(pendingService.discard(id, request, AuthenticatedActor.from(authentication)));
    }
}
