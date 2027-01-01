package com.example.RecycleProject;

import com.example.RecycleProject.auth.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** JPA 로 저장한 시각은 JVM 시간대가 무엇이든 한국 시각 그대로 DB 에 들어간다 (직접 SQL 과 같은 값). */
@SpringBootTest
@Transactional
class JvmTimeZoneTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    private final TimeZone original = TimeZone.getDefault();

    @AfterEach
    void restore() {
        TimeZone.setDefault(original);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "America/New_York", "Asia/Seoul"})
    @DisplayName("JPA 로 저장한 시각을 직접 SQL 로 읽어도, 다시 JPA 로 읽어도 한국 시각이다")
    void storesSeoulTime(String jvmZone) {
        TimeZone.setDefault(TimeZone.getTimeZone(jvmZone));
        User user = User.createUser("tz-" + System.nanoTime() + "@test.com", "!", "시간대");
        em.persist(user);
        em.flush();
        em.clear();

        LocalDateTime now = LocalDateTime.now(SEOUL);
        LocalDateTime stored = jdbc.queryForObject("SELECT created_at FROM `user` WHERE user_id = ?", LocalDateTime.class, user.getId());
        assertThat(stored).isCloseTo(now, within(1, ChronoUnit.MINUTES));
        assertThat(em.find(User.class, user.getId()).getCreatedAt()).isEqualTo(stored);
    }

    @Test
    @DisplayName("운영 설정에도 직접 바인딩이 켜져 있다 (테스트 설정이 main 의 application.yaml 을 가리므로 파일로 확인)")
    void mainConfigUsesDirectBinding() throws Exception {
        var main = new YamlPropertySourceLoader().load("main", new FileSystemResource("src/main/resources/application.yaml")).get(0);
        assertThat(main.getProperty("spring.jpa.properties.hibernate.type.java_time_use_direct_jdbc")).isEqualTo(true);
    }
}
