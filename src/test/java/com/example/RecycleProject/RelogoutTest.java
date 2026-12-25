package com.example.RecycleProject;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 이미 로그아웃한 옛 토큰으로 다시 로그아웃해도, 그 뒤에 새로 로그인한 세션은 살아 있어야 한다. */
class RelogoutTest extends BaseTest {

    private static final String PASS = "password123!";

    @Test
    @DisplayName("로그인 A → A 로그아웃 → 로그인 B → A 로 다시 로그아웃 → B 의 refresh 는 그대로 된다")
    void relogoutWithOldTokenKeepsNewSession() throws Exception {
        String email = "relogout-" + UUID.randomUUID() + "@test.com";
        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASS
                                + "\",\"passwordCheck\":\"" + PASS + "\",\"nickname\":\"재로그아웃\"}"))
                .andExpect(status().isOk());

        String[] a = login(email);
        logout(a[0]);

        // JWT 는 초 단위 iat/exp 라 같은 초에 발급하면 A 와 B 가 똑같은 문자열이 된다 → 다음 초로 넘긴다
        Thread.sleep(1100);
        String[] b = login(email);
        assertThat(b[0]).isNotEqualTo(a[0]);
        assertThat(b[1]).isNotEqualTo(a[1]);

        logout(a[0]); // 이미 블랙리스트에 오른 옛 토큰으로 다시 로그아웃 (응답은 그대로 200)

        try {
            mockMvc.perform(post("/api/auth/refresh")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"refreshToken\":\"" + b[1] + "\"}"))
                    .andExpect(status().isOk());
        } finally {
            logout(b[0]); // 로컬 Redis 의 refresh:{userId} 정리
        }
    }

    /** @return {accessToken, refreshToken} */
    private String[] login(String email) throws Exception {
        String body = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASS + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return new String[]{JsonPath.read(body, "$.accessToken"), JsonPath.read(body, "$.refreshToken")};
    }

    private void logout(String accessToken) throws Exception {
        mockMvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(content().string("로그아웃 성공"));
    }
}
