package com.example.RecycleProject.manifest;

import com.example.RecycleProject.auth.Role;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * 전자인계서 상태와 전이 규칙 (docs/w3-api-contract.md §2). 규칙의 단일 출처는 이 enum 이다.
 * <pre>
 * REQUESTED ─배차─▶ ASSIGNED ─인수─▶ IN_TRANSIT ─입고+계근─▶ RECEIVED ─처리─▶ PROCESSED
 *     │                │                                      └──반려──▶ REJECTED
 *     └────취소────▶ CANCELLED ◀────┘
 * </pre>
 * 전이마다 허용 역할이 붙는다. 회사(당사자) 검사는 역할별로 Manifest 가 한다
 * (운반자 = 지정된 운반 회사, 처리자 = 처리 회사, 배출자 = 배출 회사, 관리자 = 검사 없음).
 */
public enum ManifestStatus {
    REQUESTED, ASSIGNED, IN_TRANSIT, RECEIVED, PROCESSED, CANCELLED, REJECTED;

    /** from → (to → 허용 역할) */
    private static final Map<ManifestStatus, Map<ManifestStatus, Set<Role>>> RULES = new EnumMap<>(ManifestStatus.class);

    static {
        for (ManifestStatus s : values()) RULES.put(s, new EnumMap<>(ManifestStatus.class));
        allow(REQUESTED, ASSIGNED, Role.ADMIN);
        allow(ASSIGNED, IN_TRANSIT, Role.TRANSPORTER_STAFF);
        allow(IN_TRANSIT, RECEIVED, Role.PROCESSOR_STAFF);
        allow(RECEIVED, PROCESSED, Role.PROCESSOR_STAFF);
        allow(RECEIVED, REJECTED, Role.PROCESSOR_STAFF);
        allow(REQUESTED, CANCELLED, Role.EMITTER_STAFF, Role.ADMIN);
        allow(ASSIGNED, CANCELLED, Role.EMITTER_STAFF, Role.ADMIN);
    }

    private static void allow(ManifestStatus from, ManifestStatus to, Role... roles) {
        RULES.get(from).put(to, Collections.unmodifiableSet(EnumSet.of(roles[0], roles)));
    }

    /** 이 상태에서 to 로 갈 수 있는가 (역할과 무관한 상태 규칙). */
    public boolean canTransitTo(ManifestStatus to) {
        return to != null && RULES.get(this).containsKey(to);
    }

    /** 이 상태 → to 전이를 할 수 있는 역할. 불법 전이면 빈 집합. */
    public Set<Role> allowedRoles(ManifestStatus to) {
        return RULES.get(this).getOrDefault(to, Set.of());
    }

    /** 이 상태에서 갈 수 있는 다음 상태들 (선언 순서). */
    public Set<ManifestStatus> nextStatuses() {
        Set<ManifestStatus> next = EnumSet.noneOf(ManifestStatus.class);
        next.addAll(RULES.get(this).keySet());
        return next;
    }

    public boolean isTerminal() {
        return RULES.get(this).isEmpty();
    }

    /** 어느 상태에서든 to 로 가는 전이를 할 수 있는 역할 (요청의 역할 검사용, 상태 규칙보다 먼저 본다). */
    public static Set<Role> rolesAllowedToReach(ManifestStatus to) {
        Set<Role> roles = EnumSet.noneOf(Role.class);
        for (ManifestStatus from : values()) roles.addAll(from.allowedRoles(to));
        return roles;
    }
}
