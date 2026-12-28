-- ============================================================
--  V4 시간창 (W4 2차-2, VRPTW)
--
--  근거: docs/w4-api-contract.md §4e · §4f, implementation-plan.md §5-2b
--  - 인계서: 수거 희망일(null = 날짜 무관) · 시간창 · 상차 시간 (null 이면 배출 회사 기본값)
--  - 사업장: 기본 시간창 · 상차 시간 (배출 회사용, 기본 09:00~18:00 · 15분)
--  - 차량: 근무 시간 (차고 출발 = shift_start, 처리시설 도착 ≤ shift_end)
--  - 정지점 · 배차: 시간표 저장 (도착 · 출발 · 대기, 처리시설 도착). 서비스 시작 = 기존 eta 컬럼 (계약: eta = serviceStart)
--  - 데이터는 여기 넣지 않는다 (시드 시간창은 classpath:db/demo/R__zzzz_dispatch_seed.sql, 로컬·테스트 전용)
--  - 이 파일은 적용 뒤 절대 수정하지 말 것 — 변경은 V5__... 로 추가한다.
-- ============================================================

ALTER TABLE `manifest`
  ADD COLUMN `pickup_date` date NULL,
  ADD COLUMN `window_open` time NULL,
  ADD COLUMN `window_close` time NULL,
  ADD COLUMN `service_minutes` int NULL,
  ADD CONSTRAINT `ck_manifest_service_minutes` CHECK (`service_minutes` IS NULL OR `service_minutes` >= 1);

ALTER TABLE `company`
  ADD COLUMN `default_window_open` time NOT NULL DEFAULT '09:00:00',
  ADD COLUMN `default_window_close` time NOT NULL DEFAULT '18:00:00',
  ADD COLUMN `default_service_minutes` int NOT NULL DEFAULT 15,
  ADD CONSTRAINT `ck_company_default_window` CHECK (`default_window_open` < `default_window_close`),
  ADD CONSTRAINT `ck_company_default_service` CHECK (`default_service_minutes` >= 1);

ALTER TABLE `vehicle`
  ADD COLUMN `shift_start` time NOT NULL DEFAULT '09:00:00',
  ADD COLUMN `shift_end` time NOT NULL DEFAULT '18:00:00',
  ADD CONSTRAINT `ck_vehicle_shift` CHECK (`shift_start` < `shift_end`);

-- 기존 정지점은 1차 eta 로 채운다 (대기 0, 상차 시간 없음 = 도착 = 출발 = eta)
ALTER TABLE `route_stop`
  ADD COLUMN `arrival` datetime(6) NULL,
  ADD COLUMN `departure` datetime(6) NULL,
  ADD COLUMN `wait_minutes` int NOT NULL DEFAULT 0;
UPDATE `route_stop` SET `arrival` = `eta`, `departure` = `eta` WHERE `arrival` IS NULL;
ALTER TABLE `route_stop`
  MODIFY COLUMN `arrival` datetime(6) NOT NULL,
  MODIFY COLUMN `departure` datetime(6) NOT NULL;

-- 처리시설 도착 (정지점이 없으면 null)
ALTER TABLE `dispatch`
  ADD COLUMN `processor_arrival` datetime(6) NULL;
