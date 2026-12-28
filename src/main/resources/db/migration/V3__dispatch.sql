-- ============================================================
--  V3 배차 스키마 (W4 P2 1차): 차량 · 배차 · 정지점
--
--  근거: docs/w4-api-contract.md, implementation-plan.md §5-1
--  - distance_matrix 는 만들지 않는다 (D2 OSRM 행렬 적재 때 추가). 지금 거리는 하버사인 × 1.3 근사.
--  - 모듈 경계: 다른 모듈의 행(company, manifest)은 FK 컬럼(id)으로만 가리킨다. JPA 연관관계는 만들지 않는다.
--  - 데이터(차량 · 데모 인계서)는 여기 넣지 않는다 → classpath:db/demo/R__zzzz_dispatch_seed.sql (로컬·테스트 전용)
--  - 이 파일은 적용 뒤 절대 수정하지 말 것 — 변경은 V4__... 로 추가한다.
-- ============================================================

-- 차량: 운반 회사 소속. plate 는 MQTT 계근 매칭(W4 2차)에 쓰므로 UNIQUE. 차고 = 출발지.
CREATE TABLE `vehicle` (
  `vehicle_id` bigint NOT NULL AUTO_INCREMENT,
  `transporter_id` bigint NOT NULL,
  `plate` varchar(20) NOT NULL,
  `capacity_kg` decimal(10,1) NOT NULL,
  `depot_lat` double NOT NULL,
  `depot_lng` double NOT NULL,
  PRIMARY KEY (`vehicle_id`),
  UNIQUE KEY `uk_vehicle_plate` (`plate`),
  KEY `idx_vehicle_transporter` (`transporter_id`),
  CONSTRAINT `fk_vehicle_transporter` FOREIGN KEY (`transporter_id`) REFERENCES `company` (`company_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 배차: 차량 하나의 하루 운행 (한 차량은 하루에 dispatch 1개 → UNIQUE(vehicle_id, dispatch_date)).
--   processor_id = 마지막 하차지(단일 처리시설 가정). total_meters = 차고 → 정지점들 → 처리시설 (차고 복귀 제외).
--   version = 낙관적 락(@Version). 상태는 PLANNED 만 수정 · 재계획할 수 있다.
CREATE TABLE `dispatch` (
  `dispatch_id` bigint NOT NULL AUTO_INCREMENT,
  `vehicle_id` bigint NOT NULL,
  `dispatch_date` date NOT NULL,
  `processor_id` bigint NOT NULL,
  `status` enum('CONFIRMED','DONE','PLANNED') NOT NULL,
  `assigned_kg` decimal(10,1) NOT NULL,
  `total_meters` bigint NOT NULL,
  `version` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`dispatch_id`),
  UNIQUE KEY `uk_dispatch_vehicle_date` (`vehicle_id`, `dispatch_date`),
  KEY `idx_dispatch_date` (`dispatch_date`, `vehicle_id`),
  KEY `idx_dispatch_processor` (`processor_id`),
  CONSTRAINT `fk_dispatch_vehicle` FOREIGN KEY (`vehicle_id`) REFERENCES `vehicle` (`vehicle_id`),
  CONSTRAINT `fk_dispatch_processor` FOREIGN KEY (`processor_id`) REFERENCES `company` (`company_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 정지점: 배차의 수거 지점 순서. 인계서는 어느 배차든 한 번만 들어간다 → UNIQUE(manifest_id) (409 ALREADY_DISPATCHED 의 안전망).
--   seq 는 재배열 중에 잠깐 겹칠 수 있어 UNIQUE 를 걸지 않는다 (순서는 서비스가 1..n 으로 다시 매긴다).
CREATE TABLE `route_stop` (
  `route_stop_id` bigint NOT NULL AUTO_INCREMENT,
  `dispatch_id` bigint NOT NULL,
  `seq` int NOT NULL,
  `manifest_id` bigint NOT NULL,
  `eta` datetime(6) NOT NULL,
  PRIMARY KEY (`route_stop_id`),
  UNIQUE KEY `uk_route_stop_manifest` (`manifest_id`),
  KEY `idx_route_stop_dispatch` (`dispatch_id`, `seq`),
  CONSTRAINT `fk_route_stop_dispatch` FOREIGN KEY (`dispatch_id`) REFERENCES `dispatch` (`dispatch_id`),
  CONSTRAINT `fk_route_stop_manifest` FOREIGN KEY (`manifest_id`) REFERENCES `manifest` (`manifest_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
