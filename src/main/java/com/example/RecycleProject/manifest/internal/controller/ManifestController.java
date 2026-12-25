package com.example.RecycleProject.manifest.internal.controller;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.manifest.internal.dto.ManifestDTO;
import com.example.RecycleProject.manifest.internal.service.ManifestService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/**
 * 전자인계서 API (docs/w3-api-contract.md §4).
 * 생성 · 목록은 역할만으로 정해지므로 @PreAuthorize 로 막는다.
 * 상세 · 전이 · 계근은 계약 §4b-2 순서(404 → 403)를 지키려고 역할·당사자 검사를 서비스에서 인계서를 읽은 뒤에 한다.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/manifests")
public class ManifestController {

    private final ManifestService manifestService;

    @PostMapping
    @PreAuthorize("hasRole('EMITTER_STAFF')")
    public ResponseEntity<ManifestDTO.Detail> create(@RequestBody ManifestDTO.CreateRequest request,
                                                     Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(manifestService.create(request, AuthenticatedActor.from(authentication)));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('EMITTER_STAFF', 'TRANSPORTER_STAFF', 'PROCESSOR_STAFF', 'ADMIN')")
    public ResponseEntity<ManifestDTO.Page> list(@RequestParam(required = false) ManifestStatus status,
                                                 @RequestParam(required = false) String cursor,
                                                 @RequestParam(required = false) Integer size,
                                                 Authentication authentication) {
        return ResponseEntity.ok(manifestService.list(status, cursor, size, AuthenticatedActor.from(authentication)));
    }

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ManifestDTO.Detail> detail(@PathVariable Long id, Authentication authentication) {
        return ResponseEntity.ok(manifestService.detail(id, AuthenticatedActor.from(authentication)));
    }

    @PostMapping("/{id}/transitions")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ManifestDTO.Detail> transit(@PathVariable Long id,
                                                      @RequestBody ManifestDTO.TransitionRequest request,
                                                      Authentication authentication) {
        return ResponseEntity.ok(manifestService.transit(id, request, AuthenticatedActor.from(authentication)));
    }

    @PostMapping("/{id}/weighing")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ManifestDTO.Detail> weigh(@PathVariable Long id,
                                                    @RequestBody ManifestDTO.WeighingRequest request,
                                                    Authentication authentication) {
        return ResponseEntity.ok(manifestService.weigh(id, request, AuthenticatedActor.from(authentication)));
    }
}
