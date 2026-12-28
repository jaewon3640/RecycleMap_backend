package com.example.RecycleProject.scale.internal.service;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.scale.internal.domain.Readings;

import java.util.Arrays;

/** 계근기 API 의 권한 · 조회 인자 규칙 (관리자, 또는 그 처리 회사의 PROCESSOR_STAFF). */
final class ScaleAccess {

    static final int DEFAULT_SIZE = 20;
    static final int MAX_SIZE = 100;

    private ScaleAccess() {
    }

    static void check(AuthenticatedActor actor, Long processorId) {
        if (actor.isAdmin()) return;
        if (actor.role() != Role.PROCESSOR_STAFF || actor.companyId() == null || !actor.companyId().equals(processorId)) {
            throw new ApiException(ErrorCode.ACCESS_DENIED);
        }
    }

    /** 조회 범위: 처리자는 생략하면 자기 회사, 다른 회사를 주면 403. 관리자는 준 값 그대로 (null = 전체). */
    static Long scope(Long processorId, AuthenticatedActor actor) {
        Long company = processorId == null && !actor.isAdmin() ? actor.companyId() : processorId;
        check(actor, company);
        return company;
    }

    static int size(Integer size) {
        int value = size == null ? DEFAULT_SIZE : size;
        if (value < 1 || value > MAX_SIZE) throw Readings.invalid("size 는 1 이상 " + MAX_SIZE + " 이하입니다.");
        return value;
    }

    static long cursor(String cursor) {
        if (cursor == null || cursor.isBlank()) return Long.MAX_VALUE;
        try {
            long id = Long.parseLong(cursor);
            if (id > 0) return id;
        } catch (NumberFormatException e) {
            // 아래에서 400
        }
        throw Readings.invalid("cursor 값이 올바르지 않습니다.");
    }

    /** 생략 · 빈 값이면 null, 없는 값이면 400 INVALID_INPUT. */
    static <E extends Enum<E>> E parse(Class<E> type, String value, String field) {
        if (value == null || value.isBlank()) return null;
        return Arrays.stream(type.getEnumConstants()).filter(e -> e.name().equals(value)).findFirst()
                .orElseThrow(() -> Readings.invalid(field + " 값 '" + value + "' 은(는) 유효하지 않습니다."));
    }
}
