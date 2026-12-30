package com.example.RecycleProject.discrepancy.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.discrepancy.internal.domain.Discrepancies;

/** 권한과 목록 인자 규칙: 관리자는 전체, 배출자(EMITTER_STAFF)는 자기 회사 것만. */
final class DiscrepancyAccess {

    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;
    /** 목록 위치(page × size)가 int 를 넘지 않게 하는 상한. */
    private static final int MAX_PAGE = 10_000_000;

    record PageRequest(int page, int size) {

        static PageRequest of(Integer page, Integer size) {
            PageRequest request = new PageRequest(page == null ? 0 : page, size == null ? DEFAULT_SIZE : size);
            if (request.page < 0 || request.page > MAX_PAGE) throw Discrepancies.invalid("page 는 0 이상이어야 합니다.");
            if (request.size < 1 || request.size > MAX_SIZE) throw Discrepancies.invalid("size 는 1 이상 " + MAX_SIZE + " 이하입니다.");
            return request;
        }
    }

    private DiscrepancyAccess() {
    }

    static void requireAdmin(AuthenticatedActor actor) {
        if (!actor.isAdmin()) throw new ApiException(ErrorCode.ACCESS_DENIED);
    }

    static void requireAdminOrOwner(AuthenticatedActor actor, Long generatorId) {
        if (!actor.isAdmin()) requireOwner(actor, generatorId);
    }

    static void requireOwner(AuthenticatedActor actor, Long generatorId) {
        if (actor.role() != Role.EMITTER_STAFF || actor.companyId() == null || !actor.companyId().equals(generatorId)) {
            throw new ApiException(ErrorCode.ACCESS_DENIED);
        }
    }

    /** 조회 범위의 배출자. 배출자는 generatorId 인자를 무시하고 자기 회사, 관리자는 준 값 그대로 (null = 전체). */
    static Long scope(Long generatorId, AuthenticatedActor actor) {
        if (actor.isAdmin()) return generatorId;
        requireOwner(actor, actor.companyId());
        return actor.companyId();
    }
}
