package com.example.RecycleProject.dispatch;

/**
 * 배차 상태 (docs/w4-api-contract.md §1).
 * PLANNED(자동 · 수동으로 짠 상태, 수정 가능) → CONFIRMED(확정, 인계서 ASSIGNED 전이됨) → DONE(모든 정지점 처리).
 * DONE 으로 가는 전이는 W4 1차 범위 밖이다(운행 · 인수 흐름이 생기면 붙인다).
 */
public enum DispatchStatus {
    PLANNED, CONFIRMED, DONE;

    /** 정지점 추가 · 삭제 · 재계획이 가능한 상태인가. */
    public boolean isEditable() {
        return this == PLANNED;
    }
}
