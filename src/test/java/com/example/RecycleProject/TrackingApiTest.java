package com.example.RecycleProject;

import com.example.RecycleProject.manifest.ManifestStatus;
import com.example.RecycleProject.tracking.internal.domain.LocationPoint;
import com.example.RecycleProject.tracking.internal.domain.RouteSummary;
import com.example.RecycleProject.tracking.internal.domain.TrackPoint;
import com.example.RecycleProject.tracking.internal.repository.ManifestStatusStore;
import com.example.RecycleProject.tracking.internal.repository.RouteSummaryRepository;
import com.example.RecycleProject.tracking.internal.service.LocationRecorder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 위치추적 · 관제 API (docs/w7-api-contract.md §2, §3b, §4) */
class TrackingApiTest extends TrackingTestBase {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String BATCH = "/api/tracking/batch";

    @Autowired LocationRecorder recorder;
    @Autowired RouteSummaryRepository summaries;
    @Autowired ManifestStatusStore statuses;
    @Autowired jakarta.persistence.EntityManager entityManager;

    // ───────────────────────── 수집 ─────────────────────────

    @Test
    @DisplayName("batch: 받은 점만 vehicleId 를 key 로 Kafka 에 보내고 202, 거절한 점은 번호와 사유")
    void batch() throws Exception {
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        Instant now = Instant.now();
        String points = point(now, 37.5, 127.0) + "," + point(now, 37.6, 127.1) + "," + point(now.minusSeconds(5), 95, 127.0)
                + "," + point(now.plusSeconds(120), 37.5, 127.0) + "," + point(now.minusSeconds(90_000), 37.5, 127.0);
        call(post(BATCH), transporter, body(f.vehicle, points)).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.accepted").value(1))
                .andExpect(jsonPath("$.rejected[*].index", contains(1, 2, 3, 4)))
                .andExpect(jsonPath("$.rejected[*].reason", contains("DUPLICATE_IN_BATCH", "OUT_OF_RANGE", "FUTURE", "TOO_OLD")));

        ArgumentCaptor<String> value = ArgumentCaptor.forClass(String.class);
        verify(kafka).send(eq("vehicle.location"), eq(String.valueOf(f.vehicle)), value.capture());
        LocationPoint sent = objectMapper.readValue(value.getValue(), LocationPoint.class);
        assertThat(sent.vehicleId()).isEqualTo(f.vehicle);
        assertThat(sent.recordedAt()).isEqualTo(now.truncatedTo(ChronoUnit.MILLIS));
        assertThat(sent.lat()).isEqualTo(37.5);
    }

    @Test
    @DisplayName("batch: 다 걸러져도 202 accepted 0, Kafka 에는 보내지 않는다")
    void allRejected() throws Exception {
        call(post(BATCH), transporter, body(f.vehicle, point(Instant.now(), 95, 127))).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.accepted").value(0)).andExpect(jsonPath("$.rejected", hasSize(1)));
        verifyNoInteractions(kafka);
    }

    @Test
    @DisplayName("batch 점 개수: 1 ~ 100 은 받고 0 · 101 · 없음은 400, 필수값이 빠진 점도 400")
    void batchSize() throws Exception {
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        call(post(BATCH), transporter, body(f.vehicle, points(100))).andExpect(status().isAccepted()).andExpect(jsonPath("$.accepted").value(100));
        code(call(post(BATCH), transporter, body(f.vehicle, points(101))), 400, "INVALID_INPUT");
        code(call(post(BATCH), transporter, body(f.vehicle, "")), 400, "INVALID_INPUT");
        code(call(post(BATCH), transporter, "{\"vehicleId\":" + f.vehicle + "}"), 400, "INVALID_INPUT");
        code(call(post(BATCH), transporter, body(f.vehicle, "{\"lat\":1,\"lng\":1}")), 400, "INVALID_INPUT");
        code(call(post(BATCH), transporter, "{\"points\":[]}"), 400, "INVALID_INPUT");
    }

