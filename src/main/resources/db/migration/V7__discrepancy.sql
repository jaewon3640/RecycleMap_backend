-- ============================================================
--  V7 계근 대사 · SPC 관리도 · 클레임 (W6 P4) + 시민용 게시판 · 피드백 테이블 제거
--
--  근거: docs/w6-api-contract.md §1, §4b, implementation-plan.md §7
--  - 이 파일은 board · feedback 데이터를 되돌릴 수 없게 지운다. 운영(main)에 반영하기 전에 반드시 mysqldump 백업.
--  - DROP 은 맨 뒤에 둔다: MySQL 은 DDL 을 되돌리지 못하므로, 앞의 CREATE 가 실패하면 옛 데이터는 아직 남아 있어야 한다.
--  - 모듈 경계: 다른 모듈의 행은 FK 컬럼(id)으로만 가리킨다. generator_id = 배출 회사(company).
--  - 이 파일은 적용 뒤 절대 수정하지 말 것 — 변경은 V8__... 로 추가한다.
-- ============================================================

-- 대사 실행: 실행마다 1행 (재실행 기록이 남는다).
--   running_period: RUNNING 일 때만 값이 있는 계산 컬럼. UNIQUE 라서 같은 달의 RUNNING 은 하나뿐이다 (409 DISCREPANCY_RUNNING).
CREATE TABLE `discrepancy_run` (
  `run_id` bigint NOT NULL AUTO_INCREMENT,
  `period` char(7) NOT NULL,
  `status` enum('COMPLETED','FAILED','RUNNING') NOT NULL,
  `tolerance` decimal(5,4) NOT NULL,
  `baseline_n` int NOT NULL,
  `manifest_count` int NOT NULL,
  `discrepancy_count` int NOT NULL,
  `started_at` datetime(6) NOT NULL,
  `finished_at` datetime(6) DEFAULT NULL,
  `running_period` char(7) GENERATED ALWAYS AS (IF(`status` = 'RUNNING', `period`, NULL)) STORED,
  PRIMARY KEY (`run_id`),
  UNIQUE KEY `uk_run_running_period` (`running_period`),
  KEY `idx_run_period` (`period`, `run_id` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 불일치: 한 인계서가 여러 방식에 걸리면 방식마다 1행. 재실행은 새 행만 더하고 기존 행은 건드리지 않는다.
CREATE TABLE `weighing_discrepancy` (
  `discrepancy_id` bigint NOT NULL AUTO_INCREMENT,
  `manifest_id` bigint NOT NULL,
  `generator_id` bigint NOT NULL,
  `period` char(7) NOT NULL,
  `declared_kg` decimal(10,1) NOT NULL,
  `net_kg` decimal(10,1) NOT NULL,
  `error_rate` decimal(9,4) NOT NULL,
  `method` enum('FIXED','SPC_RULE1','SPC_RULE2') NOT NULL,
  `status` enum('CLAIMED','DISMISSED','OPEN','RESOLVED') NOT NULL,
  `detected_at` datetime(6) NOT NULL,
  `run_id` bigint NOT NULL,
  `dismiss_memo` varchar(500) DEFAULT NULL,
  `dismissed_by` bigint DEFAULT NULL,
  `dismissed_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`discrepancy_id`),
  UNIQUE KEY `uk_discrepancy_manifest_method` (`manifest_id`, `method`),
  KEY `idx_discrepancy_generator` (`generator_id`, `discrepancy_id` DESC),
  KEY `idx_discrepancy_period` (`period`, `generator_id`, `method`),
  CONSTRAINT `fk_discrepancy_manifest` FOREIGN KEY (`manifest_id`) REFERENCES `manifest` (`manifest_id`),
  CONSTRAINT `fk_discrepancy_generator` FOREIGN KEY (`generator_id`) REFERENCES `company` (`company_id`),
  CONSTRAINT `fk_discrepancy_run` FOREIGN KEY (`run_id`) REFERENCES `discrepancy_run` (`run_id`),
  CONSTRAINT `fk_discrepancy_dismissed_by` FOREIGN KEY (`dismissed_by`) REFERENCES `user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 배출자별 관리도 기준선: 대사 잡이 돌 때마다 전체 이력으로 다시 계산해 덮어쓴다.
CREATE TABLE `spc_baseline` (
  `generator_id` bigint NOT NULL,
  `baseline_n` int NOT NULL,
  `center_line` decimal(16,8) NOT NULL,
  `mr_bar` decimal(16,8) NOT NULL,
  `sigma` decimal(16,8) NOT NULL,
  `ucl` decimal(16,8) NOT NULL,
  `lcl` decimal(16,8) NOT NULL,
  `computed_at` datetime(6) NOT NULL,
  PRIMARY KEY (`generator_id`),
  CONSTRAINT `fk_baseline_generator` FOREIGN KEY (`generator_id`) REFERENCES `company` (`company_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 클레임 (구 Feedback). version = 낙관적 락(@Version): 동시에 결정하면 한쪽만 성공한다.
CREATE TABLE `claim` (
  `claim_id` bigint NOT NULL AUTO_INCREMENT,
  `discrepancy_id` bigint NOT NULL,
  `generator_id` bigint NOT NULL,
  `claimed_kg` decimal(12,3) NOT NULL,
  `reason` varchar(500) NOT NULL,
  `status` enum('ACCEPTED','OPEN','REJECTED') NOT NULL,
  `decided_by` bigint DEFAULT NULL,
  `decided_at` datetime(6) DEFAULT NULL,
  `decision_memo` varchar(500) DEFAULT NULL,
  `adjust_ledger_id` bigint DEFAULT NULL,
  `created_by` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `version` bigint NOT NULL,
  PRIMARY KEY (`claim_id`),
  UNIQUE KEY `uk_claim_adjust_ledger` (`adjust_ledger_id`),
  KEY `idx_claim_discrepancy` (`discrepancy_id`, `status`),
  KEY `idx_claim_generator` (`generator_id`, `claim_id` DESC),
  KEY `idx_claim_status` (`status`, `claim_id` DESC),
  CONSTRAINT `fk_claim_discrepancy` FOREIGN KEY (`discrepancy_id`) REFERENCES `weighing_discrepancy` (`discrepancy_id`),
  CONSTRAINT `fk_claim_generator` FOREIGN KEY (`generator_id`) REFERENCES `company` (`company_id`),
  CONSTRAINT `fk_claim_decided_by` FOREIGN KEY (`decided_by`) REFERENCES `user` (`user_id`),
  CONSTRAINT `fk_claim_created_by` FOREIGN KEY (`created_by`) REFERENCES `user` (`user_id`),
  CONSTRAINT `fk_claim_adjust_ledger` FOREIGN KEY (`adjust_ledger_id`) REFERENCES `settlement_ledger` (`ledger_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 시민용 게시판 · 피드백 제거. FK 가 있는 자식(답변)부터 지운다. IF EXISTS: 중간에 실패해도 다시 돌릴 수 있다.
DROP TABLE IF EXISTS `board_reply`;
DROP TABLE IF EXISTS `board`;
DROP TABLE IF EXISTS `feedback_reply`;
DROP TABLE IF EXISTS `feedback`;
DROP TABLE IF EXISTS `feedback_reply_seq`;
DROP TABLE IF EXISTS `feedback_seq`;
