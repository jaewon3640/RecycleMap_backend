package com.example.RecycleProject.common.dto;

import com.example.RecycleProject.common.exception.ErrorCode;
import lombok.Getter;

// 모든 에러 응답 바디: {code, message}
@Getter
public class ErrorResponse {
    private final String code;
    private final String message;

    public ErrorResponse(String code, String message) {
        this.code = code;
        this.message = message;
    }

    public static ErrorResponse of(ErrorCode errorCode) {
        return new ErrorResponse(errorCode.getCode(), errorCode.getDefaultMessage());
    }

    public static ErrorResponse of(ErrorCode errorCode, String message) {
        return new ErrorResponse(errorCode.getCode(), message != null ? message : errorCode.getDefaultMessage());
    }
}
