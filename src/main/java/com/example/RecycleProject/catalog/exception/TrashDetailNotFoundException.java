package com.example.RecycleProject.catalog.exception;

import com.example.RecycleProject.common.exception.BusinessException;
import com.example.RecycleProject.common.exception.ErrorCode;

public class TrashDetailNotFoundException extends BusinessException {
    public TrashDetailNotFoundException(String message) {
        super(ErrorCode.TRASH_DETAIL_NOT_FOUND, message);
    }

    public TrashDetailNotFoundException() {
        super(ErrorCode.TRASH_DETAIL_NOT_FOUND);
    }

    public TrashDetailNotFoundException(String message, Throwable cause) {
        super(ErrorCode.TRASH_DETAIL_NOT_FOUND, message, cause);
    }

    public TrashDetailNotFoundException(Throwable cause) {
        super(ErrorCode.TRASH_DETAIL_NOT_FOUND, cause);
    }
}
