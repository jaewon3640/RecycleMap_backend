package com.example.RecycleProject;

import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.auth.internal.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 관리자 전용 기능: 로그인 안 하면 401(entryPoint), 일반 회원은 403 {code, message}, 관리자는 통과. */
class AdminAccessTest extends BaseTest {

    @Autowired private JwtTokenProvider jwtTokenProvider;
    @Autowired private UserRepository userRepository;

    private String userToken;
    private String adminToken;

    @BeforeEach
    void tokens() {
        // 로그인 API 대신 토큰을 직접 만든다 (로컬 Redis 의 refresh:{userId} 를 건드리지 않기 위해)
        userToken = tokenOf("user1@test.com");   // db/demo 일반 회원
        adminToken = tokenOf("admin@recycle.com"); // db/demo 관리자
    }

    @Test
    @DisplayName("POST /api/schedules/save: 토큰 없으면 entryPoint 의 401")
    void scheduleSaveWithoutLogin() throws Exception {
        mockMvc.perform(scheduleSave("{\"regionId\":1,\"category\":\"PLASTIC\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("POST /api/schedules/save: 일반 회원은 403 ACCESS_DENIED {code, message}")
    void scheduleSaveAsUser() throws Exception {
        expectForbidden(scheduleSave("{\"regionId\":1,\"category\":\"PLASTIC\"}")
                .header("Authorization", "Bearer " + userToken));
    }

    @Test
    @DisplayName("POST /api/schedules/save: 관리자는 컨트롤러까지 간다 (검증·지역 확인 응답 그대로)")
    void scheduleSaveAsAdmin() throws Exception {
        // 실제 저장은 하지 않는다: 본문 검증 실패(400)와 없는 지역(404)으로 보안 통과만 확인
        mockMvc.perform(scheduleSave("{}").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mockMvc.perform(scheduleSave("{\"regionId\":999999999,\"category\":\"PLASTIC\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REGION_NOT_FOUND"));
    }

    private MockHttpServletRequestBuilder scheduleSave(String body) {
        return post("/api/schedules/save").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private void expectForbidden(MockHttpServletRequestBuilder request) throws Exception {
        mockMvc.perform(request)
                .andExpect(status().isForbidden())
                .andExpect(content().json("{\"code\":\"ACCESS_DENIED\",\"message\":\"접근 권한이 없습니다.\"}", true));
    }

    private String tokenOf(String email) {
        User user = userRepository.findByEmail(email).orElseThrow();
        assertThat(user.getRole()).isEqualTo(email.startsWith("admin") ? Role.ADMIN : Role.USER);
        return jwtTokenProvider.createAccessToken(user.getId(), user.getRole());
    }
}
