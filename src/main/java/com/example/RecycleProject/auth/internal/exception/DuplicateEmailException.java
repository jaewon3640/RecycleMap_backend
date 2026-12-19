package com.example.RecycleProject.auth.internal.exception;

import com.example.RecycleProject.common.exception.BusinessException;
import com.example.RecycleProject.common.exception.ErrorCode;

public class DuplicateEmailException extends BusinessException {
    public DuplicateEmailException() {
        super(ErrorCode.DUPLICATE_EMAIL);
    }
}
