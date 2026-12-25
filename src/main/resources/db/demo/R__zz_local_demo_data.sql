-- ============================================================
--  로컬 전용 데모 데이터 (user · board · board_reply · feedback · feedback_reply)
--
--  위치: classpath:db/demo — 기본(로컬) 프로파일의 spring.flyway.locations 에만 들어 있다.
--        prod · test 프로파일은 classpath:db/migration 만 읽으므로 이 파일은 운영/테스트 DB에 절대 들어가지 않는다.
--  순서: Flyway 는 repeatable 을 description 알파벳 순으로 실행한다.
--        "zz_local_demo_data" 는 "reference_data" 뒤에 오도록 붙인 이름이다(지역·배출정보가 먼저 있어야 함).
--  멱등: 삭제 없음. 행마다 자연키로 "이미 있으면 건너뜀".
--      user           : uk_users_email(email) — 이미 있는 계정은 건드리지 않는다(비밀번호 등 유지)
--      board          : (작성자, 제목)이 같은 글이 없을 때만
--      board_reply    : (게시글, 내용)이 같은 댓글이 없을 때만
--      feedback       : (작성자, 내용)이 같은 피드백이 없을 때만. ID 는 MAX+1 부터 부여
--      feedback_reply : (피드백, 내용)이 같은 답변이 없을 때만. ID 는 MAX+1 부터 부여
--  마지막에 feedback_seq / feedback_reply_seq 를 MAX(id)+100 이상으로 올린다.
--  (예전 seed 는 ID 1~4 를 직접 넣고 시퀀스는 1 그대로라, 앱에서 피드백을 처음 만들면 PK 충돌이 났다.)
--
--  사용자 비밀번호는 모두 BCrypt 인코딩된 "1234".
--  아래 VALUES 본문은 예전 seed_data.sql 그대로이며, 숫자 user_id / region_id / board_id 는 seed 번호다.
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

CREATE TEMPORARY TABLE demo_board (
    seed_no    INT NOT NULL AUTO_INCREMENT PRIMARY KEY,      -- 예전 board_id 1~30
    title      VARCHAR(255),
    content    VARCHAR(255),
    status     VARCHAR(20),
    user_id    INT NOT NULL,                                 -- seed 사용자 번호
    created_at DATETIME(6) NOT NULL,
    update_at  DATETIME(6) NOT NULL
);

CREATE TEMPORARY TABLE demo_board_reply (
    reply_content VARCHAR(255),
    author_name   VARCHAR(255),
    created_at    DATETIME(6),
    update_at     DATETIME(6),
    board_id      INT NOT NULL                               -- seed 게시글 번호
);

CREATE TEMPORARY TABLE demo_feedback (
    feedback_id     INT NOT NULL PRIMARY KEY,                -- seed 피드백 번호
    feedback_type   VARCHAR(30),
    content         VARCHAR(1000) NOT NULL,
    created_at      DATETIME(6) NOT NULL,
    feedback_status VARCHAR(20),
    user_id         INT NOT NULL,                            -- seed 사용자 번호
    region_id       INT NOT NULL,                            -- seed 지역 번호
    category        VARCHAR(20) NOT NULL                     -- trash_detail 은 (지역, 카테고리)로 찾는다
);

