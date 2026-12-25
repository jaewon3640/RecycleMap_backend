package com.example.RecycleProject.manifest.internal.domain;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.common.exception.BusinessException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.manifest.ManifestStatus;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static com.example.RecycleProject.manifest.ManifestStatus.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Manifest.transitTo / assign 단위 테스트 (DB 없이). 회사 id: 배출 10, 운반 20, 처리 30, 남의 회사 99. */
class ManifestTransitionTest {

    private static final AuthenticatedActor ADMIN = new AuthenticatedActor(1L, Role.ADMIN, null);
    private static final AuthenticatedActor EMITTER = new AuthenticatedActor(2L, Role.EMITTER_STAFF, 10L);
    private static final AuthenticatedActor TRANSPORTER = new AuthenticatedActor(3L, Role.TRANSPORTER_STAFF, 20L);
    private static final AuthenticatedActor PROCESSOR = new AuthenticatedActor(4L, Role.PROCESSOR_STAFF, 30L);
    private static final AuthenticatedActor OTHER_EMITTER = new AuthenticatedActor(5L, Role.EMITTER_STAFF, 99L);
    private static final AuthenticatedActor OTHER_TRANSPORTER = new AuthenticatedActor(6L, Role.TRANSPORTER_STAFF, 99L);
    private static final AuthenticatedActor OTHER_PROCESSOR = new AuthenticatedActor(7L, Role.PROCESSOR_STAFF, 99L);
    private static final AuthenticatedActor CITIZEN = new AuthenticatedActor(8L, Role.USER, null);

    private static Manifest requested() {
        return Manifest.request(10L, 30L, 1L, new BigDecimal("1200.0"), "2층 하역장");
    }

    private static Manifest at(ManifestStatus status) {
        Manifest m = requested();
        if (status == REQUESTED) return m;
        if (status == CANCELLED) { m.transitTo(CANCELLED, EMITTER, null); return m; }
        m.assign(20L, ADMIN, null);
        if (status == ASSIGNED) return m;
        m.transitTo(IN_TRANSIT, TRANSPORTER, null);
        if (status == IN_TRANSIT) return m;
        m.transitTo(RECEIVED, PROCESSOR, null);
        if (status == RECEIVED) return m;
        m.transitTo(status, PROCESSOR, "반려 사유"); // PROCESSED / REJECTED
        return m;
    }

    @Test
    @DisplayName("정상 흐름: 이벤트가 from → to · actor · memo 를 담는다")
    void happyPath() {
        Manifest m = requested();
        ManifestStatusChanged assigned = m.assign(20L, ADMIN, "배차");
        assertThat(assigned.from()).isEqualTo(REQUESTED);
        assertThat(assigned.to()).isEqualTo(ASSIGNED);
        assertThat(assigned.actorUserId()).isEqualTo(1L);
        assertThat(assigned.memo()).isEqualTo("배차");
        assertThat(m.getTransporterId()).isEqualTo(20L);

        assertThat(m.transitTo(IN_TRANSIT, TRANSPORTER, null).to()).isEqualTo(IN_TRANSIT);
        assertThat(m.transitTo(RECEIVED, PROCESSOR, null).to()).isEqualTo(RECEIVED);
        assertThat(m.transitTo(PROCESSED, PROCESSOR, null).to()).isEqualTo(PROCESSED);
        assertThat(m.getStatus()).isEqualTo(PROCESSED);
    }

    @Test
    @DisplayName("반려는 memo 필수(400), 취소는 memo 선택")
    void memoRules() {
        assertError(() -> at(RECEIVED).transitTo(REJECTED, PROCESSOR, null), ErrorCode.INVALID_INPUT);
        assertError(() -> at(RECEIVED).transitTo(REJECTED, PROCESSOR, "  "), ErrorCode.INVALID_INPUT);
        assertThat(at(RECEIVED).transitTo(REJECTED, PROCESSOR, "이물질 혼입").to()).isEqualTo(REJECTED);

        assertThat(at(REQUESTED).transitTo(CANCELLED, EMITTER, null).to()).isEqualTo(CANCELLED);
        assertThat(at(ASSIGNED).transitTo(CANCELLED, ADMIN, null).to()).isEqualTo(CANCELLED);
    }

