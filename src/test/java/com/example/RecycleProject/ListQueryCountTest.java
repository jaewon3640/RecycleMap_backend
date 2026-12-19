package com.example.RecycleProject;

import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 게시판 목록의 N+1 이 되살아나지 않는지 쿼리 수로 확인한다.
 * JOIN FETCH 를 행마다 부르는 포트 호출로 바꾸면 작성자 수만큼 쿼리가 늘어 실패한다.
 */
class ListQueryCountTest extends BaseTest {

    @Autowired private EntityManagerFactory emf;
    private Statistics statistics;

    @BeforeEach
    void enableStatistics() {
        statistics = emf.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
    }

    @AfterEach
    void disableStatistics() {
        statistics.setStatisticsEnabled(false);
    }

    @ParameterizedTest(name = "{0} → {1} queries")
    @DisplayName("게시판 목록은 작성자가 여러 명이어도 쿼리 수가 늘지 않는다")
    @CsvSource({
            "/api/board?size=30,              2, $.content[*].authorEmail",
            "/api/board/search?title=&size=30, 2, $.content[*].authorEmail",
            "/api/board/cursor?size=30,       1, $[*].authorEmail",
    })
    void boardLists(String url, long expectedQueries, String authorsPath) throws Exception {
        String body = mockMvc.perform(get(url)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        List<String> authors = JsonPath.read(body, authorsPath);
        assertThat(new HashSet<>(authors)).as("N+1 을 드러낼 만큼 작성자가 여러 명").hasSizeGreaterThan(5);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(expectedQueries);
    }
}