CREATE TEMPORARY TABLE demo_feedback_reply (
    feedbackreply_id INT NOT NULL PRIMARY KEY,               -- seed 답변 번호
    reply_content    VARCHAR(255),
    author_name      VARCHAR(255),
    created_at       DATETIME(6),
    update_at        DATETIME(6),
    feedback_id      INT NOT NULL                            -- seed 피드백 번호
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
-- 2. 게시판 글 (board)
-- ============================================================
INSERT INTO demo_board (title, content, status, user_id, created_at, update_at) VALUES
    ('페트병 라벨이 잘 안 떨어질 때는 어떻게 하나요?',
     '수원 장안구에 사는데 페트병 라벨 제거가 어렵습니다. '
     '물에 불려도 안 떨어지는 강한 접착 라벨은 그냥 달린 채로 배출해도 되나요? '
     '아니면 일반쓰레기로 버려야 하나요?',
     'WAITING', 2, NOW(), NOW()),

    ('음식물 배출 봉투 색이 맞는지 확인하고 싶어요',
     '권선구에 이사 왔는데 음식물 쓰레기 봉투 색이 원래 노란색(황색)이 맞나요? '
     '동네마다 다르다고 들었는데 수원시는 어떤 봉투를 써야 하나요?',
     'WAITING', 3, NOW(), NOW()),

    ('스티로폼 테이프 일부 남아있어도 되나요?',
     '팔달구 거주자입니다. 택배 스티로폼에 테이프가 깊이 파고들어 완전히 제거가 어렵습니다. '
     '테이프가 조금 남은 상태로 스티로폼 배출해도 재활용이 되나요?',
     'WAITING', 4, NOW(), NOW()),

    ('영통구 재활용 수거 요일이 동마다 다른가요?',
     '영통구 매탄동에 사는데 옆 동네 친구는 저랑 수거 요일이 다르다고 하더라고요. '
     '동마다 수거 요일이 다른지, 그리고 정확한 제 동네 요일은 어디서 확인할 수 있나요?',
     'WAITING', 5, NOW(), NOW()),

    ('부탄가스 캔 배출 방법이 궁금합니다',
     '캠핑 다녀오고 나서 부탄가스 캔이 여러 개 남았는데, '
     '안에 가스가 조금 남은 것 같아요. 그냥 캔으로 배출하면 안 된다고 들었는데 '
     '정확한 처리 방법을 알려주세요.',
     'WAITING', 2, NOW(), NOW());

-- [N+1 시연용] 추가 게시글 25개 (작성자 seed 6 ~ 30, 전부 다른 유저)
--   created_at 을 분 단위로 어긋나게 → ORDER BY created_at DESC 명확
INSERT INTO demo_board (title, content, status, user_id, created_at, update_at) VALUES
    ('우유팩은 일반 종이류랑 같이 버려도 되나요?',          '내부 코팅 때문에 따로 모은다고 들었습니다. 헹궈서 말린 뒤 어디에 배출하나요?', 'WAITING', 6,  DATE_ADD(NOW(), INTERVAL -6 MINUTE),  NOW()),
    ('깨진 유리컵은 유리류로 배출하면 되나요?',             '깨진 유리는 위험해서 따로 처리한다고 하던데 신문지에 싸서 일반쓰레기인가요?',     'WAITING', 7,  DATE_ADD(NOW(), INTERVAL -7 MINUTE),  NOW()),
    ('치킨 먹고 난 기름 묻은 종이상자 처리법',              '기름과 양념이 밴 종이박스도 종이류로 배출 가능한가요?',                         'WAITING', 8,  DATE_ADD(NOW(), INTERVAL -8 MINUTE),  NOW()),
    ('아이스팩 안의 내용물은 어떻게 버리나요?',             '젤 형태 아이스팩을 통째로 버려도 되는지, 내용물을 따로 빼야 하는지 궁금합니다.', 'WAITING', 9,  DATE_ADD(NOW(), INTERVAL -9 MINUTE),  NOW()),
    ('형광등과 LED 전구 배출 차이가 있나요?',              '형광등은 전용 수거함에 넣으라고 하는데 LED도 동일한가요?',                      'WAITING', 10, DATE_ADD(NOW(), INTERVAL -10 MINUTE), NOW()),
    ('폐건전지는 어디에 버려야 하나요?',                    '다 쓴 건전지를 모아뒀는데 동 행정복지센터에 전용함이 있나요?',                  'WAITING', 11, DATE_ADD(NOW(), INTERVAL -11 MINUTE), NOW()),
    ('택배 비닐 완충재(뽁뽁이) 분리배출',                  '에어캡 완충재는 비닐류로 배출하면 되나요?',                                     'WAITING', 12, DATE_ADD(NOW(), INTERVAL -12 MINUTE), NOW()),
    ('스프레이 캔에 내용물이 남았어요',                     '살충제 스프레이가 절반 남았는데 구멍을 뚫고 버려야 하나요?',                     'WAITING', 13, DATE_ADD(NOW(), INTERVAL -13 MINUTE), NOW()),
    ('칫솔은 어떤 분류로 배출하나요?',                      '플라스틱 손잡이에 솔이 붙어 있는데 그냥 일반쓰레기인가요?',                      'WAITING', 14, DATE_ADD(NOW(), INTERVAL -14 MINUTE), NOW()),
    ('유리병 뚜껑(금속)은 따로 떼야 하나요?',              '잼병 금속 뚜껑은 캔류로, 병은 유리류로 분리해야 하나요?',                       'WAITING', 15, DATE_ADD(NOW(), INTERVAL -15 MINUTE), NOW()),
    ('라면 봉지 같은 비닐도 재활용 되나요?',               '과자/라면 봉지처럼 코팅된 비닐도 비닐류로 모으면 되는지 궁금합니다.',           'WAITING', 16, DATE_ADD(NOW(), INTERVAL -16 MINUTE), NOW()),
    ('영수증은 종이류인가요?',                              '감열지 영수증은 재활용이 안 된다고 들었는데 맞나요?',                           'WAITING', 17, DATE_ADD(NOW(), INTERVAL -17 MINUTE), NOW()),
    ('깨끗한 일회용 플라스틱 컵 배출',                      '카페 테이크아웃 컵을 헹궈서 플라스틱류로 배출해도 되나요?',                      'WAITING', 18, DATE_ADD(NOW(), INTERVAL -18 MINUTE), NOW()),
    ('헌 옷은 의류수거함만 이용하나요?',                    '못 입는 옷도 의류수거함에 넣어도 되는지, 종량제로 버려야 하는지 궁금합니다.',    'WAITING', 19, DATE_ADD(NOW(), INTERVAL -19 MINUTE), NOW()),
    ('우산 망가진 건 어떻게 버리나요?',                     '천과 금속살이 섞여 있는데 분해해서 버려야 하나요?',                              'WAITING', 20, DATE_ADD(NOW(), INTERVAL -20 MINUTE), NOW()),
    ('종이컵 안쪽 코팅도 재활용 가능한가요?',              '종이컵은 코팅이 있어 일반 종이랑 다르게 배출한다고 들었습니다.',                'WAITING', 21, DATE_ADD(NOW(), INTERVAL -21 MINUTE), NOW()),
    ('페트병 뚜껑과 링은 어떻게 하나요?',                   '뚜껑은 떼서 따로, 링은 그냥 두라고 하던데 정확한 방법이 궁금합니다.',           'WAITING', 22, DATE_ADD(NOW(), INTERVAL -22 MINUTE), NOW()),
    ('알약/약품 폐기는 어디서 하나요?',                     '유통기한 지난 약은 약국에 가져가야 한다고 들었는데 맞나요?',                     'WAITING', 23, DATE_ADD(NOW(), INTERVAL -23 MINUTE), NOW()),
    ('도자기 그릇 깨진 것 배출',                            '사기 그릇이 깨졌는데 유리류가 아니라 일반쓰레기인가요?',                         'WAITING', 24, DATE_ADD(NOW(), INTERVAL -24 MINUTE), NOW()),
    ('busy한 분리수거장, 명절엔 어떻게 되나요?',           '명절 연휴에도 재활용 수거를 하는지 일정이 궁금합니다.',                          'WAITING', 25, DATE_ADD(NOW(), INTERVAL -25 MINUTE), NOW()),
    ('대형 폐가전(냉장고) 무상 수거 신청',                 '냉장고를 버리려는데 무상 방문수거가 되는지, 신청은 어디서 하나요?',             'WAITING', 26, DATE_ADD(NOW(), INTERVAL -26 MINUTE), NOW()),
    ('나무 젓가락/이쑤시개는 어떤 분류?',                  '나무로 된 일회용품은 일반쓰레기인지 음식물인지 헷갈립니다.',                     'WAITING', 27, DATE_ADD(NOW(), INTERVAL -27 MINUTE), NOW()),
    ('계란 껍데기는 음식물인가요?',                         '계란 껍데기, 조개 껍데기는 음식물 쓰레기가 아니라고 들었습니다.',               'WAITING', 28, DATE_ADD(NOW(), INTERVAL -28 MINUTE), NOW()),
    ('스티로폼에 송장 스티커 붙어 있어요',                  '택배 스티로폼에 운송장이 붙어 있는데 떼고 배출해야 하나요?',                     'WAITING', 29, DATE_ADD(NOW(), INTERVAL -29 MINUTE), NOW()),
    ('플라스틱 장난감은 재활용 되나요?',                    '여러 재질이 섞인 장난감인데 플라스틱류로 배출 가능한가요?',                      'WAITING', 30, DATE_ADD(NOW(), INTERVAL -30 MINUTE), NOW());

-- ============================================================
-- 3. 게시판 댓글 (board_reply) — board_id = seed 게시글 번호
-- ============================================================
INSERT INTO demo_board_reply (reply_content, author_name, created_at, update_at, board_id) VALUES
    ('안녕하세요, 관리자입니다! 음식물 전용봉투는 수원시 공통으로 황색(노란색) 봉투를 사용합니다. '
     '가까운 슈퍼마켓·편의점·동 행정복지센터에서 구입 가능하며, '
     '칩 방식 수거함이 있는 곳은 전용 용기를 이용하셔도 됩니다.',
     '관리자', NOW(), NOW(), 2),

    ('안녕하세요! 수원시는 기본적으로 수거 요일이 동(洞)별로 다르게 운영됩니다. '
     '정확한 수거 요일은 영통구청 환경위생과(031-5191-8904)나 '
     '거주하시는 동 행정복지센터에 문의하시거나, '
     '수원시청 대표전화(1899-3300)로 확인하실 수 있습니다.',
     '관리자', NOW(), NOW(), 4),

    ('부탄가스 캔은 잔여가스가 있으면 매우 위험합니다! '
     '반드시 야외 환기되는 장소에서 캔을 거꾸로 들고 노즐을 끝까지 눌러 가스를 완전히 빼주세요. '
     '송곳·못으로 구멍을 뚫는 방식은 스파크로 인한 폭발 위험이 있어 금지(소방청 권고)이며, '
     '가스를 완전히 제거한 뒤 투명봉투에 담아 캔(STEEL) 수거일에 배출해 주세요!',
     '관리자', NOW(), NOW(), 5);

-- ============================================================
-- 4. 피드백 (feedback) — 배출정보는 (seed 지역, 카테고리)로 지정
--    (예전 seed 의 detail_id 1 / 9 / 23 / 29 = 장안 PLASTIC / 권선 PLASTIC / 팔달 WRAP / 영통 FOOD.
--     3번은 주석·내용상 STYROFOAM 이 의도였으므로 STYROFOAM 으로 바로잡음)
-- ============================================================
INSERT INTO demo_feedback (feedback_id, feedback_type, content, created_at, feedback_status, user_id, region_id, category) VALUES
    (1, 'CONTENT_ERROR',
     '페트병 라벨 제거가 어려운 경우에 대한 안내가 부족합니다. '
     '접착력이 강한 라벨(물에 불려도 안 떨어지는 경우)에 대한 구체적인 처리 방법 안내를 추가해 주세요.',
     NOW(), 'WAITING', 2, 1, 'PLASTIC'),     -- user1 → 장안구 PLASTIC

    (2, 'SCHEDULE_ERROR',
     '수원 권선구 재활용 수거 요일 정보가 실제와 다를 수 있습니다. '
     '동마다 요일이 다른데 대표 요일만 표시되어 있어 혼란스럽습니다. '
     '동별 상세 안내 또는 안내 문구 개선을 요청드립니다.',
     NOW(), 'WAITING', 3, 2, 'PLASTIC'),     -- user2 → 권선구 PLASTIC

    (3, 'MISSING_INFO',
     '스티로폼 중 색상이 있는 것(분홍색·녹색 등)은 재활용이 안 된다고 하는데, '
     '해당 내용이 배출 정보에 명시되어 있지 않습니다. 추가 안내 부탁드립니다.',
     NOW(), 'WAITING', 4, 3, 'STYROFOAM'),   -- user3 → 팔달구 STYROFOAM

    (4, 'CONTENT_ERROR',
     '영통구 음식물 쓰레기 RFID 방식 수거함 위치 안내가 없습니다. '
     '우리 동네에 전용 수거함이 어디 있는지 앱 내에서 확인할 수 있으면 좋겠습니다.',
     NOW(), 'WAITING', 5, 4, 'FOOD');        -- user4 → 영통구 FOOD

-- ============================================================
-- 5. 피드백 답변 (feedback_reply) — feedback_id = seed 피드백 번호
-- ============================================================
INSERT INTO demo_feedback_reply (feedbackreply_id, reply_content, author_name, created_at, update_at, feedback_id) VALUES
    (1,
     '소중한 의견 감사합니다. 수거 요일 안내 페이지에 "동별로 요일이 다를 수 있으며, '
     '정확한 수거 요일은 동 행정복지센터 또는 수원시청(1899-3300)에 문의 바랍니다" 문구를 추가하였습니다.',
     '관리자', NOW(), NOW(), 2),

    (2,
     '말씀해 주신 색상 스티로폼 관련 주의사항을 배출 정보에 추가하였습니다. '
     '분홍·녹색 등 색상이 있는 스티로폼은 재활용이 어려워 일반쓰레기로 배출하셔야 합니다. '
     '앞으로도 이런 오류를 발견하시면 적극적으로 알려주세요!',
     '관리자', NOW(), NOW(), 3);

-- ============================================================
-- 6. 실제 테이블 반영 (자연키 기준, 이미 있으면 건너뜀)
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

-- board: 같은 작성자의 같은 제목 글이 없을 때만
INSERT INTO board (title, content, status, user_id, created_at, update_at)
SELECT b.title, b.content, b.status, u.user_id, b.created_at, b.update_at
FROM demo_board b
JOIN demo_user du ON du.seed_no = b.user_id
JOIN `user` u ON u.email = du.email
WHERE NOT EXISTS (SELECT 1 FROM board x WHERE x.user_id = u.user_id AND x.title = b.title)
ORDER BY b.seed_no;

-- board_reply: 같은 글에 같은 내용 댓글이 없을 때만
INSERT INTO board_reply (reply_content, author_name, created_at, update_at, board_id)
SELECT r.reply_content, r.author_name, r.created_at, r.update_at, x.board_id
FROM demo_board_reply r
JOIN demo_board b ON b.seed_no = r.board_id
JOIN demo_user du ON du.seed_no = b.user_id
JOIN `user` u ON u.email = du.email
JOIN board x ON x.user_id = u.user_id AND x.title = b.title
WHERE NOT EXISTS (SELECT 1 FROM board_reply y WHERE y.board_id = x.board_id AND y.reply_content = r.reply_content);

-- 댓글이 달린 게시글 상태 = ANSWERED (BoardReply.setBoard 와 같은 규칙)
UPDATE board x
JOIN board_reply y ON y.board_id = x.board_id
SET x.status = 'ANSWERED'
WHERE x.status = 'WAITING';

-- feedback: 같은 작성자의 같은 내용이 없을 때만. ID 는 현재 MAX 다음부터
INSERT INTO feedback (feedback_id, feedback_type, content, created_at, feedback_status, user_id, detail_id)
SELECT base.max_id + ROW_NUMBER() OVER (ORDER BY f.feedback_id),
       f.feedback_type, f.content, f.created_at, f.feedback_status, u.user_id, t.detail_id
FROM demo_feedback f
CROSS JOIN (SELECT COALESCE(MAX(feedback_id), 0) AS max_id FROM feedback) AS base
JOIN demo_user du ON du.seed_no = f.user_id
JOIN `user` u ON u.email = du.email
JOIN demo_region m ON m.seed_no = f.region_id
JOIN region r ON r.city = m.city AND r.district <=> m.district AND r.dong <=> m.dong
JOIN trash_detail t ON t.region_id = r.region_id AND t.category = f.category
WHERE NOT EXISTS (SELECT 1 FROM feedback y WHERE y.user_id = u.user_id AND y.content = f.content);

-- feedback_reply: 같은 피드백에 같은 내용 답변이 없을 때만. ID 는 현재 MAX 다음부터
INSERT INTO feedback_reply (feedbackreply_id, reply_content, author_name, created_at, update_at, feedback_id)
SELECT base.max_id + ROW_NUMBER() OVER (ORDER BY r.feedbackreply_id),
       r.reply_content, r.author_name, r.created_at, r.update_at, y.feedback_id
FROM demo_feedback_reply r
CROSS JOIN (SELECT COALESCE(MAX(feedbackreply_id), 0) AS max_id FROM feedback_reply) AS base
JOIN demo_feedback f ON f.feedback_id = r.feedback_id
JOIN demo_user du ON du.seed_no = f.user_id
JOIN `user` u ON u.email = du.email
JOIN feedback y ON y.user_id = u.user_id AND y.content = f.content
WHERE NOT EXISTS (SELECT 1 FROM feedback_reply z WHERE z.feedback_id = y.feedback_id AND z.reply_content = r.reply_content);

-- 답변 달린 피드백 상태 = ANSWERED (FeedbackReply.setFeedback 과 같은 규칙)
UPDATE feedback y
JOIN feedback_reply z ON z.feedback_id = y.feedback_id
SET y.feedback_status = 'ANSWERED'
WHERE y.feedback_status = 'WAITING';

-- Hibernate pooled optimizer(allocationSize 50)는 next_val 을 읽어 (next_val-49 ~ next_val) 구간을 쓴다.
-- 직접 넣은 ID 와 겹치지 않게 next_val 을 MAX(id)+100 이상으로 올린다(이미 크면 그대로).
UPDATE feedback_seq
SET next_val = GREATEST(COALESCE(next_val, 1), (SELECT COALESCE(MAX(feedback_id), 0) + 100 FROM feedback));
UPDATE feedback_reply_seq
SET next_val = GREATEST(COALESCE(next_val, 1), (SELECT COALESCE(MAX(feedbackreply_id), 0) + 100 FROM feedback_reply));

DROP TEMPORARY TABLE demo_region;
DROP TEMPORARY TABLE demo_user;
DROP TEMPORARY TABLE demo_board;
DROP TEMPORARY TABLE demo_board_reply;
DROP TEMPORARY TABLE demo_feedback;
DROP TEMPORARY TABLE demo_feedback_reply;
