package com.example.RecycleProject.common.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * API 에러 응답의 단일 출처. 모든 에러 바디는 {code, message} 형태로 내려간다.
 * code 는 프론트가 분기에 쓰는 안정적인 식별자이므로 기존 값(VALIDATION_ERROR 등)은 바꾸지 않는다.
 */
@Getter
public enum ErrorCode {

    // 400
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "잘못된 입력입니다."),
    MISSING_PARAMETER(HttpStatus.BAD_REQUEST, "필수 파라미터가 누락되었습니다."),
    INVALID_PARAMETER(HttpStatus.BAD_REQUEST, "파라미터 값이 유효하지 않습니다."),
    VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "입력값 검증에 실패했습니다."),
    MALFORMED_REQUEST(HttpStatus.BAD_REQUEST, "요청 본문을 읽을 수 없습니다."),
    PASSWORD_MISMATCH(HttpStatus.BAD_REQUEST, "비밀번호가 일치하지 않습니다."),

    // 401
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "인증이 필요하거나 토큰이 만료되었습니다."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호가 올바르지 않습니다."),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "유효하지 않은 refresh 토큰입니다. 다시 로그인해주세요."),
    REFRESH_SESSION_EXPIRED(HttpStatus.UNAUTHORIZED, "만료되었거나 무효화된 세션입니다. 다시 로그인해주세요."),

    // 403
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "접근 권한이 없습니다."),

    // 404
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 리소스를 찾을 수 없습니다."),
    REGION_NOT_FOUND(HttpStatus.NOT_FOUND, "해당 지역 정보를 찾을 수 없습니다."),
    TRASH_DETAIL_NOT_FOUND(HttpStatus.NOT_FOUND, "배출 정보를 찾을 수 없습니다."),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "사용자를 찾을 수 없습니다."),
    SCHEDULE_NOT_FOUND(HttpStatus.NOT_FOUND, "배출 일정을 찾을 수 없습니다."),
    MANIFEST_NOT_FOUND(HttpStatus.NOT_FOUND, "인계서를 찾을 수 없습니다."),
    DISPATCH_NOT_FOUND(HttpStatus.NOT_FOUND, "배차를 찾을 수 없습니다."),
    VEHICLE_NOT_FOUND(HttpStatus.NOT_FOUND, "차량을 찾을 수 없습니다."),
    PENDING_READING_NOT_FOUND(HttpStatus.NOT_FOUND, "보류된 계근을 찾을 수 없습니다."),
    DISCREPANCY_NOT_FOUND(HttpStatus.NOT_FOUND, "계근 불일치를 찾을 수 없습니다."),
    CLAIM_NOT_FOUND(HttpStatus.NOT_FOUND, "클레임을 찾을 수 없습니다."),

    // 405
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 HTTP 메서드입니다."),

    // 409
    DUPLICATE_EMAIL(HttpStatus.CONFLICT, "이미 존재하는 이메일입니다."),
    DUPLICATE_SCHEDULE(HttpStatus.CONFLICT, "이미 등록된 일정입니다."),
    REFRESH_IN_PROGRESS(HttpStatus.CONFLICT, "토큰 재발급이 이미 진행 중입니다. 잠시 후 다시 시도해주세요."),
    ILLEGAL_TRANSITION(HttpStatus.CONFLICT, "허용되지 않는 상태 전이입니다."),
    CONCURRENT_MODIFICATION(HttpStatus.CONFLICT, "다른 사용자가 먼저 변경했습니다. 새로고침 후 다시 시도해주세요."),
    ALREADY_WEIGHED(HttpStatus.CONFLICT, "이미 계근된 인계서입니다."),
    ALREADY_RESOLVED(HttpStatus.CONFLICT, "이미 처리되었거나 폐기된 보류 건입니다."),
    CAPACITY_EXCEEDED(HttpStatus.CONFLICT, "차량 적재 용량을 넘습니다."),
    ALREADY_DISPATCHED(HttpStatus.CONFLICT, "이미 배차되었습니다."),
    NOTHING_TO_DISPATCH(HttpStatus.CONFLICT, "배차할 인계서가 없습니다."),
    TIME_WINDOW_VIOLATION(HttpStatus.CONFLICT, "수거 시간창 또는 차량 근무 시간을 지킬 수 없습니다."),
    SETTLEMENT_RUNNING(HttpStatus.CONFLICT, "같은 기간의 정산이 이미 실행 중입니다."),
    DUPLICATE_PRICE(HttpStatus.CONFLICT, "같은 폐기물 종류 · 역할 · 적용일의 단가가 이미 있습니다."),
    IDEMPOTENCY_KEY_REUSED(HttpStatus.CONFLICT, "같은 Idempotency-Key 로 다른 요청이 이미 처리되었습니다."),
    OVERPAYMENT(HttpStatus.CONFLICT, "잔액보다 많은 금액입니다."),
    DISCREPANCY_RUNNING(HttpStatus.CONFLICT, "같은 기간의 계근 대사가 이미 실행 중입니다."),
    CLAIM_EXISTS(HttpStatus.CONFLICT, "이 인계서에는 처리 중인 클레임이 이미 있습니다."),
    INVALID_CLAIM_STATUS(HttpStatus.CONFLICT, "이미 처리된 클레임입니다."),
    INVALID_DISCREPANCY_STATUS(HttpStatus.CONFLICT, "열려 있는 불일치가 아닙니다."),
    NOT_SETTLED(HttpStatus.CONFLICT, "아직 정산되지 않은 인계서입니다. 월 정산을 먼저 실행해주세요."),

    // 500
    SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 내부 오류가 발생했습니다."),

    // 503
    TRACKING_DISABLED(HttpStatus.SERVICE_UNAVAILABLE, "위치추적이 꺼져 있습니다."),
    TRACKING_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "위치를 지금 받을 수 없습니다. 잠시 후 다시 보내주세요.");

    private final HttpStatus status;
    private final String defaultMessage;

    ErrorCode(HttpStatus status, String defaultMessage) {
        this.status = status;
        this.defaultMessage = defaultMessage;
    }

    /** enum 이름을 그대로 응답 code 로 쓴다. */
    public String getCode() {
        return name();
    }

    /** 상태 코드만 알 때(프레임워크 예외 등) 쓰는 대표 코드. */
    public static ErrorCode fromStatus(int status) {
        return switch (status) {
            case 400 -> INVALID_INPUT;
            case 403 -> ACCESS_DENIED;
            case 404 -> RESOURCE_NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            default -> status >= 500 ? SERVER_ERROR : INVALID_INPUT;
        };
    }
}
