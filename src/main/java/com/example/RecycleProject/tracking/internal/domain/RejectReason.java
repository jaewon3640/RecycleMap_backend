package com.example.RecycleProject.tracking.internal.domain;

/** 점을 거절한 까닭. 여러 개에 걸리면 먼저 적힌 것 (계약 §3b-6). */
public enum RejectReason {
    OUT_OF_RANGE, FUTURE, TOO_OLD, DUPLICATE_IN_BATCH
}
