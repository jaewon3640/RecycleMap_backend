package com.example.RecycleProject;

import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.jayway.jsonpath.JsonPath;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 로그아웃(블랙리스트)·없음·만료·형식 오류 토큰으로 요청했을 때의 응답. */
class LoggedOutTokenTest extends BaseTest {

    private static final String PASS = "password123!";

    @Value("${jwt.secret}") private String secret;

    private String email;
    private String accessToken;

    @BeforeEach
    void signupAndLogin() throws Exception {
        email = "logout-" + UUID.randomUUID() + "@test.com";
        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASS
                                + "\",\"passwordCheck\":\"" + PASS + "\",\"nickname\":\"로그아웃\"}"))
                .andExpect(status().isOk());
        accessToken = getAccessToken(email, PASS);
    }

    @Test
    @DisplayName("GET /me: 로그아웃한 토큰 → 401 UNAUTHORIZED {code, message}")
    void meWithLoggedOutToken() throws Exception {
        logout();
        expectMeUnauthorized("Bearer " + accessToken);
    }

    @Test
    @DisplayName("GET /me: 토큰이 없거나 만료됐으면 401 UNAUTHORIZED {code, message}")
    void meWithMissingOrExpiredToken() throws Exception {
        expectMeUnauthorized(null);
        expectMeUnauthorized("Bearer " + expiredToken());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Bearer not-a-jwt", "Bearer a.b.c", "Bearer @@.##.$$", "Bearer ", "Basic abc"})
    @DisplayName("GET /me: 형식이 잘못된 토큰 → 401 UNAUTHORIZED {code, message}")
    void meWithMalformedToken(String authorization) throws Exception {
        expectMeUnauthorized(authorization);
    }

    @Test
    @DisplayName("GET /me: 유효한 토큰의 응답은 id·email·nickname·role 그대로다")
    void meWithValidToken() throws Exception {
        Long userId = new JwtTokenProvider(secret, 30, 14).getUserId(accessToken);

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"id\":" + userId + ",\"email\":\"" + email
                        + "\",\"nickname\":\"로그아웃\",\"role\":\"USER\"}", true));
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({
            "POST,   /api/board/write",
            "PUT,    /api/board/1",
            "DELETE, /api/board/1",
            "POST,   /api/boardReply/1",
            "PUT,    /api/boardReply/1",
            "DELETE, /api/boardReply/1",
            "POST,   /api/user/region",
            "POST,   /api/feedbacks/save",
            "PUT,    /api/feedbacks/1",
            "DELETE, /api/feedbacks/1",
            "GET,    /api/feedbacks/my",
            "GET,    /api/feedbacks/trash/1",
            "GET,    /api/feedbacks/admin",
            "POST,   /api/feedback-reply/1",
            "PUT,    /api/feedback-reply/1",
            "DELETE, /api/feedback-reply/1",
            "GET,    /api/feedback-reply?feedbackId=1",
    })
    @DisplayName("보호된 엔드포인트: 못 쓰는 토큰은 모두 entryPoint 의 401 을 받는다")
    void protectedEndpointsStay401(String method, String url) throws Exception {
        logout();
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("로그아웃", "Bearer " + accessToken);
        headers.put("없음", null);
        headers.put("만료", "Bearer " + expiredToken());
        headers.put("형식 오류", "Bearer not-a-jwt");

        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, String> h : headers.entrySet()) {
            MockHttpServletResponse response = send(method, url, h.getValue());
            softly.assertThat(response.getStatus()).as(h.getKey()).isEqualTo(401);
            softly.assertThat(response.getContentAsString(StandardCharsets.UTF_8)).as(h.getKey())
                    .contains("\"error\":\"UNAUTHORIZED\"");
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/regions",
            "/api/board",
            "/api/board/search?title=a",
            "/api/board/cursor?size=3",
            "/api/boardReply?boardId=1",
            "/api/schedules/region/1",
            "/api/schedules/disposalOne?regionId=1&category=PLASTIC",
            "/api/trash-detail/one-trash?regionId=1&category=PLASTIC",
            "/api/trash-detail/all-trash?regionId=1&category=PLASTIC",
    })
    @DisplayName("공개 조회: 로그아웃한 토큰을 보내도 토큰 없이 부른 것과 같은 200 응답")
    void publicEndpointsIgnoreLoggedOutToken(String url) throws Exception {
        logout();
        MockHttpServletResponse anonymous = send("GET", url, null);
        MockHttpServletResponse loggedOut = send("GET", url, "Bearer " + accessToken);

        assertThat(anonymous.getStatus()).isEqualTo(200);
        assertThat(loggedOut.getStatus()).isEqualTo(200);
        assertThat(loggedOut.getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo(anonymous.getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("POST /logout: 이미 로그아웃한 토큰이나 토큰 없이 불러도 200 그대로다")
    void logoutStaysPublic() throws Exception {
        logout();
        logout();
        mockMvc.perform(post("/api/auth/logout")).andExpect(status().isOk());
    }

    private void logout() throws Exception {
        mockMvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk());
    }

    private void expectMeUnauthorized(String authorization) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/auth/me");
        if (authorization != null) request.header("Authorization", authorization);
        String body = mockMvc.perform(request)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((String) JsonPath.read(body, "$.message")).isNotBlank();
    }

    private MockHttpServletResponse send(String method, String url, String authorization) throws Exception {
        MockHttpServletRequestBuilder request = request(HttpMethod.valueOf(method), url)
                .contentType(MediaType.APPLICATION_JSON).content("{}");
        if (authorization != null) request.header("Authorization", authorization);
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private String expiredToken() {
        return new JwtTokenProvider(secret, -1, 14).createAccessToken(1L, Role.USER);
    }
}
