-- ============================================================
--  V5 정산 스키마 (W5 P5): 단가 · 월 정산 실행 · 원장 · 잔액 스냅샷 · 멱등 기록 + Spring Batch 메타 테이블
--
--  근거: docs/w5-api-contract.md §1, implementation-plan.md §6-1
--  - 원장(settlement_ledger)은 추가만 한다(append-only). 고치려면 ADJUST 행을 새로 쓴다.
--  - 잔액 부호(회사 기준): + = 플랫폼에 낼 돈, - = 플랫폼이 줄 돈. 금액은 원 단위 정수(bigint).
--  - 모듈 경계: 다른 모듈의 행(company, manifest, waste_type)은 FK 컬럼(id)으로만 가리킨다.
--  - 단가 데이터는 여기 넣지 않는다 → classpath:db/demo/R__zzzzz_settlement_seed.sql (로컬·테스트 전용)
--  - 이 파일은 적용 뒤 절대 수정하지 말 것 — 변경은 V6__... 로 추가한다.
-- ============================================================

-- 단가: (종류, 역할, 적용 시작일)마다 1건. 고치지 않고 새 valid_from 으로 추가한다.
CREATE TABLE `unit_price` (
  `unit_price_id` bigint NOT NULL AUTO_INCREMENT,
  `waste_type_id` bigint NOT NULL,
  `party_role` enum('EMITTER','PROCESSOR','TRANSPORTER') NOT NULL,
  `price_per_ton` bigint NOT NULL,
  `valid_from` date NOT NULL,
  PRIMARY KEY (`unit_price_id`),
  UNIQUE KEY `uk_unit_price` (`waste_type_id`, `party_role`, `valid_from`),
  CONSTRAINT `fk_unit_price_waste_type` FOREIGN KEY (`waste_type_id`) REFERENCES `waste_type` (`waste_type_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 월 정산 실행: 기간마다 1행. RUNNING 으로 바꾸는 데 성공한 요청만 잡을 돌린다 (409 SETTLEMENT_RUNNING).
CREATE TABLE `settlement_run` (
  `settlement_run_id` bigint NOT NULL AUTO_INCREMENT,
  `period` char(7) NOT NULL,
  `status` enum('DONE','FAILED','RUNNING') NOT NULL,
  `manifest_count` int NOT NULL,
  `started_at` datetime(6) NOT NULL,
  `finished_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`settlement_run_id`),
  UNIQUE KEY `uk_settlement_run_period` (`period`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 원장. uk_ledger_manifest: 같은 인계서 · 회사 · 종류는 한 번만 (잡 재실행 멱등의 최종 방어선, 인계서 없는 행은 NULL 이라 제한 없음).
--   idempotency_key = "<요청 키>#<항목 번호>" (지급 요청 하나가 여러 행을 쓰므로). 잡이 쓴 행은 NULL.
--   idx_ledger_company        : 회사별 원장 목록 (id 내림차순 커서)
--   idx_ledger_company_period : 회사별 합계 · 월별 추이 (커버링)
--   idx_ledger_period         : 월 요약 (커버링)
CREATE TABLE `settlement_ledger` (
  `ledger_id` bigint NOT NULL AUTO_INCREMENT,
  `company_id` bigint NOT NULL,
  `type` enum('ADJUST','CHARGE','PAYABLE','PAYMENT','RECEIPT') NOT NULL,
  `amount` bigint NOT NULL,
  `manifest_id` bigint DEFAULT NULL,
  `period` char(7) NOT NULL,
  `memo` varchar(500) DEFAULT NULL,
  `idempotency_key` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`ledger_id`),
  UNIQUE KEY `uk_ledger_manifest` (`manifest_id`, `company_id`, `type`),
  UNIQUE KEY `uk_ledger_idempotency` (`idempotency_key`),
  KEY `idx_ledger_company` (`company_id`, `ledger_id`),
  KEY `idx_ledger_company_period` (`company_id`, `period`, `amount`),
  KEY `idx_ledger_period` (`period`, `company_id`, `type`, `amount`),
  CONSTRAINT `fk_ledger_company` FOREIGN KEY (`company_id`) REFERENCES `company` (`company_id`),
  CONSTRAINT `fk_ledger_manifest` FOREIGN KEY (`manifest_id`) REFERENCES `manifest` (`manifest_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 잔액 스냅샷: 원장에 쓸 때 같은 트랜잭션에서 더한다. 이 행의 잠금이 회사별 원장 쓰기를 한 줄로 세운다.
CREATE TABLE `settlement_balance` (
  `company_id` bigint NOT NULL,
  `balance` bigint NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`company_id`),
  CONSTRAINT `fk_balance_company` FOREIGN KEY (`company_id`) REFERENCES `company` (`company_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 멱등 기록: 성공(2xx) 응답만 (계약 §2b-1). 키는 대소문자를 구분한다.
CREATE TABLE `idempotency_record` (
  `idempotency_key` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `request_hash` char(64) NOT NULL,
  `response_status` int NOT NULL,
  `response_body` text NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`idempotency_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ── Spring Batch 5.2 메타 테이블 (spring-batch-core 의 schema-mysql.sql 과 같은 구조) ──
CREATE TABLE BATCH_JOB_INSTANCE (
  JOB_INSTANCE_ID BIGINT NOT NULL PRIMARY KEY,
  VERSION BIGINT,
  JOB_NAME VARCHAR(100) NOT NULL,
  JOB_KEY VARCHAR(32) NOT NULL,
  CONSTRAINT JOB_INST_UN UNIQUE (JOB_NAME, JOB_KEY)
) ENGINE=InnoDB;

CREATE TABLE BATCH_JOB_EXECUTION (
  JOB_EXECUTION_ID BIGINT NOT NULL PRIMARY KEY,
  VERSION BIGINT,
  JOB_INSTANCE_ID BIGINT NOT NULL,
  CREATE_TIME DATETIME(6) NOT NULL,
  START_TIME DATETIME(6) DEFAULT NULL,
  END_TIME DATETIME(6) DEFAULT NULL,
  STATUS VARCHAR(10),
  EXIT_CODE VARCHAR(2500),
  EXIT_MESSAGE VARCHAR(2500),
  LAST_UPDATED DATETIME(6),
  CONSTRAINT JOB_INST_EXEC_FK FOREIGN KEY (JOB_INSTANCE_ID) REFERENCES BATCH_JOB_INSTANCE (JOB_INSTANCE_ID)
) ENGINE=InnoDB;

CREATE TABLE BATCH_JOB_EXECUTION_PARAMS (
  JOB_EXECUTION_ID BIGINT NOT NULL,
  PARAMETER_NAME VARCHAR(100) NOT NULL,
  PARAMETER_TYPE VARCHAR(100) NOT NULL,
  PARAMETER_VALUE VARCHAR(2500),
  IDENTIFYING CHAR(1) NOT NULL,
  CONSTRAINT JOB_EXEC_PARAMS_FK FOREIGN KEY (JOB_EXECUTION_ID) REFERENCES BATCH_JOB_EXECUTION (JOB_EXECUTION_ID)
) ENGINE=InnoDB;

CREATE TABLE BATCH_STEP_EXECUTION (
  STEP_EXECUTION_ID BIGINT NOT NULL PRIMARY KEY,
  VERSION BIGINT NOT NULL,
  STEP_NAME VARCHAR(100) NOT NULL,
  JOB_EXECUTION_ID BIGINT NOT NULL,
  CREATE_TIME DATETIME(6) NOT NULL,
  START_TIME DATETIME(6) DEFAULT NULL,
  END_TIME DATETIME(6) DEFAULT NULL,
  STATUS VARCHAR(10),
  COMMIT_COUNT BIGINT,
  READ_COUNT BIGINT,
  FILTER_COUNT BIGINT,
  WRITE_COUNT BIGINT,
  READ_SKIP_COUNT BIGINT,
  WRITE_SKIP_COUNT BIGINT,
  PROCESS_SKIP_COUNT BIGINT,
  ROLLBACK_COUNT BIGINT,
  EXIT_CODE VARCHAR(2500),
  EXIT_MESSAGE VARCHAR(2500),
  LAST_UPDATED DATETIME(6),
  CONSTRAINT JOB_EXEC_STEP_FK FOREIGN KEY (JOB_EXECUTION_ID) REFERENCES BATCH_JOB_EXECUTION (JOB_EXECUTION_ID)
) ENGINE=InnoDB;

CREATE TABLE BATCH_STEP_EXECUTION_CONTEXT (
  STEP_EXECUTION_ID BIGINT NOT NULL PRIMARY KEY,
  SHORT_CONTEXT VARCHAR(2500) NOT NULL,
  SERIALIZED_CONTEXT TEXT,
  CONSTRAINT STEP_EXEC_CTX_FK FOREIGN KEY (STEP_EXECUTION_ID) REFERENCES BATCH_STEP_EXECUTION (STEP_EXECUTION_ID)
) ENGINE=InnoDB;

CREATE TABLE BATCH_JOB_EXECUTION_CONTEXT (
  JOB_EXECUTION_ID BIGINT NOT NULL PRIMARY KEY,
  SHORT_CONTEXT VARCHAR(2500) NOT NULL,
  SERIALIZED_CONTEXT TEXT,
  CONSTRAINT JOB_EXEC_CTX_FK FOREIGN KEY (JOB_EXECUTION_ID) REFERENCES BATCH_JOB_EXECUTION (JOB_EXECUTION_ID)
) ENGINE=InnoDB;

CREATE TABLE BATCH_STEP_EXECUTION_SEQ (
  ID BIGINT NOT NULL,
  UNIQUE_KEY CHAR(1) NOT NULL,
  CONSTRAINT UNIQUE_KEY_UN UNIQUE (UNIQUE_KEY)
) ENGINE=InnoDB;
INSERT INTO BATCH_STEP_EXECUTION_SEQ (ID, UNIQUE_KEY) VALUES (0, '0');

CREATE TABLE BATCH_JOB_EXECUTION_SEQ (
  ID BIGINT NOT NULL,
  UNIQUE_KEY CHAR(1) NOT NULL,
  CONSTRAINT UNIQUE_KEY_UN UNIQUE (UNIQUE_KEY)
) ENGINE=InnoDB;
INSERT INTO BATCH_JOB_EXECUTION_SEQ (ID, UNIQUE_KEY) VALUES (0, '0');

CREATE TABLE BATCH_JOB_SEQ (
  ID BIGINT NOT NULL,
  UNIQUE_KEY CHAR(1) NOT NULL,
  CONSTRAINT UNIQUE_KEY_UN UNIQUE (UNIQUE_KEY)
) ENGINE=InnoDB;
INSERT INTO BATCH_JOB_SEQ (ID, UNIQUE_KEY) VALUES (0, '0');
