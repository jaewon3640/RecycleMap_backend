package com.example.RecycleProject.auth;

import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.ErrorCode;
import org.springframework.security.core.Authentication;

/**
 * 요청한 사용자 (JWT 의 sub · role · companyId 클레임).
 * JwtAuthenticationFilter 가 Authentication 의 details 로 넣는다. principal 은 예전처럼 userId(Long) 그대로다.
 *
 * @param companyId 소속 사업장. 시민(USER)이나 관리자는 null 일 수 있다.
 */
public record AuthenticatedActor(Long userId, Role role, Long companyId) {

    public boolean isAdmin() {
        return role == Role.ADMIN;
    }

    /** 인증되지 않았거나 details 가 없으면 401 UNAUTHORIZED. */
    public static AuthenticatedActor from(Authentication authentication) {
        if (authentication != null && authentication.getDetails() instanceof AuthenticatedActor actor) {
            return actor;
        }
        throw new ApiException(ErrorCode.UNAUTHORIZED);
    }
}
