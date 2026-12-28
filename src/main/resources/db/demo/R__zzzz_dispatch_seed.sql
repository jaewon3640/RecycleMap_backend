-- ============================================================
--  배차(W4) 시드 — 로컬·테스트 전용 (docs/w4-api-contract.md §5)
--
--  위치: classpath:db/demo — 기본(로컬)·테스트 프로파일의 spring.flyway.locations 에만 있다.
--        prod 프로파일은 classpath:db/migration 만 읽으므로 운영 DB 에는 절대 들어가지 않는다 (DispatchSeedTest 가 확인).
--  순서: repeatable 은 V3 뒤, description 알파벳 순. "zzzz_dispatch_seed" 는 "zzz_pivot_seed"(회사 · 계정 · 폐기물 종류) 뒤에 돈다.
--  멱등: 삭제 없음.
--      company        : uk_company_biz_no — 배출 회사 14곳 추가 (biz_no = W4-E-번호, source = SYNTH). W3 시드(SYNTH-*)는 건드리지 않는다
--      vehicle        : uk_vehicle_plate — 운반 회사마다 2~3대, 이 파일 값으로 맞춘다 (번호판 가짜 값, 차고 = 운반 회사 위치)
--      manifest       : memo 'W4 시드 #NN' 가 없을 때만 REQUESTED 로 넣는다. 이미 있으면(배차 · 확정 등으로 상태가 바뀌었어도) 두고 간다
--      manifest_history : 위 인계서에 이력이 하나도 없을 때만 생성 이력(null → REQUESTED, actor = 관리자) 1건
--  좌표는 자치구 중심 근사, 용량 · 신고량은 합성 가정값이다.
--  시간창(V4, 계약 §4e): 업종별 가정값 — 오전만 · 오후만 · 종일 · 좁은 창(1~2시간), 병원은 외래 전 새벽(07~09시).
--      company.default_*  : 이 파일 값으로 맞춘다(UPDATE). 목록에 없는 회사는 V4 기본값(09:00~18:00, 15분)
--      vehicle.shift_*    : 91나2002 는 새벽조(07~16시), 90가1003 은 늦은조(10~19시), 나머지 09~18시
--      manifest           : 일부만 인계서 자체 시간창 · 상차 시간 · 수거 희망일(2027-05-03 / 2027-05-04)을 준다(UPDATE, memo 기준)
-- ============================================================

-- 1. 배출 회사 14곳 (W3 시드의 2곳과 합쳐 서울 16곳)
INSERT INTO company (name, role, biz_no, address, lat, lng, district, source) VALUES
    ('종로인쇄',     'EMITTER', 'W4-E-0001', '서울특별시 종로구 종로 11',       37.5735, 126.9790, '종로구',   'SYNTH'),
    ('을지로금속',   'EMITTER', 'W4-E-0002', '서울특별시 중구 을지로 12',       37.5641, 126.9979, '중구',     'SYNTH'),
    ('용산전자',     'EMITTER', 'W4-E-0003', '서울특별시 용산구 한강대로 13',   37.5326, 126.9905, '용산구',   'SYNTH'),
    ('성북식품',     'EMITTER', 'W4-E-0004', '서울특별시 성북구 보문로 14',     37.5894, 127.0167, '성북구',   'SYNTH'),
    ('동대문섬유',   'EMITTER', 'W4-E-0005', '서울특별시 동대문구 천호대로 15', 37.5744, 127.0400, '동대문구', 'SYNTH'),
    ('광진가구',     'EMITTER', 'W4-E-0006', '서울특별시 광진구 능동로 16',     37.5385, 127.0823, '광진구',   'SYNTH'),
    ('중랑플라스틱', 'EMITTER', 'W4-E-0007', '서울특별시 중랑구 망우로 17',     37.6066, 127.0927, '중랑구',   'SYNTH'),
    ('노원병원',     'EMITTER', 'W4-E-0008', '서울특별시 노원구 노해로 18',     37.6542, 127.0568, '노원구',   'SYNTH'),
    ('은평제지',     'EMITTER', 'W4-E-0009', '서울특별시 은평구 통일로 19',     37.6027, 126.9291, '은평구',   'SYNTH'),
    ('신촌유리',     'EMITTER', 'W4-E-0010', '서울특별시 서대문구 연세로 20',   37.5791, 126.9368, '서대문구', 'SYNTH'),
    ('영등포기계',   'EMITTER', 'W4-E-0011', '서울특별시 영등포구 영중로 21',   37.5264, 126.8962, '영등포구', 'SYNTH'),
    ('구로디지털',   'EMITTER', 'W4-E-0012', '서울특별시 구로구 디지털로 22',   37.4954, 126.8874, '구로구',   'SYNTH'),
    ('관악목공',     'EMITTER', 'W4-E-0013', '서울특별시 관악구 관악로 23',     37.4784, 126.9516, '관악구',   'SYNTH'),
    ('강동화학',     'EMITTER', 'W4-E-0014', '서울특별시 강동구 천호대로 24',   37.5301, 127.1238, '강동구',   'SYNTH')
