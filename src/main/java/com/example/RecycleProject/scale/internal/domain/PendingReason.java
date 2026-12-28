package com.example.RecycleProject.scale.internal.domain;

/** 보류 사유 (docs/mqtt-api-contract.md §1, §2). */
public enum PendingReason {
    UNKNOWN_SCALE, NO_CANDIDATE, MULTIPLE_CANDIDATES, INVALID_PAYLOAD
}
