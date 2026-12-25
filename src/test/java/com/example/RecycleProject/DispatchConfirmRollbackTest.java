package com.example.RecycleProject;

import com.example.RecycleProject.auth.AuthenticatedActor;
import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.repository.UserRepository;
import com.example.RecycleProject.common.exception.ApiException;
import com.example.RecycleProject.common.exception.BusinessException;
import com.example.RecycleProject.common.exception.ErrorCode;
import com.example.RecycleProject.dispatch.internal.dto.DispatchDTO;
import com.example.RecycleProject.dispatch.internal.service.DispatchService;
import com.example.RecycleProject.manifest.ManifestDispatchPort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * 확정 중 실패 → 전체 롤백 (docs/w4-api-contract.md §2 "하나라도 실패하면 확정 전체를 되돌린다").
 * 첫 인계서는 실제로 ASSIGNED 로 바뀐 뒤 두 번째 manifestPort.assign 에서 실패하게 만든다(spy).
 * 롤백을 진짜 커밋 기준으로 보려고 @Transactional 테스트를 쓰지 않는다. 만든 행은 끝에 지운다.
 */
@SpringBootTest
class DispatchConfirmRollbackTest {

    private static final LocalDate DATE = LocalDate.of(2027, 4, 1);

    @Autowired private DispatchService dispatchService;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcTemplate jdbc;
    @MockitoSpyBean private ManifestDispatchPort manifestPort;

    private AuthenticatedActor admin;
    private long transporterCo, processorCo, emitterCo, vehicleId;
    private final List<Long> manifests = new ArrayList<>();
    private Long dispatchId;

    @BeforeEach
    void setUp() {
        User u = userRepository.findByEmail("admin@recycle.com").orElseThrow();
        admin = new AuthenticatedActor(u.getId(), u.getRole(), u.getCompanyId());
        transporterCo = jdbc.queryForObject("SELECT company_id FROM company WHERE biz_no = 'SYNTH-T-0001'", Long.class);
        processorCo = insert("INSERT INTO company (name, role, biz_no, lat, lng, source) VALUES ('롤백자원', 'PROCESSOR', 'TEST-RB-P', 37.50, 127.10, 'SYNTH')");
        emitterCo = insert("INSERT INTO company (name, role, biz_no, lat, lng, source) VALUES ('롤백배출', 'EMITTER', 'TEST-RB-E', 37.50, 127.03, 'SYNTH')");
        vehicleId = insert("INSERT INTO vehicle (transporter_id, plate, capacity_kg, depot_lat, depot_lng) VALUES ("
                + transporterCo + ", '롤백1', 5000.0, 37.50, 127.00)");
        long wasteType = jdbc.queryForObject("SELECT waste_type_id FROM waste_type WHERE code = '51-01'", Long.class);
        for (int i = 0; i < 3; i++) {
            manifests.add(insert("INSERT INTO manifest (emitter_id, processor_id, waste_type_id, declared_kg, status, version, created_at, updated_at) "
                    + "VALUES (" + emitterCo + ", " + processorCo + ", " + wasteType + ", 100.0, 'REQUESTED', 0, NOW(6), NOW(6))"));
        }
    }

    @AfterEach
    void cleanUp() {
        if (dispatchId != null) {
            jdbc.update("DELETE FROM route_stop WHERE dispatch_id = ?", dispatchId);
            jdbc.update("DELETE FROM dispatch WHERE dispatch_id = ?", dispatchId);
        }
        for (Long id : manifests) {
            jdbc.update("DELETE FROM manifest_history WHERE manifest_id = ?", id);
            jdbc.update("DELETE FROM manifest WHERE manifest_id = ?", id);
        }
        jdbc.update("DELETE FROM vehicle WHERE vehicle_id = ?", vehicleId);
        jdbc.update("DELETE FROM company WHERE company_id IN (?, ?)", processorCo, emitterCo);
    }

    @Test
    @DisplayName("두 번째 인계서 배정이 실패하면 409, 배차는 PLANNED · version 그대로, 첫 인계서의 ASSIGNED 와 이력도 롤백")
    void confirmRollsBackEverything() {
        DispatchDTO.DispatchView d = dispatchService.create(new DispatchDTO.CreateRequest(DATE, vehicleId, processorCo), admin);
        dispatchId = d.id();
        long version = d.version();
        for (Long m : manifests) {
            version = dispatchService.addStop(dispatchId, new DispatchDTO.AddStopRequest(m, null, version), admin).version();
        }

        AtomicInteger calls = new AtomicInteger();
        doAnswer(inv -> {
            if (calls.incrementAndGet() == 2) throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION);
            return inv.callRealMethod();
        }).when(manifestPort).assign(any(), any(), any(), any());

        BusinessException e = catchThrowableOfType(BusinessException.class,
                () -> dispatchService.confirm(dispatchId, new DispatchDTO.ConfirmRequest(3L), admin));
        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION);
        assertThat(calls.get()).isEqualTo(2); // 첫 번째는 실제로 배정까지 갔다

        assertThat(jdbc.queryForMap("SELECT status, version FROM dispatch WHERE dispatch_id = ?", dispatchId))
                .containsEntry("status", "PLANNED").containsEntry("version", 3L);
        for (Long m : manifests) {
            assertThat(jdbc.queryForMap("SELECT status, transporter_id, version FROM manifest WHERE manifest_id = ?", m))
                    .containsEntry("status", "REQUESTED").containsEntry("transporter_id", null).containsEntry("version", 0L);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM manifest_history WHERE manifest_id = ?", Integer.class, m)).isZero();
        }

        // 실패 원인이 없어지면 같은 version 으로 다시 확정할 수 있다
        doAnswer(inv -> inv.callRealMethod()).when(manifestPort).assign(any(), any(), any(), any());
        assertThat(dispatchService.confirm(dispatchId, new DispatchDTO.ConfirmRequest(3L), admin).status().name()).isEqualTo("CONFIRMED");
        for (Long m : manifests) {
            assertThat(jdbc.queryForObject("SELECT status FROM manifest WHERE manifest_id = ?", String.class, m)).isEqualTo("ASSIGNED");
        }
    }

    private long insert(String sql) {
        // JdbcTemplate 은 문장마다 커넥션을 새로 잡을 수 있으므로 LAST_INSERT_ID() 대신 KeyHolder 를 쓴다
        org.springframework.jdbc.support.GeneratedKeyHolder keys = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.update(con -> con.prepareStatement(sql, java.sql.Statement.RETURN_GENERATED_KEYS), keys);
        return keys.getKey().longValue();
    }
}
