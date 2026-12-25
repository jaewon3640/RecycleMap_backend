package com.example.RecycleProject;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.jwt.JwtTokenProvider;
import com.example.RecycleProject.auth.internal.repository.UserRepository;
import com.example.RecycleProject.common.aop.LogTrace;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * LogAspect 의 pointcut 은 패키지 이름 문자열이라, 클래스를 옮기면 컴파일 에러 없이 로그만 사라진다.
 * 모듈마다 controller → service → repository 세 계층의 로그가 실제로 찍히는지 확인한다.
 */
class LogAspectTest extends BaseTest {

    @Autowired private JwtTokenProvider jwtTokenProvider;
    @Autowired private UserRepository userRepository;

    private final Logger logger = (Logger) LoggerFactory.getLogger(LogTrace.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void attach() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("각 모듈의 controller · service · repository 호출이 로그에 남는다")
    @CsvSource({
            "/api/regions,                     RegionController.getRegions,          RegionService.findAll,                       Repository.findAll",
            "/api/schedules/disposalOne?regionId=1&category=PLASTIC, DisposalScheduleController.getOne, DisposalScheduleService.getDisposalSchedule, DisposalScheduleRepository.findByRegion",
            "/api/board,                       BoardController.getAll,               BoardService.findAll,                        BoardRepository.findAllByOrderByCreatedAtDesc",
    })
    void logsEveryLayer(String url, String controller, String service, String repository) throws Exception {
        mockMvc.perform(get(url)).andExpect(status().isOk());

        assertLogged(controller, service, repository);
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("인증이 필요한 auth · feedback 모듈도 로그에 남는다")
    @CsvSource({
            "/api/auth/me,         user1@test.com,    LoginController.me,                     UserService.findOne,             Repository.findById",
            "/api/feedbacks/admin, admin@recycle.com, FeedbackController.findAdminFeedback,   FeedbackService.findAllFeedback, FeedbackRepository.findAllByOrderByCreatedAtDesc",
    })
    void logsEveryLayerAuthenticated(String url, String email, String controller, String service, String repository) throws Exception {
        // 로그인 API 대신 토큰을 직접 만든다 (로컬 Redis 의 refresh:{userId} 를 건드리지 않기 위해)
        // /api/feedbacks/admin 은 관리자 전용이라 db/demo 관리자로 부른다
        User user = userRepository.findByEmail(email).orElseThrow(); // db/demo 사용자
        String token = jwtTokenProvider.createAccessToken(user.getId(), user.getRole());
        appender.list.clear();

        mockMvc.perform(get(url).header("Authorization", "Bearer " + token)).andExpect(status().isOk());

        assertLogged(controller, service, repository);
    }

    private void assertLogged(String... calls) {
        List<String> messages = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        for (String call : calls) {
            assertThat(messages).as(call).anyMatch(m -> m.contains(call));
        }
    }
}
