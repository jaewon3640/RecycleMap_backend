package com.example.RecycleProject.feedback.internal.domain;

public enum FeedbackStatus {
    WAITING("대기중"),
    ANSWERED("답변 완료");

    private final String description;

    FeedbackStatus(String description) {
        this.description = description;
    }
}
