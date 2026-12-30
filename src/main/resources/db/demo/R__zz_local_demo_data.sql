-- ============================================================
--  로컬 전용 데모 데이터 (user). 게시판 · 피드백 데모는 V7 에서 테이블과 함께 없앴다
--
--  위치: classpath:db/demo — 기본(로컬) 프로파일의 spring.flyway.locations 에만 들어 있다.
--        prod · test 프로파일은 classpath:db/migration 만 읽으므로 이 파일은 운영/테스트 DB에 절대 들어가지 않는다.
--  순서: Flyway 는 repeatable 을 description 알파벳 순으로 실행한다.
--        "zz_local_demo_data" 는 "reference_data" 뒤에 오도록 붙인 이름이다(지역·배출정보가 먼저 있어야 함).
--  멱등: 삭제 없음. 행마다 자연키로 "이미 있으면 건너뜀".
--      user           : uk_users_email(email) — 이미 있는 계정은 건드리지 않는다(비밀번호 등 유지)
--
--  사용자 비밀번호는 모두 BCrypt 인코딩된 "1234".
--  아래 VALUES 본문은 예전 seed_data.sql 그대로이며, 숫자 user_id / region_id 는 seed 번호다.
-- ============================================================

-- 임시 스테이징 테이블 (세션 전용, 파일 끝에서 DROP)
CREATE TEMPORARY TABLE demo_region (
    seed_no  INT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    city     VARCHAR(50) NOT NULL,
    district VARCHAR(50),
    dong     VARCHAR(50)
);

CREATE TEMPORARY TABLE demo_user (
    seed_no       INT NOT NULL AUTO_INCREMENT PRIMARY KEY,   -- 예전 user_id 1~30
    email         VARCHAR(100) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    name          VARCHAR(50),
    role          VARCHAR(20)  NOT NULL,
    created_at    DATETIME(6)  NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    region_id     INT                                        -- seed 지역 번호
);

INSERT INTO demo_region (city, district, dong) VALUES
    ('수원시', '장안구', '정자동'),    -- 1
    ('수원시', '권선구', '권선동'),    -- 2
    ('수원시', '팔달구', '매향동'),    -- 3
    ('수원시', '영통구', '매탄동');    -- 4

-- ============================================================
-- 1. 사용자 (user) - 비밀번호 평문: 1234
-- ============================================================
INSERT INTO demo_user (email, password_hash, name, role, created_at, updated_at, region_id) VALUES
    ('admin@recycle.com',
     '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe',
     '관리자', 'ADMIN', NOW(), NOW(), 1),

    ('user1@test.com',
     '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe',
     '김환경', 'USER', NOW(), NOW(), 1),   -- 장안구

    ('user2@test.com',
     '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe',
     '이재활', 'USER', NOW(), NOW(), 2),   -- 권선구

    ('user3@test.com',
     '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe',
     '박초록', 'USER', NOW(), NOW(), 3),   -- 팔달구

    ('user4@test.com',
     '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe',
     '최분리', 'USER', NOW(), NOW(), 4);   -- 영통구

-- [N+1 시연용] 추가 사용자 25명 (seed 6 ~ 30), region 1~4 순환
INSERT INTO demo_user (email, password_hash, name, role, created_at, updated_at, region_id) VALUES
    ('t06@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민06', 'USER', NOW(), NOW(), 1),
    ('t07@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민07', 'USER', NOW(), NOW(), 2),
    ('t08@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민08', 'USER', NOW(), NOW(), 3),
    ('t09@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민09', 'USER', NOW(), NOW(), 4),
    ('t10@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민10', 'USER', NOW(), NOW(), 1),
    ('t11@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민11', 'USER', NOW(), NOW(), 2),
    ('t12@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민12', 'USER', NOW(), NOW(), 3),
    ('t13@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민13', 'USER', NOW(), NOW(), 4),
    ('t14@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민14', 'USER', NOW(), NOW(), 1),
    ('t15@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민15', 'USER', NOW(), NOW(), 2),
    ('t16@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민16', 'USER', NOW(), NOW(), 3),
    ('t17@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민17', 'USER', NOW(), NOW(), 4),
    ('t18@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민18', 'USER', NOW(), NOW(), 1),
    ('t19@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민19', 'USER', NOW(), NOW(), 2),
    ('t20@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민20', 'USER', NOW(), NOW(), 3),
    ('t21@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민21', 'USER', NOW(), NOW(), 4),
    ('t22@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민22', 'USER', NOW(), NOW(), 1),
    ('t23@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민23', 'USER', NOW(), NOW(), 2),
    ('t24@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민24', 'USER', NOW(), NOW(), 3),
    ('t25@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민25', 'USER', NOW(), NOW(), 4),
    ('t26@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민26', 'USER', NOW(), NOW(), 1),
    ('t27@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민27', 'USER', NOW(), NOW(), 2),
    ('t28@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민28', 'USER', NOW(), NOW(), 3),
    ('t29@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민29', 'USER', NOW(), NOW(), 4),
    ('t30@test.com', '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe', '시민30', 'USER', NOW(), NOW(), 1);

-- ============================================================
-- 2. 실제 테이블 반영 (자연키 기준, 이미 있으면 건너뜀)
-- ============================================================

-- user: 이메일이 이미 있으면 아무것도 바꾸지 않는다
INSERT INTO `user` (email, password_hash, name, role, created_at, updated_at, region_id)
SELECT d.email, d.password_hash, d.name, d.role, d.created_at, d.updated_at, r.region_id
FROM demo_user d
LEFT JOIN demo_region m ON m.seed_no = d.region_id
LEFT JOIN region r ON r.city = m.city AND r.district <=> m.district AND r.dong <=> m.dong
ORDER BY d.seed_no
ON DUPLICATE KEY UPDATE email = `user`.email;

-- 예전 데모 해시는 "1234" 와 맞지 않아 데모 계정이 로그인되지 않았다(2026-12-25 확인).
-- 이미 그 해시로 들어간 로컬·테스트 DB 의 계정만 "1234" 해시로 고친다. 다른 비밀번호로 바꾼 계정은 건드리지 않는다.
UPDATE `user`
SET password_hash = '$2a$10$SVbSvxMVmbSaQAidivaa6.hIeS7WzVewaHi1CpcSBkNz6Ie17viJe'
WHERE password_hash = '$2a$10$Nk/a2Kfms5XKibDFuqQi3.EkxDhILTibfRH2dqbDa5SY/EpNz2SKa';

DROP TEMPORARY TABLE demo_region;
DROP TEMPORARY TABLE demo_user;
