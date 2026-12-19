package com.example.RecycleProject.feedback.internal.exception;

import com.example.RecycleProject.common.exception.BusinessException;
import com.example.RecycleProject.common.exception.ErrorCode;

public class FeedbackNotFoundException extends BusinessException {
    public FeedbackNotFoundException(String message) {
        super(ErrorCode.FEEDBACK_NOT_FOUND, message);
    }

    public FeedbackNotFoundException() {
        super(ErrorCode.FEEDBACK_NOT_FOUND);
    }

    public FeedbackNotFoundException(String message, Throwable cause) {
        super(ErrorCode.FEEDBACK_NOT_FOUND, message, cause);
    }

    public FeedbackNotFoundException(Throwable cause) {
        super(ErrorCode.FEEDBACK_NOT_FOUND, cause);
    }
}
