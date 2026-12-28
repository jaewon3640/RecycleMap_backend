-- ============================================================
--  정산(W5) 단가 시드 — 로컬·테스트 전용 (docs/w5-api-contract.md §1)
--
--  위치: classpath:db/demo — prod 프로파일은 classpath:db/migration 만 읽으므로 운영 DB 에는 들어가지 않는다 (SettlementSeedTest 가 확인).
--  순서: description 알파벳 순이라 "zzz_pivot_seed"(폐기물 종류) 뒤에 돈다.
--  멱등: uk_unit_price(종류, 역할, valid_from) — 이 파일 값으로 맞춘다. API 로 추가한 다른 valid_from 단가는 건드리지 않는다.
--  값은 합성 가정값(원/톤)이다. 배출 단가 > 운반 + 처리 단가 (차이 = 플랫폼 마진).
-- ============================================================
INSERT INTO unit_price (waste_type_id, party_role, price_per_ton, valid_from)
SELECT w.waste_type_id, r.party_role,
       CASE r.party_role WHEN 'EMITTER' THEN s.emitter WHEN 'TRANSPORTER' THEN s.transporter ELSE s.processor END,
       '2026-01-01'
FROM (
    SELECT '51-01' AS code, 180000 AS emitter, 50000 AS transporter, 100000 AS processor
    UNION ALL SELECT '51-02', 210000, 55000, 120000
    UNION ALL SELECT '51-03',  90000, 35000,  40000
    UNION ALL SELECT '51-04',  60000, 30000,  20000
    UNION ALL SELECT '51-05',  70000, 35000,  25000
    UNION ALL SELECT '51-06',  80000, 35000,  35000
    UNION ALL SELECT '51-07', 170000, 45000, 100000
    UNION ALL SELECT '51-08', 130000, 45000,  70000
) s
JOIN waste_type w ON w.code = s.code
CROSS JOIN (SELECT 'EMITTER' AS party_role UNION ALL SELECT 'TRANSPORTER' UNION ALL SELECT 'PROCESSOR') r
WHERE TRUE   -- 없으면 MySQL 이 아래 ON DUPLICATE 의 ON 을 JOIN 조건으로 읽는다
ON DUPLICATE KEY UPDATE price_per_ton = VALUES(price_per_ton);
