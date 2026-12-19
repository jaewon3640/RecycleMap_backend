package com.example.RecycleProject.board.internal.exception;

import com.example.RecycleProject.common.exception.BusinessException;
import com.example.RecycleProject.common.exception.ErrorCode;

public class BoardNotFoundException extends BusinessException {
    public BoardNotFoundException(String message) {
        super(ErrorCode.BOARD_NOT_FOUND, message);
    }

    public BoardNotFoundException() {
        super(ErrorCode.BOARD_NOT_FOUND);
    }

    public BoardNotFoundException(String message, Throwable cause) {
        super(ErrorCode.BOARD_NOT_FOUND, message, cause);
    }

    public BoardNotFoundException(Throwable cause) {
        super(ErrorCode.BOARD_NOT_FOUND, cause);
    }
}