    @Test
    @DisplayName("역할 불일치는 403: 운반자가 취소, 배출자가 인수, 시민이 무엇이든")
    void wrongRole() {
        assertError(() -> at(ASSIGNED).transitTo(CANCELLED, TRANSPORTER, null), ErrorCode.ACCESS_DENIED);
        assertError(() -> at(ASSIGNED).transitTo(IN_TRANSIT, EMITTER, null), ErrorCode.ACCESS_DENIED);
        assertError(() -> at(REQUESTED).assign(20L, EMITTER, null), ErrorCode.ACCESS_DENIED);
        assertError(() -> at(RECEIVED).transitTo(PROCESSED, ADMIN, null), ErrorCode.ACCESS_DENIED);
        assertError(() -> at(REQUESTED).transitTo(CANCELLED, CITIZEN, null), ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("역할은 맞아도 그 쪽 회사가 아니면 403 (남의 배출자 · 지정되지 않은 운반자 · 남의 처리자)")
    void wrongCompany() {
        assertError(() -> at(REQUESTED).transitTo(CANCELLED, OTHER_EMITTER, null), ErrorCode.ACCESS_DENIED);
        assertError(() -> at(ASSIGNED).transitTo(IN_TRANSIT, OTHER_TRANSPORTER, null), ErrorCode.ACCESS_DENIED);
        assertError(() -> at(RECEIVED).transitTo(PROCESSED, OTHER_PROCESSOR, null), ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("불법 전이는 409 ILLEGAL_TRANSITION, 상태는 그대로")
    void illegalTransition() {
        Manifest m = at(REQUESTED);
        assertError(() -> m.transitTo(PROCESSED, PROCESSOR, null), ErrorCode.ILLEGAL_TRANSITION);
        assertError(() -> m.transitTo(RECEIVED, PROCESSOR, null), ErrorCode.ILLEGAL_TRANSITION);
        assertThat(m.getStatus()).isEqualTo(REQUESTED);

        assertError(() -> at(IN_TRANSIT).transitTo(CANCELLED, EMITTER, null), ErrorCode.ILLEGAL_TRANSITION);
        assertError(() -> at(CANCELLED).transitTo(CANCELLED, ADMIN, null), ErrorCode.ILLEGAL_TRANSITION);
        assertError(() -> at(PROCESSED).transitTo(REJECTED, PROCESSOR, "x"), ErrorCode.ILLEGAL_TRANSITION);
    }

    @Test
    @DisplayName("배차: transporterId 없으면 400, 이미 배차됐으면 409 이고 운반 회사는 바뀌지 않는다")
    void assignRules() {
        assertError(() -> at(REQUESTED).assign(null, ADMIN, null), ErrorCode.INVALID_INPUT);

        Manifest assigned = at(ASSIGNED);
        assertError(() -> assigned.assign(21L, ADMIN, null), ErrorCode.ILLEGAL_TRANSITION);
        assertThat(assigned.getTransporterId()).isEqualTo(20L);
    }

    @Test
    @DisplayName("allowedTransitions: 지금 이 사용자가 할 수 있는 전이만, RECEIVED 는 넣지 않는다")
    void allowedTransitions() {
        assertThat(at(REQUESTED).allowedTransitionsFor(EMITTER)).containsExactly(CANCELLED);
        assertThat(at(REQUESTED).allowedTransitionsFor(ADMIN)).containsExactly(ASSIGNED, CANCELLED);
        assertThat(at(REQUESTED).allowedTransitionsFor(PROCESSOR)).isEmpty();
        assertThat(at(REQUESTED).allowedTransitionsFor(OTHER_EMITTER)).isEmpty();
        assertThat(at(ASSIGNED).allowedTransitionsFor(TRANSPORTER)).containsExactly(IN_TRANSIT);
        assertThat(at(ASSIGNED).allowedTransitionsFor(OTHER_TRANSPORTER)).isEmpty();
        assertThat(at(IN_TRANSIT).allowedTransitionsFor(PROCESSOR)).isEmpty(); // 계근은 canWeigh 로 따로
        assertThat(at(RECEIVED).allowedTransitionsFor(PROCESSOR)).containsExactly(PROCESSED, REJECTED);
        assertThat(at(PROCESSED).allowedTransitionsFor(ADMIN)).isEmpty();
    }

    @Test
    @DisplayName("당사자: 배출 · 운반 · 처리 회사만, 운반 회사는 배차 뒤부터")
    void party() {
        Manifest m = requested();
        assertThat(m.isParty(10L)).isTrue();
        assertThat(m.isParty(30L)).isTrue();
        assertThat(m.isParty(20L)).isFalse();
        assertThat(m.isParty(null)).isFalse();
        m.assign(20L, ADMIN, null);
        assertThat(m.isParty(20L)).isTrue();
        assertThat(m.canView(ADMIN)).isTrue();
        assertThat(m.canView(OTHER_EMITTER)).isFalse();
        assertThat(m.canView(CITIZEN)).isFalse();
    }

    private static void assertError(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }
}