    @Test
    @DisplayName("batch 검사 순서: 401 → 400 MALFORMED → 404 → 403 → 400. 관리자도 보낼 수 없다")
    void batchOrder() throws Exception {
        String empty = body(f.vehicle, ""); // 점이 없어 400 감이지만 권한이 먼저다
        mockMvc.perform(post(BATCH)).andExpect(status().isUnauthorized());
        code(call(post(BATCH), emitter, "{"), 400, "MALFORMED_REQUEST");
        code(call(post(BATCH), emitter, body(999_999_999, "")), 404, "VEHICLE_NOT_FOUND");
        for (String token : List.of(admin, otherTransporter, emitter, processor)) code(call(post(BATCH), token, empty), 403, "ACCESS_DENIED");
        code(call(post(BATCH), transporter, empty), 400, "INVALID_INPUT");
        verifyNoInteractions(kafka);
    }

    @Test
    @DisplayName("Kafka 전송이 실패하면 503 TRACKING_UNAVAILABLE (한 점만 실패해도 묶음째 다시 보내야 한다)")
    void brokerFailure() throws Exception {
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null))
                .thenReturn(CompletableFuture.failedFuture(new org.apache.kafka.common.errors.TimeoutException("브로커 없음")));
        code(call(post(BATCH), transporter, body(f.vehicle, points(2))), 503, "TRACKING_UNAVAILABLE");
    }

    // ───────────────────────── 최신 위치 ─────────────────────────

    @Test
    @DisplayName("positions: 최신 위치 + 번호판 · 회사 · 배차, 30초가 지나면 stale, 위치가 없는 차량은 빠진다")
    void positions() throws Exception {
        long quiet = f.vehicle("Q" + f.tag), old = f.vehicle("O" + f.tag);
        cleanKey("vehicle:pos:" + old);
        long dispatch = f.dispatch(f.vehicle, LocalDate.now(SEOUL), "CONFIRMED");
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        recorder.record(List.of(location(f.vehicle, now, 37.5, 40.0), location(old, now.minusSeconds(40), 37.7, null)));

        call(get("/api/tracking/positions"), transporter, null).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].length()").value(10))
                .andExpect(jsonPath("$[0].vehicleId").value(f.vehicle)).andExpect(jsonPath("$[0].plate").value(f.plate))
                .andExpect(jsonPath("$[0].transporterId").value(f.transporter)).andExpect(jsonPath("$[0].lat").value(37.5))
                .andExpect(jsonPath("$[0].speedKmh").value(40.0)).andExpect(jsonPath("$[0].heading").value(90.0))
                .andExpect(jsonPath("$[0].recordedAt").value(endsWith("+09:00"))).andExpect(jsonPath("$[0].dispatchId").value(dispatch))
                .andExpect(jsonPath("$[0].stale").value(false))
                .andExpect(jsonPath("$[1].vehicleId").value(old)).andExpect(jsonPath("$[1].stale").value(true))
                .andExpect(jsonPath("$[1].speedKmh").value(nullValue())).andExpect(jsonPath("$[1].dispatchId").value(nullValue()));
        call(get("/api/tracking/positions"), admin, null).andExpect(jsonPath("$[*].vehicleId", hasItems((int) f.vehicle, (int) old)))
                .andExpect(jsonPath("$[*].vehicleId", not(hasItem((int) quiet))));
        call(get("/api/tracking/positions"), otherTransporter, null).andExpect(jsonPath("$", empty()));
    }

    // ───────────────────────── 궤적 ─────────────────────────

    @Test
    @DisplayName("track: 보존 기간 안은 RAW 오름차순 · summary null, 지난 날은 SUMMARY, 요약이 아직 없으면 RAW, 아무것도 없으면 빈 목록")
    void track() throws Exception {
        LocalDate today = LocalDate.now(SEOUL);
        Instant noon = today.minusDays(1).atTime(12, 0).atZone(SEOUL).toInstant();
        recorder.record(List.of(location(f.vehicle, noon.plusSeconds(5), 37.6, 50.0), location(f.vehicle, noon, 37.5, 40.0)));
        track(today.minusDays(1)).andExpect(status().isOk()).andExpect(jsonPath("$.source").value("RAW")).andExpect(jsonPath("$.summary").value(nullValue()))
                .andExpect(jsonPath("$.vehicleId").value(f.vehicle)).andExpect(jsonPath("$.date").value(today.minusDays(1).toString()))
                .andExpect(jsonPath("$.points[*].lat", contains(37.5, 37.6)))
                .andExpect(jsonPath("$.points[0].recordedAt").value(today.minusDays(1) + "T12:00:00+09:00"))
                .andExpect(jsonPath("$.points[0].speedKmh").value(40.0));

        LocalDate old = today.minusDays(8);
        track(today.minusDays(7)).andExpect(jsonPath("$.source").value("RAW")).andExpect(jsonPath("$.points", empty()));
        track(old).andExpect(status().isOk()).andExpect(jsonPath("$.source").value("SUMMARY"))
                .andExpect(jsonPath("$.points", empty())).andExpect(jsonPath("$.summary").value(nullValue()));

        Instant oldNoon = old.atTime(12, 0).atZone(SEOUL).toInstant();
        recorder.record(List.of(location(f.vehicle, oldNoon, 37.1, null)));
        track(old).andExpect(jsonPath("$.source").value("RAW")).andExpect(jsonPath("$.points", hasSize(1))); // 정리 잡이 아직 안 돈 날

        summaries.insertIfAbsent(RouteSummary.of(f.vehicle, old, List.of(new TrackPoint(oldNoon, 37.1, 127.0, 30.0),
                new TrackPoint(oldNoon.plusSeconds(60), 37.2, 127.0, null))));
        track(old).andExpect(jsonPath("$.source").value("SUMMARY")).andExpect(jsonPath("$.points[*].lat", contains(37.1, 37.2)))
                .andExpect(jsonPath("$.points[1].speedKmh").value(nullValue()))
                .andExpect(jsonPath("$.summary.pointCount").value(2)).andExpect(jsonPath("$.summary.distanceKm").value(closeTo(11.12, 0.01)))
                .andExpect(jsonPath("$.summary.maxSpeedKmh").value(30.0))
                .andExpect(jsonPath("$.summary.firstAt").value(old + "T12:00:00+09:00")).andExpect(jsonPath("$.summary.lastAt").value(old + "T12:01:00+09:00"));
    }

    @Test
    @DisplayName("track 검사 순서: 404 → 403 → 400 (없음 · 형식 · 미래)")
    void trackErrors() throws Exception {
        String url = "/api/tracking/vehicles/" + f.vehicle + "/track";
        code(call(get("/api/tracking/vehicles/999999999/track"), emitter, null), 404, "VEHICLE_NOT_FOUND");
        for (String token : List.of(otherTransporter, emitter, processor)) code(call(get(url), token, null), 403, "ACCESS_DENIED");
        for (String date : List.of("", "?date=2026-13-01", "?date=" + LocalDate.now(SEOUL).plusDays(1))) {
            code(call(get(url + date), admin, null), 400, "INVALID_INPUT");
        }
        mockMvc.perform(get(url)).andExpect(status().isUnauthorized());
    }

    // ───────────────────────── 관제 ─────────────────────────

    @Test
    @DisplayName("control: 그날 배차와 정지점, 상태는 Redis 가 먼저고 없으면 DB. 자기 회사 배차만 보인다")
    void control() throws Exception {
        LocalDate today = LocalDate.now(SEOUL);
        jdbc.update("UPDATE company SET lat = 37.51, lng = 127.04 WHERE company_id = ?", f.emitter);
        jdbc.update("UPDATE company SET lat = 37.61, lng = 126.91 WHERE company_id = ?", f.processor);
        long m1 = f.manifest("ASSIGNED", 100), m2 = f.manifest("ASSIGNED", 100);
        cleanKey("manifest:status:" + m1);
        cleanKey("manifest:status:" + m2);
        long dispatch = f.dispatch(f.vehicle, today, "CONFIRMED", m1, m2);
        statuses.updateIfNewer(m2, ManifestStatus.IN_TRANSIT, 1);

        for (String url : List.of("/api/tracking/control", "/api/tracking/control?date=" + today)) {
            call(get(url), transporter, null).andExpect(status().isOk()).andExpect(jsonPath("$.date").value(today.toString()))
                    .andExpect(jsonPath("$.dispatches", hasSize(1)))
                    .andExpect(jsonPath("$.dispatches[0].dispatchId").value(dispatch)).andExpect(jsonPath("$.dispatches[0].plate").value(f.plate))
                    .andExpect(jsonPath("$.dispatches[0].vehicleId").value(f.vehicle)).andExpect(jsonPath("$.dispatches[0].status").value("CONFIRMED"))
                    .andExpect(jsonPath("$.dispatches[0].stops[*].seq", contains(1, 2)))
                    .andExpect(jsonPath("$.dispatches[0].stops[*].manifestId", contains((int) m1, (int) m2)))
                    .andExpect(jsonPath("$.dispatches[0].stops[*].manifestStatus", contains("ASSIGNED", "IN_TRANSIT")))
                    .andExpect(jsonPath("$.dispatches[0].stops[0].lat").value(37.51)).andExpect(jsonPath("$.dispatches[0].stops[0].eta").value(endsWith("+09:00")))
                    .andExpect(jsonPath("$.dispatches[0].depot.lat").value(37.5)).andExpect(jsonPath("$.dispatches[0].depot.lng").value(127.0))
                    .andExpect(jsonPath("$.dispatches[0].processor.id").value(f.processor)).andExpect(jsonPath("$.dispatches[0].processor.name").value("계근PROCESSOR2"))
                    .andExpect(jsonPath("$.dispatches[0].processor.lat").value(37.61)).andExpect(jsonPath("$.dispatches[0].processor.lng").value(126.91));
        }
        jdbc.update("UPDATE company SET lat = NULL, lng = NULL WHERE company_id = ?", f.processor); // 좌표가 아직 없는 처리시설: 이름은 준다
        entityManager.clear(); // 테스트가 한 트랜잭션이라 앞에서 읽은 회사가 남아 있다
        call(get("/api/tracking/control"), transporter, null).andExpect(jsonPath("$.dispatches[0].processor.id").value(f.processor))
                .andExpect(jsonPath("$.dispatches[0].processor.lat").value(nullValue()));
        call(get("/api/tracking/control"), admin, null).andExpect(jsonPath("$.dispatches[*].dispatchId", hasItem((int) dispatch)));
        call(get("/api/tracking/control"), otherTransporter, null).andExpect(jsonPath("$.dispatches", empty()));
        code(call(get("/api/tracking/control?date=x"), admin, null), 400, "INVALID_INPUT");
    }

    @Test
    @DisplayName("positions · control: 배출자 · 처리자 403, 토큰 없으면 401")
    void viewersOnly() throws Exception {
        for (String url : List.of("/api/tracking/positions", "/api/tracking/control")) {
            for (String token : List.of(emitter, processor)) code(call(get(url), token, null), 403, "ACCESS_DENIED");
            mockMvc.perform(get(url)).andExpect(status().isUnauthorized());
        }
    }

    private org.springframework.test.web.servlet.ResultActions track(LocalDate date) throws Exception {
        return call(get("/api/tracking/vehicles/" + f.vehicle + "/track?date=" + date), transporter, null);
    }

    private static LocationPoint location(long vehicleId, Instant at, double lat, Double speed) {
        return new LocationPoint(vehicleId, at, lat, 127.0, speed, 90.0, Instant.now().truncatedTo(ChronoUnit.MILLIS));
    }

    private static String point(Instant at, double lat, double lng) {
        return "{\"recordedAt\":\"" + OffsetDateTime.ofInstant(at, SEOUL) + "\",\"lat\":" + lat + ",\"lng\":" + lng + ",\"speedKmh\":40.5,\"heading\":90}";
    }

    private static String points(int n) {
        Instant now = Instant.now();
        return IntStream.range(0, n).mapToObj(i -> point(now.minusSeconds(i * 5L), 37.5, 127.0)).collect(Collectors.joining(","));
    }

    private static String body(long vehicleId, String points) {
        return "{\"vehicleId\":" + vehicleId + ",\"points\":[" + points + "]}";
    }
}
