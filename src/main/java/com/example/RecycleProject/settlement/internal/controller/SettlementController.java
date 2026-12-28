package com.example.RecycleProject.settlement.internal.controller;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.settlement.internal.dto.SettlementDTO;
import com.example.RecycleProject.settlement.internal.service.MoneyService;
import com.example.RecycleProject.settlement.internal.service.ReconcileService;
import com.example.RecycleProject.settlement.internal.service.SettlementQueryService;
import com.example.RecycleProject.settlement.internal.service.SettlementRunService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 정산 API (docs/w5-api-contract.md §2, §2b, §2c). 경로에 읽을 대상(404)이 없으므로 역할은 @PreAuthorize 로 먼저 막는다 (403 → 400 → 409).
 * Idempotency-Key 는 필수지만 required = false 로 받아 서비스에서 400 INVALID_INPUT 으로 답한다.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/settlements")
public class SettlementController {

    private static final String KEY = "Idempotency-Key";
    private static final String MEMBERS = "hasAnyRole('EMITTER_STAFF', 'TRANSPORTER_STAFF', 'PROCESSOR_STAFF', 'ADMIN')";
    private static final String ADMIN = "hasRole('ADMIN')";

    private final SettlementRunService runService;
    private final SettlementQueryService queryService;
    private final MoneyService moneyService;
    private final ReconcileService reconcileService;

    // ── 월 정산 잡 ──

    @PostMapping("/{period}/run")
    @PreAuthorize(ADMIN)
    public ResponseEntity<SettlementDTO.RunResult> run(@PathVariable String period) {
        return ResponseEntity.ok(runService.run(period));
    }

    @GetMapping("/runs")
    @PreAuthorize(ADMIN)
    public ResponseEntity<List<SettlementDTO.RunView>> runs() {
        return ResponseEntity.ok(runService.runs());
    }

    // ── 조회 ──

    @GetMapping("/ledger")
    @PreAuthorize(MEMBERS)
    public ResponseEntity<SettlementDTO.LedgerPage> ledger(@RequestParam(required = false) Long companyId,
                                                           @RequestParam(required = false) String period,
                                                           @RequestParam(required = false) String type,
                                                           @RequestParam(required = false) String cursor,
                                                           @RequestParam(required = false) Integer size,
                                                           Authentication authentication) {
        return ResponseEntity.ok(queryService.ledger(companyId, period, type, cursor, size, AuthenticatedActor.from(authentication)));
    }

    @GetMapping("/balances")
    @PreAuthorize(MEMBERS)
    public ResponseEntity<List<SettlementDTO.BalanceView>> balances(@RequestParam(required = false) Long companyId,
                                                                    Authentication authentication) {
        return ResponseEntity.ok(queryService.balances(companyId, AuthenticatedActor.from(authentication)));
    }

    @GetMapping("/balances/history")
    @PreAuthorize(MEMBERS)
    public ResponseEntity<List<SettlementDTO.ClosingBalance>> history(@RequestParam(required = false) Long companyId,
                                                                      @RequestParam(required = false) String from,
                                                                      @RequestParam(required = false) String to,
                                                                      Authentication authentication) {
        return ResponseEntity.ok(queryService.history(companyId, from, to, AuthenticatedActor.from(authentication)));
    }

    @GetMapping("/{period}/summary")
    @PreAuthorize(ADMIN)
    public ResponseEntity<SettlementDTO.Summary> summary(@PathVariable String period) {
        return ResponseEntity.ok(queryService.summary(period));
    }

    // ── 지급 · 입금 · 조정 (멱등) ──

    @PostMapping("/{period}/payments")
    @PreAuthorize(ADMIN)
    public ResponseEntity<SettlementDTO.WriteResult> pay(@PathVariable String period,
                                                         @RequestHeader(name = KEY, required = false) String key,
                                                         @RequestBody SettlementDTO.MoneyRequest request) {
        return respond(moneyService.pay(period, key, request));
    }

    @PostMapping("/{period}/receipts")
    @PreAuthorize(ADMIN)
    public ResponseEntity<SettlementDTO.WriteResult> receive(@PathVariable String period,
                                                             @RequestHeader(name = KEY, required = false) String key,
                                                             @RequestBody SettlementDTO.MoneyRequest request) {
        return respond(moneyService.receive(period, key, request));
    }

    @PostMapping("/adjustments")
    @PreAuthorize(ADMIN)
    public ResponseEntity<SettlementDTO.WriteResult> adjust(@RequestHeader(name = KEY, required = false) String key,
                                                            @RequestBody SettlementDTO.AdjustRequest request) {
        return respond(moneyService.adjust(key, request));
    }

    // ── 대사 ──

    @PostMapping("/reconcile")
    @PreAuthorize(ADMIN)
    public ResponseEntity<SettlementDTO.ReconcileResult> reconcile() {
        return ResponseEntity.ok(reconcileService.reconcile());
    }

    private static ResponseEntity<SettlementDTO.WriteResult> respond(MoneyService.Outcome outcome) {
        return ResponseEntity.status(outcome.status()).body(outcome.body());
    }
}
