package com.example.RecycleProject.common.exception;

// 전용 예외 클래스가 필요 없는 경우(비밀번호 확인 불일치, refresh 실패 등) ErrorCode 만으로 던지는 범용 예외
public class ApiException extends BusinessException {
    public ApiException(ErrorCode errorCode) {
        super(errorCode);
    }

    public ApiException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }
}
