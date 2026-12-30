-- ============================================================
--  V8 위치추적 · 관제 (W7 P3): 위치 이력(일 단위 파티션) · 경로 요약 · outbox
--
--  근거: docs/w7-api-contract.md §1, §3, §3b
--  - 이 파일은 적용 뒤 절대 수정하지 말 것 — 변경은 V9__... 로 추가한다.
-- ============================================================

-- 위치 이력. recorded_at 은 서울 시각. 같은 (차량, 시각)은 한 행 → 소비자가 INSERT IGNORE 로 중복을 버린다.
--   파티션 표는 UNIQUE 키(PK 포함)에 파티션 컬럼이 들어가야 하고 FK 를 걸 수 없다 → vehicle_id · dispatch_id 는 값만 둔다.
--   날짜는 적용하는 날마다 달라 여기서는 시작 파티션만 만든다. 하루짜리 파티션은 앱이 만든다 (LocationPartitions).
--   MAXVALUE 파티션은 두지 않는다: 있으면 뒤에 새 날짜를 ADD PARTITION 할 수 없다.
CREATE TABLE `vehicle_location` (
  `vehicle_id` bigint NOT NULL,
  `recorded_at` datetime(3) NOT NULL,
  `lat` double NOT NULL,
  `lng` double NOT NULL,
  `speed_kmh` double DEFAULT NULL,
  `heading` double DEFAULT NULL,
  `dispatch_id` bigint DEFAULT NULL,
  `received_at` datetime(3) NOT NULL,
  PRIMARY KEY (`vehicle_id`, `recorded_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
PARTITION BY RANGE (TO_DAYS(`recorded_at`)) (
  PARTITION `p_start` VALUES LESS THAN (TO_DAYS('2026-12-30'))
);

-- 하루 경로 요약: 보존 기간이 지난 날의 파티션을 지우기 전에 남긴다.
--   simplified_path = 30초마다 1점, [[epochMillis, lat, lng, speedKmh], ...] (필드 이름을 점마다 반복하지 않는다)
CREATE TABLE `route_summary` (
  `vehicle_id` bigint NOT NULL,
  `date` date NOT NULL,
  `point_count` int NOT NULL,
  `distance_km` decimal(9,3) NOT NULL,
  `first_at` datetime(3) NOT NULL,
  `last_at` datetime(3) NOT NULL,
  `max_speed_kmh` double DEFAULT NULL,
  `simplified_path` json NOT NULL,
  PRIMARY KEY (`vehicle_id`, `date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 커밋된 변경만 밖으로 알리기 위한 발행 대기열. 업무 변경과 같은 트랜잭션에서 INSERT 하고, 릴레이가 발행한 뒤 published_at 을 적는다.
CREATE TABLE `outbox` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `aggregate_type` varchar(50) NOT NULL,
  `aggregate_id` bigint NOT NULL,
  `event_type` varchar(50) NOT NULL,
  `payload` json NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `published_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_outbox_unpublished` (`published_at`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
