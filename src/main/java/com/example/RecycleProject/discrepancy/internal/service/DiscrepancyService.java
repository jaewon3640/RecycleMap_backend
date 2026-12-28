package com.example.RecycleProject.discrepancy.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.company.CompanyQueryPort;
import com.example.RecycleProject.company.CompanyView;
import com.example.RecycleProject.discrepancy.internal.domain.Discrepancies;
import com.example.RecycleProject.discrepancy.internal.domain.Discrepancy;
import com.example.RecycleProject.discrepancy.internal.domain.DiscrepancyMethod;
import com.example.RecycleProject.discrepancy.internal.domain.DiscrepancyStatus;
import com.example.RecycleProject.discrepancy.internal.dto.DiscrepancyDTO;
import com.example.RecycleProject.discrepancy.internal.repository.DiscrepancyRepository;
import com.example.RecycleProject.discrepancy.internal.repository.DiscrepancyRepository.Filter;
import com.example.RecycleProject.discrepancy.internal.service.DiscrepancyAccess.PageRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 불일치 조회 · 닫기(dismiss). 검사 순서: 404 → 403 → 400 → 409 (w3 §4b-2). */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class DiscrepancyService {

    private final DiscrepancyRepository discrepancyRepository;
    private final CompanyQueryPort companyQueryPort;

    public DiscrepancyDTO.PageView<DiscrepancyDTO.DiscrepancyView> list(String period, Long generatorId, String method, String status,
                                                                        Integer page, Integer size, AuthenticatedActor actor) {
        Filter filter = new Filter(Discrepancies.optionalPeriod(period, "period"), DiscrepancyAccess.scope(generatorId, actor),
                Discrepancies.parse(DiscrepancyMethod.class, method, "method"), Discrepancies.parse(DiscrepancyStatus.class, status, "status"));
        PageRequest request = PageRequest.of(page, size);
        return DiscrepancyDTO.PageView.of(views(discrepancyRepository.findPage(filter, request.page(), request.size())),
                request.page(), request.size(), discrepancyRepository.count(filter));
    }

    public DiscrepancyDTO.DiscrepancyView get(Long id, AuthenticatedActor actor) {
        Discrepancy discrepancy = load(id);
        DiscrepancyAccess.requireAdminOrOwner(actor, discrepancy.generatorId());
        return views(List.of(discrepancy)).get(0);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DiscrepancyDTO.DiscrepancyView dismiss(Long id, DiscrepancyDTO.MemoRequest request, AuthenticatedActor actor) {
        Discrepancy discrepancy = load(id);                                              // 404
        DiscrepancyAccess.requireAdmin(actor);                                           // 403
        String memo = Discrepancies.requiredText(request.memo(), "memo");                // 400
        requireOpen(discrepancyRepository.lockByManifest(discrepancy.manifestId()), id); // 409
        discrepancyRepository.dismiss(id, memo, actor.userId(), Discrepancies.now());
        return views(List.of(load(id))).get(0);
    }

    /** 잠근 뒤에 읽은 행으로 확인한다: 처음 읽은 뒤에 다른 요청이 상태를 바꿨을 수 있다. */
    static void requireOpen(List<Discrepancy> locked, long id) {
        if (locked.stream().noneMatch(d -> d.id() == id && d.status() == DiscrepancyStatus.OPEN)) {
            throw new ApiException(ErrorCode.INVALID_DISCREPANCY_STATUS);
        }
    }

    private Discrepancy load(Long id) {
        return discrepancyRepository.find(id).orElseThrow(() -> new ApiException(ErrorCode.DISCREPANCY_NOT_FOUND));
    }

    private List<DiscrepancyDTO.DiscrepancyView> views(List<Discrepancy> rows) {
        Map<Long, CompanyView> companies = companyQueryPort.findCompanies(rows.stream().map(Discrepancy::generatorId).collect(Collectors.toSet()));
        return rows.stream().map(d -> new DiscrepancyDTO.DiscrepancyView(d.id(), d.manifestId(), d.generatorId(),
                companies.get(d.generatorId()).name(), d.period(), d.declaredKg(), d.netKg(), d.errorRate(), d.method(), d.status(),
                Discrepancies.toOffset(d.detectedAt()), d.runId(), d.dismissMemo())).toList();
    }
}