ON DUPLICATE KEY UPDATE name = VALUES(name), role = VALUES(role), address = VALUES(address),
                        lat = VALUES(lat), lng = VALUES(lng), district = VALUES(district), source = VALUES(source);

-- 1-1. 배출 회사 기본 시간창 · 상차 시간 (업종별 가정값)
UPDATE company c
JOIN (
    SELECT 'W4-E-0001' AS biz_no, '09:00:00' AS w_open, '18:00:00' AS w_close, 15 AS svc  -- 인쇄: 종일
    UNION ALL SELECT 'W4-E-0002', '13:00:00', '17:00:00', 25  -- 금속: 오후만, 상차 오래 걸림
    UNION ALL SELECT 'W4-E-0003', '09:00:00', '12:00:00', 15  -- 전자상가: 오전만 (오후 영업 전)
    UNION ALL SELECT 'W4-E-0004', '09:00:00', '11:00:00', 20  -- 식품: 좁은 창 (출하 전 2시간)
    UNION ALL SELECT 'W4-E-0005', '14:00:00', '18:00:00', 15  -- 섬유: 오후만
    UNION ALL SELECT 'W4-E-0006', '09:00:00', '18:00:00', 30  -- 가구: 종일, 부피가 커서 30분
    UNION ALL SELECT 'W4-E-0007', '09:00:00', '12:00:00', 15  -- 플라스틱: 오전만
    UNION ALL SELECT 'W4-E-0008', '07:00:00', '09:00:00', 20  -- 병원: 외래 시작 전 새벽
    UNION ALL SELECT 'W4-E-0009', '09:00:00', '18:00:00', 15  -- 제지: 종일
    UNION ALL SELECT 'W4-E-0010', '10:00:00', '11:00:00', 15  -- 유리: 좁은 창 (1시간)
    UNION ALL SELECT 'W4-E-0011', '13:00:00', '16:00:00', 25  -- 기계: 오후만
    UNION ALL SELECT 'W4-E-0012', '16:30:00', '17:30:00', 15  -- 업무시설: 업무 끝나기 직전 좁은 창
    UNION ALL SELECT 'W4-E-0013', '09:00:00', '18:00:00', 15  -- 목공: 종일
    UNION ALL SELECT 'W4-E-0014', '09:00:00', '12:00:00', 20  -- 화학: 오전만
) s ON s.biz_no = c.biz_no
SET c.default_window_open = s.w_open, c.default_window_close = s.w_close, c.default_service_minutes = s.svc;

-- 2. 차량: 그린운수 3대 · 한강물류 2대 (용량 3,000~8,000kg). 차고 = 운반 회사 위치. 근무: 새벽조 · 늦은조 하나씩
INSERT INTO vehicle (transporter_id, plate, capacity_kg, depot_lat, depot_lng, shift_start, shift_end)
SELECT c.company_id, s.plate, s.capacity_kg, c.lat, c.lng, s.shift_start, s.shift_end
FROM (
    SELECT '90가1001' AS plate, 'SYNTH-T-0001' AS biz_no, 8000.0 AS capacity_kg, '09:00:00' AS shift_start, '18:00:00' AS shift_end
    UNION ALL SELECT '90가1002', 'SYNTH-T-0001', 5000.0, '09:00:00', '18:00:00'
    UNION ALL SELECT '90가1003', 'SYNTH-T-0001', 3000.0, '10:00:00', '19:00:00'
    UNION ALL SELECT '91나2001', 'SYNTH-T-0002', 6000.0, '09:00:00', '18:00:00'
    UNION ALL SELECT '91나2002', 'SYNTH-T-0002', 4000.0, '07:00:00', '16:00:00'
) s
JOIN company c ON c.biz_no = s.biz_no
ON DUPLICATE KEY UPDATE transporter_id = VALUES(transporter_id), capacity_kg = VALUES(capacity_kg),
                        depot_lat = VALUES(depot_lat), depot_lng = VALUES(depot_lng),
                        shift_start = VALUES(shift_start), shift_end = VALUES(shift_end);

