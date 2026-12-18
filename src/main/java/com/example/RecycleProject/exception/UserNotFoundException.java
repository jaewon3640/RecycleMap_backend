package com.example.RecycleProject.exception;

// 조회 대상 사용자가 없을 때만 쓴다 (로그인 실패는 InvalidCredentialsException, 이메일 중복은 DuplicateEmailException)
public class UserNotFoundException extends BusinessException {
    public UserNotFoundException(String message) {
        super(ErrorCode.USER_NOT_FOUND, message);
    }

    public UserNotFoundException() {
        super(ErrorCode.USER_NOT_FOUND);
    }

    public UserNotFoundException(String message, Throwable cause) {
        super(ErrorCode.USER_NOT_FOUND, message, cause);
    }

    public UserNotFoundException(Throwable cause) {
        super(ErrorCode.USER_NOT_FOUND, cause);
    }
}
