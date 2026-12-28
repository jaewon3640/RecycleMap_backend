package com.example.RecycleProject;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;

import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 계근 연동 테스트 데이터. 시드와 섞이지 않게 회사 · 차량 · 계근기를 새로 만든다.
 * 커밋하는 테스트는 끝에 {@link #cleanUp} 으로 자기가 만든 행만 지운다 (롤백 테스트는 부르지 않아도 된다).
 */
public class ScaleFixture {

    public static final LocalDate DAY = LocalDate.of(2027, 5, 3);

    private final JdbcTemplate jdbc;
    public final String tag = UUID.randomUUID().toString().substring(0, 8);
    private final List<Long> companies = new ArrayList<>();
    private int dispatches;
    public final long emitter, transporter, processor, otherProcessor, wasteTypeId, scale, otherScale, vehicle;
    public final String plate = "T" + tag;

    public ScaleFixture(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        emitter = company("EMITTER");
        transporter = company("TRANSPORTER");
        processor = company("PROCESSOR");
        otherProcessor = company("PROCESSOR");
        wasteTypeId = jdbc.queryForObject("SELECT waste_type_id FROM waste_type WHERE code = '51-01'", Long.class);
        scale = insert("INSERT INTO scale (processor_id, name, status) VALUES (?, '테스트 계근대', 'ACTIVE')", processor);
        otherScale = insert("INSERT INTO scale (processor_id, name, status) VALUES (?, '다른 회사 계근대', 'ACTIVE')", otherProcessor);
        vehicle = vehicle(plate);
    }

    public long vehicle(String plate) {
        return insert("INSERT INTO vehicle (transporter_id, plate, capacity_kg, depot_lat, depot_lng) VALUES (?, ?, 30000, 37.5, 127.0)", transporter, plate);
    }

    public long manifest(String status, double declaredKg) {
        return manifest(status, declaredKg, processor);
    }

    public long manifest(String status, double declaredKg, long processorId) {
        return insert("""
                INSERT INTO manifest (emitter_id, transporter_id, processor_id, waste_type_id, declared_kg, status, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 2, NOW(6), NOW(6))""", emitter, transporter, processorId, wasteTypeId, declaredKg, status);
    }

    /** 배차 + 정지점 (manifestIds 순서). */
    public long dispatch(long vehicleId, LocalDate date, String status, long... manifestIds) {
        dispatches++;
        long id = insert("""
                INSERT INTO dispatch (vehicle_id, dispatch_date, processor_id, status, assigned_kg, total_meters, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 0, 0, 1, NOW(6), NOW(6))""", vehicleId, date, processor, status);
        int seq = 1;
        for (long m : manifestIds) {
            jdbc.update("INSERT INTO route_stop (dispatch_id, seq, manifest_id, eta, arrival, departure) VALUES (?, ?, ?, NOW(6), NOW(6), NOW(6))", id, seq++, m);
        }
        return id;
    }

    /** 그날의 CONFIRMED 배차에 실린 인계서 한 건. */
    public long loaded(double declaredKg) {
        long id = manifest("IN_TRANSIT", declaredKg);
        dispatch(vehicle, DAY, "CONFIRMED", id);
        return id;
    }

    public String topic() {
        return topic(processor, scale);
    }

    public static String topic(long processorId, long scaleId) {
        return "scale/" + processorId + "/" + scaleId + "/reading";
    }

    public String id(String name) {
        return tag + "-" + name;
    }

    public byte[] body(String messageId, String plate, double gross, double tare, LocalDate date) {
        return body(messageId, scale, plate, gross, tare, date);
    }

    public byte[] body(String messageId, long scaleId, String plate, double gross, double tare, LocalDate date) {
        return ("{\"messageId\":\"" + messageId + "\",\"scaleId\":" + scaleId + ",\"plate\":\"" + plate + "\",\"grossKg\":" + gross
                + ",\"tareKg\":" + tare + ",\"measuredAt\":\"" + date + "T10:35:00+09:00\"}").getBytes(StandardCharsets.UTF_8);
    }

    public byte[] body(String messageId, double gross, double tare) {
        return body(messageId, plate, gross, tare, DAY);
    }

    public String status(long manifestId) {
        return jdbc.queryForObject("SELECT status FROM manifest WHERE manifest_id = ?", String.class, manifestId);
    }

    public int count(String table, String where, Object... args) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE " + where, Integer.class, args);
    }

    public int weighings(long manifestId) {
        return count("weighing", "manifest_id = ?", manifestId);
    }

    public int history(long manifestId, String kind) {
        return count("manifest_history", "manifest_id = ? AND kind = ?", manifestId, kind);
    }

    public List<String> results(String messageId) {
        return jdbc.queryForList("SELECT result FROM reading_log WHERE message_id = ? ORDER BY reading_log_id", String.class, messageId);
    }

    public Long pendingId(String messageId) {
        return jdbc.queryForObject("SELECT pending_id FROM pending_reading WHERE message_id = ?", Long.class, messageId);
    }

    public void cleanUp() {
        String mine = " IN (?, ?)";
        jdbc.update("DELETE x FROM mqtt_message x JOIN reading_log l ON l.message_id = x.message_id WHERE l.processor_id" + mine, processor, otherProcessor);
        jdbc.update("DELETE FROM reading_log WHERE processor_id" + mine, processor, otherProcessor);
        jdbc.update("DELETE r FROM pending_reading_resolution r JOIN pending_reading p ON p.pending_id = r.pending_id WHERE p.processor_id" + mine, processor, otherProcessor);
        jdbc.update("DELETE FROM pending_reading WHERE processor_id" + mine, processor, otherProcessor);
        for (String table : List.of("manifest_history", "weighing", "route_stop")) {
            jdbc.update("DELETE t FROM " + table + " t JOIN manifest m ON m.manifest_id = t.manifest_id WHERE m.emitter_id = ?", emitter);
        }
        jdbc.update("DELETE d FROM dispatch d JOIN vehicle v ON v.vehicle_id = d.vehicle_id WHERE v.transporter_id = ?", transporter);
        jdbc.update("DELETE FROM manifest WHERE emitter_id = ?", emitter);
        jdbc.update("DELETE FROM vehicle WHERE transporter_id = ?", transporter);
        jdbc.update("DELETE FROM scale WHERE processor_id" + mine, processor, otherProcessor);
        for (Long id : companies) jdbc.update("DELETE FROM company WHERE company_id = ?", id);
    }

    private long company(String role) {
        long id = insert("INSERT INTO company (name, role, biz_no, district, source) VALUES (?, ?, ?, '테스트구', 'SYNTH')",
                "계근" + role + companies.size(), role, "S" + tag + companies.size());
        companies.add(id);
        return id;
    }

    private long insert(String sql, Object... args) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }
}
