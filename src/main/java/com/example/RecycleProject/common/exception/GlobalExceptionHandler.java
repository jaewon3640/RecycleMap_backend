package com.example.RecycleProject.common.exception;


import com.example.RecycleProject.common.dto.ErrorResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.lang.Nullable;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.stream.Collectors;

/**
 * 모든 컨트롤러 예외를 {code, message} 바디로 변환한다.
 * - 비즈니스 예외: BusinessException 의 ErrorCode 가 상태·code 를 결정 (NotFound 404, AccessDenied 403, 중복 409, 로그인 실패 401)
 * - Spring MVC 표준 예외: ResponseEntityExceptionHandler 를 상속해 400/404/405 등 올바른 상태로 처리
 * - 그 외: 500 (상세는 로그에만)
 * 인증 실패(토큰 없음/만료) 401 은 여기서가 아니라 SecurityConfig 의 authenticationEntryPoint 가 담당한다. (permitAll 인 /api/auth/me 만 예외)
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    // 우리가 만든 BusinessException 과 그 자식들(RegionNotFound, AccessDenied 등) 처리
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse> handleBusinessException(BusinessException e) {
        ErrorCode errorCode = e.getErrorCode();
        log.warn("[Business Exception] {} : {}", errorCode.getCode(), e.getMessage());
        return ResponseEntity.status(errorCode.getStatus())
                .body(ErrorResponse.of(errorCode, e.getMessage()));
    }

    // @PreAuthorize 거부(역할 불일치) → 403 ACCESS_DENIED. URL 규칙 거부는 SecurityConfig 의 accessDeniedHandler 가 같은 바디로 응답한다.
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleSecurityAccessDenied(org.springframework.security.access.AccessDeniedException e) {
        log.warn("[Access Denied] : {}", e.getMessage());
        return ResponseEntity.status(ErrorCode.ACCESS_DENIED.getStatus())
                .body(ErrorResponse.of(ErrorCode.ACCESS_DENIED));
    }

    // @Version 충돌이 커밋 시점에 드러난 경우(서비스에서 못 잡은 경우의 안전망) → 409 CONCURRENT_MODIFICATION
    @ExceptionHandler(org.springframework.dao.OptimisticLockingFailureException.class)
    public ResponseEntity<ErrorResponse> handleOptimisticLock(org.springframework.dao.OptimisticLockingFailureException e) {
        log.warn("[Optimistic Lock] : {}", e.getMessage());
        return ResponseEntity.status(ErrorCode.CONCURRENT_MODIFICATION.getStatus())
                .body(ErrorResponse.of(ErrorCode.CONCURRENT_MODIFICATION));
    }

    // 그 외 예상치 못한 모든 에러(500)
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleAllException(Exception e) {
        log.error("[Unexpected Error] : ", e);
        // 사용자에게는 보안상 상세 에러를 숨기고 공통 메시지 전달
        return ResponseEntity.status(ErrorCode.SERVER_ERROR.getStatus())
                .body(ErrorResponse.of(ErrorCode.SERVER_ERROR));
    }

    // 필수 @RequestParam 누락 → 400
    @Override
    protected ResponseEntity<Object> handleMissingServletRequestParameter(
            MissingServletRequestParameterException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        log.warn("[Missing Parameter] {}", ex.getParameterName());
        String message = String.format("'%s' 파라미터는 필수입니다.", ex.getParameterName());
        return error(ex, ErrorCode.MISSING_PARAMETER, message, headers, request);
    }

    // 파라미터 타입 변환 실패(예: category=VINYL 처럼 존재하지 않는 enum 값) → 400
    @Override
    protected ResponseEntity<Object> handleTypeMismatch(
            TypeMismatchException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String name = (ex instanceof MethodArgumentTypeMismatchException m) ? m.getName() : ex.getPropertyName();
        log.warn("[Type Mismatch] 파라미터: {}, 잘못된 값: {}", name, ex.getValue());
        String message = String.format("'%s' 파라미터의 값 '%s' 은(는) 유효하지 않습니다.", name, ex.getValue());
        return error(ex, ErrorCode.INVALID_PARAMETER, message, headers, request);
    }

    // @Valid 검증 실패(@RequestBody, @ModelAttribute 모두) → 400
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(this::fieldErrorMessage)
                .collect(Collectors.joining(", "));
        if (message.isEmpty()) {
            message = ErrorCode.VALIDATION_ERROR.getDefaultMessage();
        }
        log.warn("[Validation Error] : {}", message);
        return error(ex, ErrorCode.VALIDATION_ERROR, message, headers, request);
    }

    // 메서드 파라미터 검증(@RequestParam 에 붙은 제약 등) 실패 → 400
    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String message = ex.getAllErrors().stream()
                .map(error -> error.getDefaultMessage())
                .collect(Collectors.joining(", "));
        if (message.isEmpty()) {
            message = ErrorCode.VALIDATION_ERROR.getDefaultMessage();
        }
        log.warn("[Validation Error] : {}", message);
        return error(ex, ErrorCode.VALIDATION_ERROR, message, headers, request);
    }

    // JSON 파싱 실패, body 안의 잘못된 enum 값 등 → 400
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        log.warn("[Malformed Request] : {}", ex.getMessage());
        return error(ex, ErrorCode.MALFORMED_REQUEST, ErrorCode.MALFORMED_REQUEST.getDefaultMessage(), headers, request);
    }

    /*
        위에서 따로 다루지 않은 Spring MVC 표준 예외(405, 404 NoResourceFound, 415 등)도
        상태 코드는 그대로 두고 바디만 ProblemDetail → {code, message} 로 바꾼다.
     */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, @Nullable Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        if (!(body instanceof ErrorResponse)) {
            ErrorCode errorCode = ErrorCode.fromStatus(statusCode.value());
            String message = (body instanceof ProblemDetail pd && pd.getDetail() != null)
                    ? pd.getDetail()
                    : errorCode.getDefaultMessage();
            body = ErrorResponse.of(errorCode, message);
        }
        return super.handleExceptionInternal(ex, body, headers, statusCode, request);
    }

    private ResponseEntity<Object> error(Exception ex, ErrorCode errorCode, String message,
                                         HttpHeaders headers, WebRequest request) {
        return handleExceptionInternal(ex, ErrorResponse.of(errorCode, message), headers, errorCode.getStatus(), request);
    }

    // 타입 변환 실패(typeMismatch)는 "Failed to convert ..." 같은 내부 메시지 대신 읽을 수 있는 문장으로 바꾼다
    private String fieldErrorMessage(FieldError error) {
        if (error.isBindingFailure()) {
            return String.format("'%s' 파라미터의 값 '%s' 은(는) 유효하지 않습니다.", error.getField(), error.getRejectedValue());
        }
        return error.getDefaultMessage();
    }
}
