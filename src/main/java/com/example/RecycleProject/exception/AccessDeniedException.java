package com.example.RecycleProject.exception;

public class AccessDeniedException extends BusinessException {
    public AccessDeniedException(String message) {
        super(ErrorCode.ACCESS_DENIED, message);
    }

    public AccessDeniedException() {
        super(ErrorCode.ACCESS_DENIED);
    }

    public AccessDeniedException(String message, Throwable cause) {
        super(ErrorCode.ACCESS_DENIED, message, cause);
    }

    public AccessDeniedException(Throwable cause) {
        super(ErrorCode.ACCESS_DENIED, cause);
    }
}
