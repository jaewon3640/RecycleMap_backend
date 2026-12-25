package com.example.RecycleProject.auth.internal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

public class JwtDTO {
    // 로그인 응답 DTO
    @Data
    @Builder
    @AllArgsConstructor
    public static class TokenResponse {
        private String accessToken;
        private String refreshToken;
        private String nickname;
        private String role; // 👈 이 줄을 추가하세요!    }
        // 계약 §4 로그인 응답 확장: {id, name, role, company}. 위 필드(nickname, role)는 그대로 둔다
        private LoginUser user;

        @Data
        @Builder
        @AllArgsConstructor
        public static class LoginUser {
            private Long id;
            private String name;
            private String role;          // ROLE_ 접두사 없이
            private LoginCompany company; // 시민·관리자는 null
        }

        @Data
        @Builder
        @AllArgsConstructor
        public static class LoginCompany {
            private Long id;
            private String name;
            private String role;          // CompanyRole
        }

        // 내 정보 응답 DTO (비밀번호 제외)
        @Data
        @Builder
        @AllArgsConstructor
        public static class UserResponse {
            private Long id;
            private String email;
            private String nickname;
            private String role;
        }
    }
}
