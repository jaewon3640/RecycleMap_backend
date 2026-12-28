-- ============================================================
--  V6 MQTT 계근 연동 (W3 2차): 메시지 중복 방지 · 수신 기록 · 보류 큐 · 비율 배분 · 이력 구분
--
--  근거: docs/mqtt-api-contract.md §2, §5b ~ §5d
--  - message_id 는 utf8mb4_0900_bin: 대소문자 · 뒤 공백까지 다르면 다른 메시지다.
--    기본 콜레이션(ai_ci)이면 'a1' 과 'A1' 을 중복으로 보고 계근 하나를 잃는다.
--  - reading_log · pending_reading 의 processor_id · scale_id 에는 FK 를 걸지 않는다: 토픽에 없는 회사 · 계근기 번호가 와도 기록은 남겨야 한다.
--  - 계근기 시드는 여기 넣지 않는다 → classpath:db/demo/R__zzzzzz_scale_seed.sql (로컬·테스트 전용)
--  - 이 파일은 적용 뒤 절대 수정하지 말 것 — 변경은 V7__... 로 추가한다.
-- ============================================================

-- 계근기가 남기는 이력의 actor. password_hash 가 BCrypt 형식이 아니라서 어떤 비밀번호로도 로그인되지 않는다.
INSERT INTO `user` (email, password_hash, name, role, company_id, created_at, updated_at)
VALUES ('system-scale', '!login-disabled', 'system-scale', 'USER', NULL, NOW(), NOW());

-- 이력 구분: WARNING(늦게 온 계근)은 from_status = to_status. 기존 행은 모두 전이다.
ALTER TABLE `manifest_history`
  ADD COLUMN `kind` enum('TRANSITION','WARNING') NOT NULL DEFAULT 'TRANSITION';

-- 비율 배분: 메시지 하나가 여러 인계서의 계근이 될 수 있어 UNIQUE 를 (message_id, manifest_id) 로 바꾼다. manifest_id UNIQUE 는 그대로.
--   gross · tare 는 트럭 값, net_kg 는 이 인계서 몫, truck_net_kg 는 나누기 전 전체 (SINGLE 이면 net_kg 와 같다).
ALTER TABLE `weighing`
  DROP INDEX `uk_weighing_message`,
  MODIFY `message_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin DEFAULT NULL,
  ADD COLUMN `allocation` enum('PROPORTIONAL','SINGLE') NOT NULL DEFAULT 'SINGLE',
  ADD COLUMN `truck_net_kg` decimal(10,1) DEFAULT NULL,
  ADD UNIQUE KEY `uk_weighing_message_manifest` (`message_id`, `manifest_id`);

UPDATE `weighing` SET `truck_net_kg` = `net_kg`;

-- 받은 메시지 번호. 처리하기 전에 먼저 INSERT 한다: 키 충돌 = 중복 (§5c-2).
--   first_result 는 같은 트랜잭션에서 결과가 정해지면 채운다.
CREATE TABLE `mqtt_message` (
  `message_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
  `first_result` enum('LATE_IGNORED','MATCHED','PENDING') DEFAULT NULL,
  `received_at` datetime(6) NOT NULL,
  PRIMARY KEY (`message_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 보류 큐
CREATE TABLE `pending_reading` (
  `pending_id` bigint NOT NULL AUTO_INCREMENT,
  `message_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
  `processor_id` bigint NOT NULL,
  `scale_id` bigint DEFAULT NULL,
  `plate` varchar(20) DEFAULT NULL,
  `gross_kg` decimal(10,1) DEFAULT NULL,
  `tare_kg` decimal(10,1) DEFAULT NULL,
  `measured_at` datetime(6) DEFAULT NULL,
  `reason` enum('INVALID_PAYLOAD','MULTIPLE_CANDIDATES','NO_CANDIDATE','UNKNOWN_SCALE') NOT NULL,
  `raw_payload` mediumtext NOT NULL,
  `status` enum('DISCARDED','PENDING','RESOLVED') NOT NULL,
  `memo` varchar(500) DEFAULT NULL,
  `resolved_by` bigint DEFAULT NULL,
  `resolved_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`pending_id`),
  UNIQUE KEY `uk_pending_message` (`message_id`),
  KEY `idx_pending_processor` (`processor_id`, `status`, `pending_id` DESC),
  CONSTRAINT `fk_pending_resolved_by` FOREIGN KEY (`resolved_by`) REFERENCES `user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 보류 건을 수동으로 매칭한 인계서 (여러 건 가능, §5d-1). seq = 요청 배열 순서
CREATE TABLE `pending_reading_resolution` (
  `pending_id` bigint NOT NULL,
  `manifest_id` bigint NOT NULL,
  `seq` int NOT NULL,
  PRIMARY KEY (`pending_id`, `manifest_id`),
  KEY `idx_resolution_manifest` (`manifest_id`),
  CONSTRAINT `fk_resolution_pending` FOREIGN KEY (`pending_id`) REFERENCES `pending_reading` (`pending_id`),
  CONSTRAINT `fk_resolution_manifest` FOREIGN KEY (`manifest_id`) REFERENCES `manifest` (`manifest_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 수신 기록: 받을 때마다 한 줄 (중복도). 그래서 message_id 는 UNIQUE 가 아니다 (§5b-1).
CREATE TABLE `reading_log` (
  `reading_log_id` bigint NOT NULL AUTO_INCREMENT,
  `message_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
  `processor_id` bigint NOT NULL,
  `scale_id` bigint DEFAULT NULL,
  `plate` varchar(20) DEFAULT NULL,
  `net_kg` decimal(10,1) DEFAULT NULL,
  `measured_at` datetime(6) DEFAULT NULL,
  `received_at` datetime(6) NOT NULL,
  `result` enum('DUPLICATE_IGNORED','LATE_IGNORED','MATCHED','PENDING') NOT NULL,
  `manifest_ids` json NOT NULL,
  `pending_id` bigint DEFAULT NULL,
  PRIMARY KEY (`reading_log_id`),
  KEY `idx_reading_log_processor` (`processor_id`, `reading_log_id` DESC),
  KEY `idx_reading_log_message` (`message_id`),
  KEY `idx_reading_log_pending` (`pending_id`),
  CONSTRAINT `fk_reading_log_pending` FOREIGN KEY (`pending_id`) REFERENCES `pending_reading` (`pending_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
