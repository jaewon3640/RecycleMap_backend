package com.example.RecycleProject.manifest.internal.domain;

import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.manifest.ManifestStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static com.example.RecycleProject.manifest.ManifestStatus.*;
import static org.assertj.core.api.Assertions.assertThat;

/** 전이 규칙 표(계약 §2)의 모든 칸: 7 × 7 = 49 쌍을 하나씩 확인한다. */
class ManifestStatusTest {

    /** 계약 §2 그대로. 여기 없는 쌍은 전부 불법 전이다. */
    private static final Map<String, Set<Role>> CONTRACT = Map.of(
            "REQUESTED>ASSIGNED", EnumSet.of(Role.ADMIN),
            "ASSIGNED>IN_TRANSIT", EnumSet.of(Role.TRANSPORTER_STAFF),
            "IN_TRANSIT>RECEIVED", EnumSet.of(Role.PROCESSOR_STAFF),
            "RECEIVED>PROCESSED", EnumSet.of(Role.PROCESSOR_STAFF),
            "RECEIVED>REJECTED", EnumSet.of(Role.PROCESSOR_STAFF),
            "REQUESTED>CANCELLED", EnumSet.of(Role.EMITTER_STAFF, Role.ADMIN),
            "ASSIGNED>CANCELLED", EnumSet.of(Role.EMITTER_STAFF, Role.ADMIN));

    static Stream<Arguments> allPairs() {
        return Arrays.stream(values()).flatMap(from -> Arrays.stream(values()).map(to -> Arguments.of(from, to)));
    }

    @ParameterizedTest(name = "{0} → {1}")
    @MethodSource("allPairs")
    @DisplayName("모든 (from, to) 쌍: 허용 여부와 허용 역할이 계약 §2 와 같다")
    void everyPairMatchesContract(ManifestStatus from, ManifestStatus to) {
        Set<Role> expected = CONTRACT.getOrDefault(from + ">" + to, Set.of());

        assertThat(from.canTransitTo(to)).isEqualTo(!expected.isEmpty());
        assertThat(from.allowedRoles(to)).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(from.allowedRoles(to)).doesNotContain(Role.USER); // 시민 계정은 어떤 전이도 못 한다
    }

    @Test
    @DisplayName("PROCESSED · CANCELLED · REJECTED 는 종료 상태, 나머지는 다음 상태가 있다")
    void terminalStates() {
        assertThat(Arrays.stream(values()).filter(ManifestStatus::isTerminal))
                .containsExactlyInAnyOrder(PROCESSED, CANCELLED, REJECTED);
        assertThat(REQUESTED.nextStatuses()).containsExactly(ASSIGNED, CANCELLED);
        assertThat(ASSIGNED.nextStatuses()).containsExactly(IN_TRANSIT, CANCELLED);
        assertThat(IN_TRANSIT.nextStatuses()).containsExactly(RECEIVED);
        assertThat(RECEIVED.nextStatuses()).containsExactly(PROCESSED, REJECTED);
    }

    @Test
    @DisplayName("null 이나 같은 상태로는 갈 수 없다")
    void noSelfOrNullTransition() {
        for (ManifestStatus s : values()) {
            assertThat(s.canTransitTo(null)).isFalse();
            assertThat(s.canTransitTo(s)).isFalse();
        }
        assertThat(REQUESTED.canTransitTo(REQUESTED)).isFalse();
    }

    @Test
    @DisplayName("도착 상태별 역할: 어느 상태에서 오든 그 상태로 갈 수 있는 역할의 합")
    void rolesAllowedToReach() {
        assertThat(ManifestStatus.rolesAllowedToReach(CANCELLED)).containsExactlyInAnyOrder(Role.EMITTER_STAFF, Role.ADMIN);
        assertThat(ManifestStatus.rolesAllowedToReach(ASSIGNED)).containsExactly(Role.ADMIN);
        assertThat(ManifestStatus.rolesAllowedToReach(IN_TRANSIT)).containsExactly(Role.TRANSPORTER_STAFF);
        assertThat(ManifestStatus.rolesAllowedToReach(RECEIVED)).containsExactly(Role.PROCESSOR_STAFF);
        assertThat(ManifestStatus.rolesAllowedToReach(REQUESTED)).isEmpty(); // 생성으로만 간다
    }
}