-- 3. REQUESTED 인계서 22건: 새솔자원(SYNTH-P-0001) 18건 · 푸른환경에너지(SYNTH-P-0002) 4건
INSERT INTO manifest (emitter_id, transporter_id, processor_id, waste_type_id, declared_kg, status, memo, version, created_at, updated_at)
SELECT e.company_id, NULL, p.company_id, w.waste_type_id, s.kg, 'REQUESTED', s.memo, 0, NOW(6), NOW(6)
FROM (
    SELECT 'W4 시드 #01' AS memo, 'W4-E-0001' AS emitter, 'SYNTH-P-0001' AS processor, '51-04' AS waste, 1200.0 AS kg
    UNION ALL SELECT 'W4 시드 #02', 'W4-E-0002', 'SYNTH-P-0001', '51-05', 2100.0
    UNION ALL SELECT 'W4 시드 #03', 'W4-E-0003', 'SYNTH-P-0001', '51-01',  800.0
    UNION ALL SELECT 'W4 시드 #04', 'W4-E-0004', 'SYNTH-P-0001', '51-08', 1500.0
    UNION ALL SELECT 'W4 시드 #05', 'W4-E-0005', 'SYNTH-P-0001', '51-07',  950.0
    UNION ALL SELECT 'W4 시드 #06', 'W4-E-0006', 'SYNTH-P-0001', '51-03', 1800.0
    UNION ALL SELECT 'W4 시드 #07', 'W4-E-0007', 'SYNTH-P-0001', '51-01', 1300.0
    UNION ALL SELECT 'W4 시드 #08', 'W4-E-0008', 'SYNTH-P-0001', '51-02',  600.0
    UNION ALL SELECT 'W4 시드 #09', 'W4-E-0009', 'SYNTH-P-0001', '51-04', 1700.0
    UNION ALL SELECT 'W4 시드 #10', 'W4-E-0010', 'SYNTH-P-0001', '51-06',  700.0
    UNION ALL SELECT 'W4 시드 #11', 'W4-E-0011', 'SYNTH-P-0001', '51-05', 2400.0
    UNION ALL SELECT 'W4 시드 #12', 'W4-E-0012', 'SYNTH-P-0001', '51-01', 1100.0
    UNION ALL SELECT 'W4 시드 #13', 'W4-E-0013', 'SYNTH-P-0001', '51-03',  900.0
    UNION ALL SELECT 'W4 시드 #14', 'W4-E-0014', 'SYNTH-P-0001', '51-07', 1250.0
    UNION ALL SELECT 'W4 시드 #15', 'SYNTH-E-0001', 'SYNTH-P-0001', '51-01', 1000.0
    UNION ALL SELECT 'W4 시드 #16', 'SYNTH-E-0002', 'SYNTH-P-0001', '51-04',  500.0
    UNION ALL SELECT 'W4 시드 #17', 'W4-E-0003', 'SYNTH-P-0001', '51-06',  400.0
    UNION ALL SELECT 'W4 시드 #18', 'W4-E-0011', 'SYNTH-P-0001', '51-02',  650.0
    UNION ALL SELECT 'W4 시드 #19', 'W4-E-0006', 'SYNTH-P-0002', '51-03', 1400.0
    UNION ALL SELECT 'W4 시드 #20', 'W4-E-0007', 'SYNTH-P-0002', '51-01',  900.0
    UNION ALL SELECT 'W4 시드 #21', 'W4-E-0014', 'SYNTH-P-0002', '51-08', 2000.0
    UNION ALL SELECT 'W4 시드 #22', 'W4-E-0005', 'SYNTH-P-0002', '51-07',  750.0
) s
JOIN company e ON e.biz_no = s.emitter
JOIN company p ON p.biz_no = s.processor
JOIN waste_type w ON w.code = s.waste
WHERE NOT EXISTS (SELECT 1 FROM manifest m WHERE m.memo = s.memo);

-- 3-1. 인계서 자체 수거 조건 (일부만, 나머지는 null = 회사 기본값 · 날짜 무관)
UPDATE manifest m
JOIN (
    SELECT 'W4 시드 #05' AS memo, CAST('2027-05-04' AS DATE) AS pickup, CAST(NULL AS TIME) AS w_open, CAST(NULL AS TIME) AS w_close, CAST(NULL AS SIGNED) AS svc  -- 다른 날 수거
    UNION ALL SELECT 'W4 시드 #13', '2027-05-04', NULL, NULL, NULL                          -- 다른 날 수거
    UNION ALL SELECT 'W4 시드 #09', '2027-05-03', NULL, NULL, NULL                          -- 그날 수거
    UNION ALL SELECT 'W4 시드 #11', NULL, NULL, NULL, 40                                    -- 대형 기계: 상차 40분
    UNION ALL SELECT 'W4 시드 #16', NULL, '10:00:00', '10:30:00', NULL                      -- 좁은 창 30분
    UNION ALL SELECT 'W4 시드 #17', NULL, '13:00:00', '15:00:00', NULL                      -- 회사 기본(오전)과 다른 오후 창
) s ON s.memo = m.memo
SET m.pickup_date = s.pickup, m.window_open = s.w_open, m.window_close = s.w_close, m.service_minutes = s.svc;

-- 4. 생성 이력 (actor = 시드 관리자 계정)
INSERT INTO manifest_history (manifest_id, from_status, to_status, actor_user_id, at, memo)
SELECT m.manifest_id, NULL, 'REQUESTED', u.user_id, m.created_at, NULL
FROM manifest m
JOIN `user` u ON u.email = 'admin@recycle.com'
WHERE m.memo LIKE 'W4 시드 #%'
  AND NOT EXISTS (SELECT 1 FROM manifest_history h WHERE h.manifest_id = m.manifest_id);
