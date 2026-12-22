package com.example.RecycleProject.auth.internal.exception;

import com.example.RecycleProject.common.exception.BusinessException;
import com.example.RecycleProject.common.exception.ErrorCode;

// 로그인 실패. 이메일 존재 여부를 노출하지 않도록 없는 이메일·틀린 비밀번호 모두 같은 메시지를 쓴다.
public class InvalidCredentialsException extends BusinessException {
    public InvalidCredentialsException() {
        super(ErrorCode.INVALID_CREDENTIALS);
    }
}
