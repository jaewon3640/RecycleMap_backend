package com.example.RecycleProject;

import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.constants.RedisKeys;
import com.example.RecycleProject.auth.internal.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;

import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 시드 계정(db/demo, 계약 §6)이 문서의 데모 비밀번호 "1234" 로 실제 로그인되는지 확인한다.
 * 로그인 API 는 Redis 에 refresh:{userId} 를 쓰므로, 같은 id 로 로컬에서 쓰던 값이 있으면 테스트 뒤 그대로 되돌린다.
 */
class SeedAccountLoginTest extends BaseTest {

    private static final String DEMO_PASSWORD = "1234";

    @Autowired private UserRepository userRepository;
    @Autowired private StringRedisTemplate redis;

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "emitter@recycle.com,     EMITTER_STAFF,     EMITTER",
            "transporter@recycle.com, TRANSPORTER_STAFF, TRANSPORTER",
            "processor@recycle.com,   PROCESSOR_STAFF,   PROCESSOR",
            "admin@recycle.com,       ADMIN,             ''"
    })
    @DisplayName("시드 계정은 데모 비밀번호로 로그인되고, 응답에 역할과 소속 회사가 있다")
    void seedAccountCanLogin(String email, String role, String companyRole) throws Exception {
        User user = userRepository.findByEmail(email).orElseThrow();
        String key = RedisKeys.refresh(user.getId());
        String previous = redis.opsForValue().get(key);
        Long ttl = redis.getExpire(key, TimeUnit.SECONDS);
        try {
            var result = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + email + "\",\"password\":\"" + DEMO_PASSWORD + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.accessToken").isString())
                    .andExpect(jsonPath("$.role").value(role))
                    .andExpect(jsonPath("$.user.role").value(role));
            if (companyRole.isEmpty()) {
                result.andExpect(jsonPath("$.user.company").value(nullValue()));
            } else {
                result.andExpect(jsonPath("$.user.company.role").value(companyRole));
            }
        } finally {
            restore(key, previous, ttl);
        }
    }

    private void restore(String key, String previous, Long ttl) {
        if (previous == null) {
            redis.delete(key);
        } else if (ttl != null && ttl > 0) {
            redis.opsForValue().set(key, previous, ttl, TimeUnit.SECONDS);
        } else {
            redis.opsForValue().set(key, previous);
        }
    }
}
