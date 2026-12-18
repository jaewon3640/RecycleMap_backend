package com.example.RecycleProject.exception;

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
