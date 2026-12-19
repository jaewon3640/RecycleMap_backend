package com.example.RecycleProject;

import com.example.RecycleProject.auth.internal.jwt.RefreshLock;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 0-3 예외 → HTTP 상태 매핑. 모든 에러 바디는 {code, message} 형태여야 한다.
 */
class ErrorMappingTest extends BaseTest {

    private static final String PASS = "password123!";

    @Autowired private RefreshLock refreshLock;

    // ---------- 404 ----------

    @Test
    @DisplayName("없는 게시물 조회 → 404 BOARD_NOT_FOUND")
    void boardNotFound() throws Exception {
        expectError(mockMvc.perform(get("/api/board/999999999")), 404, "BOARD_NOT_FOUND");
    }

    @Test
    @DisplayName("없는 지역의 배출 일정 조회 → 404 REGION_NOT_FOUND")
    void regionNotFound() throws Exception {
        expectError(mockMvc.perform(get("/api/schedules/region/999999999")), 404, "REGION_NOT_FOUND");
    }

    // ---------- 400 ----------

    @Test
    @DisplayName("필수 @RequestParam 누락 → 400 MISSING_PARAMETER")
    void missingParameter() throws Exception {
        String body = expectError(mockMvc.perform(get("/api/trash-detail/all-trash").param("category", "PLASTIC")),
                400, "MISSING_PARAMETER");
        assertThat((String) JsonPath.read(body, "$.message")).contains("regionId");
    }

    @Test
    @DisplayName("존재하지 않는 enum 값(@RequestParam) → 400 INVALID_PARAMETER")
    void invalidEnumRequestParam() throws Exception {
        String body = expectError(mockMvc.perform(get("/api/trash-detail/all-trash")
                        .param("regionId", "1").param("category", "VINYL")),
                400, "INVALID_PARAMETER");
        assertThat((String) JsonPath.read(body, "$.message")).contains("category").contains("VINYL");
    }

    @Test
    @DisplayName("존재하지 않는 enum 값(@ModelAttribute) → 400 VALIDATION_ERROR")
    void invalidEnumModelAttribute() throws Exception {
        String body = expectError(mockMvc.perform(get("/api/trash-detail/one-trash")
                        .param("regionId", "1").param("category", "VINYL")),
                400, "VALIDATION_ERROR");
        assertThat((String) JsonPath.read(body, "$.message")).contains("category").contains("VINYL");
    }

    @Test
    @DisplayName("@Valid 검증 실패 → 400 VALIDATION_ERROR")
    void validationError() throws Exception {
        String body = expectError(mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(signupJson("not-an-email", PASS, PASS))),
                400, "VALIDATION_ERROR");
        assertThat((String) JsonPath.read(body, "$.message")).isEqualTo("이메일 형식이 올바르지 않습니다.");
    }

    @Test
    @DisplayName("JSON 파싱 실패 → 400 MALFORMED_REQUEST")
    void malformedBody() throws Exception {
        expectError(mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json")),
                400, "MALFORMED_REQUEST");
    }

    @Test
    @DisplayName("회원가입 비밀번호 확인 불일치 → 400 {code, message}")
    void signupPasswordMismatch() throws Exception {
        String body = expectError(mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(signupJson(randomEmail(), PASS, "different123!"))),
                400, "PASSWORD_MISMATCH");
        assertThat((String) JsonPath.read(body, "$.message")).isEqualTo("비밀번호가 일치하지 않습니다.");
    }

    // ---------- 409 ----------

    @Test
    @DisplayName("이미 가입된 이메일로 가입 → 409 DUPLICATE_EMAIL")
    void duplicateEmail() throws Exception {
        String email = randomEmail();
        signup(email);
        expectError(mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(signupJson(email, PASS, PASS))),
                409, "DUPLICATE_EMAIL");
    }

    // ---------- 401 로그인 ----------

    @Test
    @DisplayName("로그인 실패: 없는 이메일과 틀린 비밀번호 모두 401 + 같은 메시지")
    void loginFailureSameMessage() throws Exception {
        String email = randomEmail();
        signup(email);

        String unknown = expectError(mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(randomEmail(), PASS))),
                401, "INVALID_CREDENTIALS");
        String wrongPw = expectError(mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(email, "wrong-password!"))),
                401, "INVALID_CREDENTIALS");

        assertThat((String) JsonPath.read(unknown, "$.message"))
                .isEqualTo(JsonPath.read(wrongPw, "$.message"));
    }

    // ---------- /api/auth/refresh ----------

    @Test
    @DisplayName("refresh: 위조 토큰 → 401 INVALID_REFRESH_TOKEN {code, message}")
    void refreshInvalidToken() throws Exception {
        expectError(mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(refreshJson("not-a-jwt"))),
                401, "INVALID_REFRESH_TOKEN");
    }

    @Test
    @DisplayName("refresh: 로그아웃으로 무효화된 토큰 → 401 REFRESH_SESSION_EXPIRED, 락은 해제된다")
    void refreshAfterLogout() throws Exception {
        Login login = signupAndLogin();
        mockMvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + login.accessToken))
                .andExpect(status().isOk());

        expectError(mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(refreshJson(login.refreshToken))),
                401, "REFRESH_SESSION_EXPIRED");

        // 예외로 빠져나가도 finally 에서 락이 풀려야 한다
        assertThat(refreshLock.tryLock(login.userId)).isPresent()
                .hasValueSatisfying(token -> refreshLock.unlock(login.userId, token));
    }

    @Test
    @DisplayName("refresh: 다른 요청이 락 보유 중 → 409 REFRESH_IN_PROGRESS {code, message}")
    void refreshInProgress() throws Exception {
        Login login = signupAndLogin();
        String othersToken = refreshLock.tryLock(login.userId).orElseThrow();
        try {
            expectError(mockMvc.perform(post("/api/auth/refresh")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(refreshJson(login.refreshToken))),
                    409, "REFRESH_IN_PROGRESS");
        } finally {
            refreshLock.unlock(login.userId, othersToken);
        }
    }

    // ---------- 보안 401 은 그대로 ----------

    @Test
    @DisplayName("인증 없이 보호된 엔드포인트 → SecurityConfig entryPoint 의 401 유지")
    void unauthenticatedStays401() throws Exception {
        mockMvc.perform(post("/api/board/write")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());
    }

    // ---------- helpers ----------

    /** 상태 코드와 {code, message} 형태를 검증하고 UTF-8 바디를 돌려준다. */
    private String expectError(ResultActions actions, int status, String code) throws Exception {
        String body = actions
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").isString())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((String) JsonPath.read(body, "$.message")).isNotBlank();
        return body;
    }

    private record Login(Long userId, String accessToken, String refreshToken) {}

    private Login signupAndLogin() throws Exception {
        String email = randomEmail();
        signup(email);
        String body = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(email, PASS)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String accessToken = JsonPath.read(body, "$.accessToken");
        String me = mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        Number id = JsonPath.read(me, "$.id");
        return new Login(id.longValue(), accessToken, JsonPath.read(body, "$.refreshToken"));
    }

    private void signup(String email) throws Exception {
        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(signupJson(email, PASS, PASS)))
                .andExpect(status().isOk());
    }

    private static String randomEmail() {
        return "err-" + UUID.randomUUID() + "@test.com";
    }

    private static String signupJson(String email, String password, String passwordCheck) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password
                + "\",\"passwordCheck\":\"" + passwordCheck + "\",\"nickname\":\"에러\"}";
    }

    private static String loginJson(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    private static String refreshJson(String refreshToken) {
        return "{\"refreshToken\":\"" + refreshToken + "\"}";
    }
}
