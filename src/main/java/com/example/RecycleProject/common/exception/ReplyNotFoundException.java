package com.example.RecycleProject.common.exception;

public class ReplyNotFoundException extends BusinessException {
    public ReplyNotFoundException(String message) {
        super(ErrorCode.REPLY_NOT_FOUND, message);
    }

    public ReplyNotFoundException() {
        super(ErrorCode.REPLY_NOT_FOUND);
    }

    public ReplyNotFoundException(String message, Throwable cause) {
        super(ErrorCode.REPLY_NOT_FOUND, message, cause);
    }

    public ReplyNotFoundException(Throwable cause) {
        super(ErrorCode.REPLY_NOT_FOUND, cause);
    }
}
