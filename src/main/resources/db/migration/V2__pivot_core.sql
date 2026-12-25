-- ============================================================
--  V2 피벗 핵심 스키마 (W3 P1): 사업장 · 역할 · 폐기물 종류 · 전자인계서 · 이력 · 계근 · 계근기
--
--  근거: docs/w3-api-contract.md, implementation-plan.md §4-1
--  - 기존 테이블 이름은 그대로 둔다. user 에는 company_id 와 새 역할 값만 더한다.
--  - 모듈 경계: 다른 모듈의 행은 FK 컬럼(id)으로만 가리킨다. JPA 연관관계는 만들지 않는다.
--  - 데이터(회사·계정·폐기물 종류)는 여기 넣지 않는다 → classpath:db/demo/R__zzz_pivot_seed.sql (로컬·테스트 전용)
--  - 이 파일은 적용 뒤 절대 수정하지 말 것 — 변경은 V3__... 로 추가한다.
-- ============================================================

-- 사업장 (배출 · 운반 · 처리). source=SYNTH 는 합성 데이터, PUBLIC 은 공공데이터(D1)
CREATE TABLE `company` (
  `company_id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(100) NOT NULL,
  `role` enum('EMITTER','PROCESSOR','TRANSPORTER') NOT NULL,
  `biz_no` varchar(20) DEFAULT NULL,
  `address` varchar(255) DEFAULT NULL,
  `lat` double DEFAULT NULL,
  `lng` double DEFAULT NULL,
  `district` varchar(50) DEFAULT NULL,
  `source` enum('PUBLIC','SYNTH') NOT NULL,
  PRIMARY KEY (`company_id`),
  UNIQUE KEY `uk_company_biz_no` (`biz_no`),
  KEY `idx_company_role` (`role`, `name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 사용자: 소속 사업장 + 피벗 역할. 기존 USER(시민) · ADMIN 값은 그대로 유지한다.
ALTER TABLE `user`
  MODIFY `role` enum('ADMIN','EMITTER_STAFF','PROCESSOR_STAFF','TRANSPORTER_STAFF','USER') NOT NULL,
  ADD COLUMN `company_id` bigint DEFAULT NULL,
  ADD KEY `idx_user_company` (`company_id`),
  ADD CONSTRAINT `fk_user_company` FOREIGN KEY (`company_id`) REFERENCES `company` (`company_id`);

-- 폐기물 종류 마스터 (구 trash_detail 의 사업장폐기물 버전)
CREATE TABLE `waste_type` (
  `waste_type_id` bigint NOT NULL AUTO_INCREMENT,
  `code` varchar(20) NOT NULL,
  `name` varchar(100) NOT NULL,
  `treatment_method` varchar(100) DEFAULT NULL,
  PRIMARY KEY (`waste_type_id`),
  UNIQUE KEY `uk_waste_type_code` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 전자인계서. version = 낙관적 락(@Version). 상태는 Manifest.transitTo 만 바꾼다.
CREATE TABLE `manifest` (
  `manifest_id` bigint NOT NULL AUTO_INCREMENT,
  `emitter_id` bigint NOT NULL,
  `transporter_id` bigint DEFAULT NULL,
  `processor_id` bigint NOT NULL,
  `waste_type_id` bigint NOT NULL,
  `declared_kg` decimal(10,1) NOT NULL,
  `status` enum('ASSIGNED','CANCELLED','IN_TRANSIT','PROCESSED','RECEIVED','REJECTED','REQUESTED') NOT NULL,
  `memo` varchar(500) DEFAULT NULL,
  `version` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`manifest_id`),
  KEY `idx_manifest_emitter` (`emitter_id`, `manifest_id` DESC),
  KEY `idx_manifest_transporter` (`transporter_id`, `manifest_id` DESC),
  KEY `idx_manifest_processor` (`processor_id`, `manifest_id` DESC),
  KEY `idx_manifest_status` (`status`, `manifest_id` DESC),
  KEY `idx_manifest_waste_type` (`waste_type_id`),
  CONSTRAINT `fk_manifest_emitter` FOREIGN KEY (`emitter_id`) REFERENCES `company` (`company_id`),
  CONSTRAINT `fk_manifest_transporter` FOREIGN KEY (`transporter_id`) REFERENCES `company` (`company_id`),
  CONSTRAINT `fk_manifest_processor` FOREIGN KEY (`processor_id`) REFERENCES `company` (`company_id`),
  CONSTRAINT `fk_manifest_waste_type` FOREIGN KEY (`waste_type_id`) REFERENCES `waste_type` (`waste_type_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 인계서 이력: 추가만 한다 (UPDATE/DELETE 없음). 전이와 같은 트랜잭션에서 기록된다.
CREATE TABLE `manifest_history` (
  `history_id` bigint NOT NULL AUTO_INCREMENT,
  `manifest_id` bigint NOT NULL,
  `from_status` enum('ASSIGNED','CANCELLED','IN_TRANSIT','PROCESSED','RECEIVED','REJECTED','REQUESTED') DEFAULT NULL,
  `to_status` enum('ASSIGNED','CANCELLED','IN_TRANSIT','PROCESSED','RECEIVED','REJECTED','REQUESTED') NOT NULL,
  `actor_user_id` bigint NOT NULL,
  `at` datetime(6) NOT NULL,
  `memo` varchar(500) DEFAULT NULL,
  PRIMARY KEY (`history_id`),
  KEY `idx_history_manifest` (`manifest_id`, `history_id`),
  CONSTRAINT `fk_history_manifest` FOREIGN KEY (`manifest_id`) REFERENCES `manifest` (`manifest_id`),
  CONSTRAINT `fk_history_actor` FOREIGN KEY (`actor_user_id`) REFERENCES `user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 계근기 설비 (MQTT 연동은 2차). 지금은 테이블만 만든다.
CREATE TABLE `scale` (
  `scale_id` bigint NOT NULL AUTO_INCREMENT,
  `processor_id` bigint NOT NULL,
  `name` varchar(100) NOT NULL,
  `status` enum('ACTIVE','INACTIVE') NOT NULL,
  PRIMARY KEY (`scale_id`),
  KEY `idx_scale_processor` (`processor_id`),
  CONSTRAINT `fk_scale_processor` FOREIGN KEY (`processor_id`) REFERENCES `company` (`company_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 계근: 인계서당 1건(manifest_id UNIQUE). MQTT 메시지 중복은 message_id UNIQUE 로 막는다(수기는 NULL).
CREATE TABLE `weighing` (
  `weighing_id` bigint NOT NULL AUTO_INCREMENT,
  `manifest_id` bigint NOT NULL,
  `gross_kg` decimal(10,1) NOT NULL,
  `tare_kg` decimal(10,1) NOT NULL,
  `net_kg` decimal(10,1) NOT NULL,
  `weighed_at` datetime(6) NOT NULL,
  `processor_id` bigint NOT NULL,
  `scale_id` bigint DEFAULT NULL,
  `message_id` varchar(64) DEFAULT NULL,
  `source` enum('MANUAL','MQTT') NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`weighing_id`),
  UNIQUE KEY `uk_weighing_manifest` (`manifest_id`),
  UNIQUE KEY `uk_weighing_message` (`message_id`),
  KEY `idx_weighing_processor` (`processor_id`),
  KEY `idx_weighing_scale` (`scale_id`),
  CONSTRAINT `fk_weighing_manifest` FOREIGN KEY (`manifest_id`) REFERENCES `manifest` (`manifest_id`),
  CONSTRAINT `fk_weighing_processor` FOREIGN KEY (`processor_id`) REFERENCES `company` (`company_id`),
  CONSTRAINT `fk_weighing_scale` FOREIGN KEY (`scale_id`) REFERENCES `scale` (`scale_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
