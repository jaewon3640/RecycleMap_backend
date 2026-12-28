package com.example.RecycleProject.discrepancy.internal.domain;

/** 불일치 판정 방식 (계약 §0). */
public enum DiscrepancyMethod {
    /** 고정 허용오차 */
    FIXED,
    /** 관리한계 이탈 */
    SPC_RULE1,
    /** 중심선의 같은 쪽 연속 */
    SPC_RULE2
}
