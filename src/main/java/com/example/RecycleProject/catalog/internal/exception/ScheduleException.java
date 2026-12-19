package com.example.RecycleProject.catalog.internal.exception;

import com.example.RecycleProject.common.exception.BusinessException;
import com.example.RecycleProject.common.exception.ErrorCode;

// 배출 일정 관련 예외. 상황(없음·중복·입력 오류)에 맞는 ErrorCode 를 함께 넘긴다.
public class ScheduleException extends BusinessException {
    public ScheduleException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }

    public ScheduleException(ErrorCode errorCode) {
        super(errorCode);
    }

    // ErrorCode 를 지정하지 않으면 입력 오류(400)로 본다
    public ScheduleException(String message) {
        super(ErrorCode.INVALID_INPUT, message);
    }

    public ScheduleException() {
        super(ErrorCode.INVALID_INPUT);
    }

    public ScheduleException(String message, Throwable cause) {
        super(ErrorCode.INVALID_INPUT, message, cause);
    }

    public ScheduleException(Throwable cause) {
        super(ErrorCode.INVALID_INPUT, cause);
    }
}
