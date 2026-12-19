package com.example.RecycleProject.feedback.internal.domain;

import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.catalog.internal.domain.TrashDetail;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "feedback", indexes = {
        @Index(name = "idx_feedback_user_created",   columnList = "user_id, created_at DESC"),
        @Index(name = "idx_feedback_detail_created", columnList = "detail_id, created_at DESC"),
        @Index(name = "idx_feedback_created",        columnList = "created_at DESC")
})
public class Feedback {

    @Id
    @GeneratedValue
    @Column(name = "feedback_id")
    private Long id;

    @Enumerated(EnumType.STRING)
    private FeedbackType feedbackType;

    @Column(nullable = false, length = 1000)
    private String content;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    public void prePersist() {
        this.createdAt = LocalDateTime.now();
    }

    @Enumerated(EnumType.STRING)
    private FeedbackStatus feedbackStatus;

    // 연관관계 필드

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "detail_id")
    private TrashDetail trashDetail;

    @OneToMany(mappedBy = "feedback", fetch = FetchType.LAZY, cascade = CascadeType.ALL, orphanRemoval = true)
    List<FeedbackReply> feedbackReplies = new ArrayList<>();

    public static Feedback createFeedback
            (User user, TrashDetail detail, FeedbackType feedBackType, String content) {

        Feedback feedback = new Feedback();
        //연관관계 매핑(단방향이므로 필드만 설정)
        feedback.user = user;
        feedback.trashDetail = detail;

        //데이터 매핑
        feedback.feedbackType = feedBackType;
        feedback.content = content;

        feedback.feedbackStatus = FeedbackStatus.ANSWERED;

        return feedback;
    }

    public void update(FeedbackType feedbackType, String content) {
        if (feedbackType != null) {
            this.feedbackType = feedbackType;
        }
        if (content != null && !content.isBlank()) {
            this.content = content;
        }
    }


    public void updateStatus(FeedbackStatus feedbackStatus) {
        this.feedbackStatus = feedbackStatus;
    }
}
