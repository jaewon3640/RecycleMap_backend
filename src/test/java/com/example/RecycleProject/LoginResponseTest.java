package com.example.RecycleProject;

import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.auth.internal.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 로그인 응답 확장 (docs/w3-api-contract.md §4, §4b-1): 기존 필드는 그대로 + user{id,name,role,company}, JWT 에 role · companyId. */
class LoginResponseTest extends BaseTest {

    private static final String PASS = "password123!";

    @Autowired private JwtTokenProvider jwt;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcTemplate jdbc;

    @Test
    @DisplayName("사업장 직원: user.role(접두사 없음) · user.company, 토큰에 companyId 클레임")
    void staffLogin() throws Exception {
        long emitterCo = jdbc.queryForObject("SELECT company_id FROM company WHERE biz_no = 'SYNTH-E-0001'", Long.class);
        String email = "login-emitter@test.com";
        signup(email);
        User user = userRepository.findByEmail(email).orElseThrow();
        user.setRole(Role.EMITTER_STAFF);
        user.setCompanyId(emitterCo);
        userRepository.flush();

        String body = login(email)
                .andExpect(jsonPath("$.nickname").value("로그인"))
                .andExpect(jsonPath("$.role").value("EMITTER_STAFF"))
                .andExpect(jsonPath("$.refreshToken").isString())
                .andExpect(jsonPath("$.user.id").value(user.getId()))
                .andExpect(jsonPath("$.user.name").value("로그인"))
                .andExpect(jsonPath("$.user.role").value("EMITTER_STAFF"))
                .andExpect(jsonPath("$.user.company.id").value(emitterCo))
                .andExpect(jsonPath("$.user.company.name").value("한빛제조"))
                .andExpect(jsonPath("$.user.company.role").value("EMITTER"))
                .andReturn().getResponse().getContentAsString();

        String access = JsonPath.read(body, "$.accessToken");
        assertThat(jwt.getUserId(access)).isEqualTo(user.getId());
        assertThat(jwt.getRole(access)).isEqualTo("EMITTER_STAFF");
        assertThat(jwt.getCompanyId(access)).isEqualTo(emitterCo);
    }

    @Test
    @DisplayName("시민: 기존 필드 그대로, user.role = USER, user.company = null, companyId 클레임 없음")
    void citizenLogin() throws Exception {
        String email = "login-citizen@test.com";
        signup(email);

        String body = login(email)
                .andExpect(jsonPath("$.nickname").value("로그인"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.user.role").value("USER"))
                .andExpect(jsonPath("$.user.company").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        assertThat(jwt.getCompanyId(JsonPath.read(body, "$.accessToken"))).isNull();
    }

    private org.springframework.test.web.servlet.ResultActions login(String email) throws Exception {
        return mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASS + "\"}"))
                .andExpect(status().isOk());
    }

    private void signup(String email) throws Exception {
        mockMvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASS + "\",\"passwordCheck\":\"" + PASS
                                + "\",\"nickname\":\"로그인\"}"))
                .andExpect(status().isOk());
    }
}
