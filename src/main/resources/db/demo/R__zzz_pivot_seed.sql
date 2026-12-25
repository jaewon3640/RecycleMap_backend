-- ============================================================
--  피벗(W3) 시드 — 로컬·테스트 전용 (docs/w3-api-contract.md §6)
--
--  위치: classpath:db/demo — 기본(로컬)·테스트 프로파일의 spring.flyway.locations 에만 있다.
--        prod 프로파일은 classpath:db/migration 만 읽으므로 운영 DB 에는 절대 들어가지 않는다 (FlywayMigrationTest 가 확인).
--  순서: repeatable 은 V2 뒤, description 알파벳 순. "zzz_pivot_seed" 는 "zz_local_demo_data"(관리자 계정) 뒤에 돈다.
--  멱등: 삭제 없음. 자연키 upsert.
--      waste_type : uk_waste_type_code(code) — 이 파일 값으로 맞춘다
--      company    : uk_company_biz_no(biz_no) — 이 파일 값으로 맞춘다 (SYNTH 사업자번호는 가짜: SYNTH-역할-번호)
--      user       : uk_users_email(email) — 이미 있는 계정은 건드리지 않는다 (데모 계정 규칙과 같음)
--  비밀번호: 기존 데모 계정과 같은 BCrypt "1234".
--  회사 · 폐기물 코드는 합성 가정값이다. 공공데이터 회사 목록(D1)과 실제 폐기물 분류 코드는 API 키가 생긴 뒤 바꾼다.
-- ============================================================

-- 1. 폐기물 종류 (코드는 가정값)
INSERT INTO waste_type (code, name, treatment_method) VALUES
    ('51-01', '폐합성수지', '소각·재활용'),
    ('51-02', '폐합성고무', '소각'),
    ('51-03', '폐목재',     '재활용'),
    ('51-04', '폐지',       '재활용'),
    ('51-05', '폐금속류',   '재활용'),
    ('51-06', '폐유리',     '재활용'),
    ('51-07', '폐섬유',     '소각'),
    ('51-08', '유기성 오니', '매립·재활용')
ON DUPLICATE KEY UPDATE name = VALUES(name), treatment_method = VALUES(treatment_method);

-- 2. 사업장: 배출 · 운반 · 처리 각 2곳 (source = SYNTH, 좌표는 자치구 중심 근사)
INSERT INTO company (name, role, biz_no, address, lat, lng, district, source) VALUES
    ('한빛제조',       'EMITTER',     'SYNTH-E-0001', '서울특별시 강남구 테헤란로 1',   37.5172, 127.0473, '강남구', 'SYNTH'),
    ('서초정밀',       'EMITTER',     'SYNTH-E-0002', '서울특별시 서초구 서초대로 2',   37.4837, 127.0324, '서초구', 'SYNTH'),
    ('그린운수',       'TRANSPORTER', 'SYNTH-T-0001', '서울특별시 송파구 올림픽로 3',   37.5145, 127.1059, '송파구', 'SYNTH'),
    ('한강물류',       'TRANSPORTER', 'SYNTH-T-0002', '서울특별시 마포구 월드컵로 4',   37.5663, 126.9019, '마포구', 'SYNTH'),
    ('새솔자원',       'PROCESSOR',   'SYNTH-P-0001', '서울특별시 강서구 공항대로 5',   37.5509, 126.8495, '강서구', 'SYNTH'),
    ('푸른환경에너지', 'PROCESSOR',   'SYNTH-P-0002', '서울특별시 성동구 왕십리로 6',   37.5633, 127.0371, '성동구', 'SYNTH')
ON DUPLICATE KEY UPDATE name = VALUES(name), role = VALUES(role), address = VALUES(address),
                        lat = VALUES(lat), lng = VALUES(lng), district = VALUES(district), source = VALUES(source);

-- 3. 계정: 역할별 1개 (각 역할의 1번 회사 소속) + 관리자 1개(데모 관리자와 같은 계정, 회사 없음)
INSERT INTO `user` (email, password_hash, name, role, company_id, created_at, updated_at)
SELECT s.email, '$2a$10$Nk/a2Kfms5XKibDFuqQi3.EkxDhILTibfRH2dqbDa5SY/EpNz2SKa', s.name, s.role, c.company_id, NOW(), NOW()
FROM (
    SELECT 'emitter@recycle.com'     AS email, '배출담당' AS name, 'EMITTER_STAFF'     AS role, 'SYNTH-E-0001' AS biz_no, 1 AS seq
    UNION ALL SELECT 'transporter@recycle.com', '운반담당', 'TRANSPORTER_STAFF', 'SYNTH-T-0001', 2
    UNION ALL SELECT 'processor@recycle.com',   '처리담당', 'PROCESSOR_STAFF',   'SYNTH-P-0001', 3
    UNION ALL SELECT 'admin@recycle.com',       '관리자',   'ADMIN',             NULL,           4
) s
LEFT JOIN company c ON c.biz_no = s.biz_no
ORDER BY s.seq
ON DUPLICATE KEY UPDATE email = `user`.email;
