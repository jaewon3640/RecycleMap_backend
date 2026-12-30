package com.example.RecycleProject.discrepancy.internal.domain;

/** OPEN → CLAIMED(클레임) → RESOLVED(수락) 또는 다시 OPEN(거절). OPEN → DISMISSED(관리자가 닫음). */
public enum DiscrepancyStatus {
    OPEN, CLAIMED, RESOLVED, DISMISSED
}
