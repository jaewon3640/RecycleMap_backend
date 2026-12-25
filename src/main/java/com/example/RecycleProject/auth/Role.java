package com.example.RecycleProject.auth;

/**
 * 사용자 역할. USER = 기존 시민 계정(가입 기본값), 나머지는 피벗(W3) 역할 (docs/w3-api-contract.md §1 UserRole).
 * JWT role 클레임과 Spring Security 권한(ROLE_ + 이름)에 그대로 쓴다.
 */
public enum Role {
    USER, ADMIN,
    EMITTER_STAFF, TRANSPORTER_STAFF, PROCESSOR_STAFF
}
