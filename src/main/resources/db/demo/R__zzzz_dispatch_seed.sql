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

-- 2. 차량: 그린운수 3대 · 한강물류 2대 (용량 3,000~8,000kg). 차고 = 운반 회사 위치
INSERT INTO vehicle (transporter_id, plate, capacity_kg, depot_lat, depot_lng)
SELECT c.company_id, s.plate, s.capacity_kg, c.lat, c.lng
FROM (
    SELECT '90가1001' AS plate, 'SYNTH-T-0001' AS biz_no, 8000.0 AS capacity_kg
    UNION ALL SELECT '90가1002', 'SYNTH-T-0001', 5000.0
    UNION ALL SELECT '90가1003', 'SYNTH-T-0001', 3000.0
    UNION ALL SELECT '91나2001', 'SYNTH-T-0002', 6000.0
    UNION ALL SELECT '91나2002', 'SYNTH-T-0002', 4000.0
) s
JOIN company c ON c.biz_no = s.biz_no
ON DUPLICATE KEY UPDATE transporter_id = VALUES(transporter_id), capacity_kg = VALUES(capacity_kg),
                        depot_lat = VALUES(depot_lat), depot_lng = VALUES(depot_lng);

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

-- 4. 생성 이력 (actor = 시드 관리자 계정)
INSERT INTO manifest_history (manifest_id, from_status, to_status, actor_user_id, at, memo)
SELECT m.manifest_id, NULL, 'REQUESTED', u.user_id, m.created_at, NULL
FROM manifest m
JOIN `user` u ON u.email = 'admin@recycle.com'
WHERE m.memo LIKE 'W4 시드 #%'
  AND NOT EXISTS (SELECT 1 FROM manifest_history h WHERE h.manifest_id = m.manifest_id);
