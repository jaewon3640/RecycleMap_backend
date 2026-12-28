package com.example.RecycleProject.settlement.internal.domain;

/** 원장 종류 (계약 §0). amount 에는 부호를 붙여 저장한다: + = 회사가 낼 돈, - = 플랫폼이 줄 돈. */
public enum LedgerType {
    /** 배출 회사 +, 월 정산 잡 */
    CHARGE,
    /** 운반 · 처리 회사 -, 월 정산 잡 */
    PAYABLE,
    /** 운반 · 처리 회사 +, 실제로 돈을 보냄 */
    PAYMENT,
    /** 배출 회사 -, 배출 회사가 돈을 냄 */
    RECEIPT,
    /** 누구나 ±, 관리자 수동 조정 */
    ADJUST
}
