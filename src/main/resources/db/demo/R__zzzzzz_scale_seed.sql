-- ============================================================
--  계근기(W3 2차) 시드 — 로컬·테스트 전용 (docs/mqtt-api-contract.md §2)
--
--  위치: classpath:db/demo — prod 프로파일은 classpath:db/migration 만 읽으므로 운영 DB 에는 들어가지 않는다 (FlywayMigrationTest 가 확인).
--  순서: "zzz_pivot_seed"(처리 회사) 뒤에 돈다.
--  멱등: 삭제 없음. 같은 처리 회사에 같은 이름의 계근기가 없을 때만 넣는다.
-- ============================================================
INSERT INTO scale (processor_id, name, status)
SELECT c.company_id, s.name, 'ACTIVE'
FROM (
    SELECT 'SYNTH-P-0001' AS biz_no, '1번 계근대' AS name, 1 AS seq
    UNION ALL SELECT 'SYNTH-P-0001', '2번 계근대', 2
    UNION ALL SELECT 'SYNTH-P-0002', '1번 계근대', 3
) s
JOIN company c ON c.biz_no = s.biz_no
WHERE NOT EXISTS (SELECT 1 FROM scale x WHERE x.processor_id = c.company_id AND x.name = s.name)
ORDER BY s.seq;
