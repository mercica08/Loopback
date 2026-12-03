-- =====================================================================
--  LoopBack: sql/04_constraint_tests.sql
--  DATABASE-LEVEL TESTS. Each test tries something the database must
--  refuse (or must handle correctly) and records PASS or FAIL.
--  Every test runs inside a transaction that is ROLLED BACK, so your demo
--  data is never changed.
--
--  HOW TO RUN: load 01_schema.sql and 02_sample_data.sql first, then run
--  this whole file (lightning bolt). The last result tab is the scoreboard.
--
--  The numbers in the "scenario" column match the 13 required test
--  scenarios from the project brief. Scenario 1, 2 and 3 (full workflows)
--  and 11 (HTTP authorization) and 13 (concurrency) need the Java backend
--  and are tested there. Scenario 13 can be shown NOW with two tabs:
--
--  MANUAL CONCURRENCY TEST (scenario 13) - two Workbench query tabs
--  ----------------------------------------------------------------
--   Tab A:  START TRANSACTION;
--           INSERT INTO donation_requests (donation_id, ngo_id, quantity, expires_at)
--           VALUES (1, 2, 12, NOW() + INTERVAL 3 DAY);          -- do NOT commit yet
--   Tab B:  INSERT INTO donation_requests (donation_id, ngo_id, quantity, expires_at)
--           VALUES (1, 3, 12, NOW() + INTERVAL 3 DAY);          -- it WAITS (row lock)
--   Tab A:  COMMIT;
--   Tab B:  now fails with  Error 5001: Over-allocation ... only 8 available
--   Clean up afterwards:  DELETE FROM donation_requests WHERE donation_id = 1;
-- =====================================================================
USE loopback;

DROP TABLE IF EXISTS test_results;
CREATE TABLE test_results (
    run_no     INT AUTO_INCREMENT PRIMARY KEY,
    test_code  VARCHAR(10),
    scenario   VARCHAR(60),
    title      VARCHAR(200),
    expected   VARCHAR(40),
    outcome    VARCHAR(6),
    detail     VARCHAR(400)
) ENGINE=InnoDB;

DROP PROCEDURE IF EXISTS sp_run_constraint_tests;
DELIMITER $$
CREATE PROCEDURE sp_run_constraint_tests()
BEGIN
  -- ---- T05: Second request would exceed the 20 bags (12 held + 9 asked)
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T05', '5  No overbooking', 'Second request would exceed the 20 bags (12 held + 9 asked)', 'error 5001', IF(v_errno = 5001, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO donation_requests (donation_id, ngo_id, quantity, expires_at) VALUES (1, 2, 12, NOW() + INTERVAL 3 DAY);
    INSERT INTO donation_requests (donation_id, ngo_id, quantity, expires_at) VALUES (1, 3, 9, NOW() + INTERVAL 3 DAY);
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T05', '5  No overbooking', 'Second request would exceed the 20 bags (12 held + 9 asked)', 'error 5001', 'FAIL', 'no error was raised');
  END;

  -- ---- T06: NGO asks for 21 when only 20 exist
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T06', '6  Request > available', 'NGO asks for 21 when only 20 exist', 'error 5001', IF(v_errno = 5001, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO donation_requests (donation_id, ngo_id, quantity, expires_at) VALUES (1, 1, 21, NOW() + INTERVAL 3 DAY);
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T06', '6  Request > available', 'NGO asks for 21 when only 20 exist', 'error 5001', 'FAIL', 'no error was raised');
  END;

  -- ---- T04: Expired request stops holding stock; available returns to 20
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T04', '4  Expiry releases quantity', 'Expired request stops holding stock; available returns to 20', 'success', 'FAIL',
              LEFT(CONCAT('unexpected error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO donation_requests (donation_id, ngo_id, quantity, expires_at) VALUES (1, 2, 12, NOW() + INTERVAL 3 DAY);
    SELECT ((SELECT available_quantity FROM v_donation_quantities WHERE donation_id = 1) = 8) INTO v_ok;
    IF v_ok <> 1 THEN SET v_failed = 1, v_detail = CONCAT(v_detail, 'assertion failed: available is 8 while the request is PENDING; '); END IF;
    UPDATE donation_requests SET status = 'EXPIRED', closed_at = NOW() WHERE request_id = LAST_INSERT_ID();
    SELECT ((SELECT available_quantity FROM v_donation_quantities WHERE donation_id = 1) = 20) INTO v_ok;
    IF v_ok <> 1 THEN SET v_failed = 1, v_detail = CONCAT(v_detail, 'assertion failed: available is 20 again after EXPIRED; '); END IF;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T04', '4  Expiry releases quantity', 'Expired request stops holding stock; available returns to 20', 'success', IF(v_failed = 0, 'PASS', 'FAIL'),
            IF(v_failed = 0, 'all assertions held', v_detail));
  END;

  -- ---- T07: NGO receives 6 of 10 planned: delivered=6, shortfall returns to available
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T07', '7  Short delivery', 'NGO receives 6 of 10 planned: delivered=6, shortfall returns to available', 'success', 'FAIL',
              LEFT(CONCAT('unexpected error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO pickup_plans (donation_id, plan_type, pickup_source, pickup_slot_id, status, collection_deadline, approved_at) VALUES (1, 'DIRECT', 'DONOR', 1, 'APPROVED', NOW() + INTERVAL 2 DAY, NOW());
    SET @p = LAST_INSERT_ID();
    INSERT INTO donation_requests (donation_id, ngo_id, plan_id, quantity, status, ngo_agreed_at, expires_at, responded_at) VALUES (1, 1, @p, 10, 'ACCEPTED', NOW(), NOW() + INTERVAL 2 DAY, NOW());
    SET @r = LAST_INSERT_ID();
    INSERT INTO distribution_records (request_id, handed_over_by, handed_over_qty, received_qty, received_at, confirmed_by, status) VALUES (@r, 2, 6, 6, NOW(), 5, 'CONFIRMED');
    UPDATE donation_requests SET status = 'PARTIALLY_DELIVERED', closed_at = NOW(), status_reason = 'NGO received 6 of 10' WHERE request_id = @r;
    SELECT ((SELECT delivered_quantity FROM v_donation_quantities WHERE donation_id = 1) = 6) INTO v_ok;
    IF v_ok <> 1 THEN SET v_failed = 1, v_detail = CONCAT(v_detail, 'assertion failed: delivered quantity is 6; '); END IF;
    SELECT ((SELECT held_quantity FROM v_donation_quantities WHERE donation_id = 1) = 0) INTO v_ok;
    IF v_ok <> 1 THEN SET v_failed = 1, v_detail = CONCAT(v_detail, 'assertion failed: nothing is held any more; '); END IF;
    SELECT ((SELECT available_quantity FROM v_donation_quantities WHERE donation_id = 1) = 14) INTO v_ok;
    IF v_ok <> 1 THEN SET v_failed = 1, v_detail = CONCAT(v_detail, 'assertion failed: available is 14 (20 - 6); '); END IF;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T07', '7  Short delivery', 'NGO receives 6 of 10 planned: delivered=6, shortfall returns to available', 'success', IF(v_failed = 0, 'PASS', 'FAIL'),
            IF(v_failed = 0, 'all assertions held', v_detail));
  END;

  -- ---- T07b: Handover larger than the agreed quantity is refused
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T07b', '7  Short delivery', 'Handover larger than the agreed quantity is refused', 'error 5008', IF(v_errno = 5008, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO pickup_plans (donation_id, plan_type, pickup_source, pickup_slot_id, status, collection_deadline, approved_at) VALUES (1, 'DIRECT', 'DONOR', 1, 'APPROVED', NOW() + INTERVAL 2 DAY, NOW());
    SET @p = LAST_INSERT_ID();
    INSERT INTO donation_requests (donation_id, ngo_id, plan_id, quantity, status, ngo_agreed_at, expires_at, responded_at) VALUES (1, 1, @p, 10, 'ACCEPTED', NOW(), NOW() + INTERVAL 2 DAY, NOW());
    SET @r = LAST_INSERT_ID();
    INSERT INTO distribution_records (request_id, handed_over_by, handed_over_qty) VALUES (@r, 2, 11);
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T07b', '7  Short delivery', 'Handover larger than the agreed quantity is refused', 'error 5008', 'FAIL', 'no error was raised');
  END;

  -- ---- T08: Handover recorded, NGO silent: NOT counted as delivered, still held
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T08', '8  Collected but NGO has not confirmed', 'Handover recorded, NGO silent: NOT counted as delivered, still held', 'success', 'FAIL',
              LEFT(CONCAT('unexpected error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO pickup_plans (donation_id, plan_type, pickup_source, pickup_slot_id, status, collection_deadline, approved_at) VALUES (1, 'DIRECT', 'DONOR', 1, 'APPROVED', NOW() + INTERVAL 2 DAY, NOW());
    SET @p = LAST_INSERT_ID();
    INSERT INTO donation_requests (donation_id, ngo_id, plan_id, quantity, status, ngo_agreed_at, expires_at, responded_at) VALUES (1, 1, @p, 10, 'ACCEPTED', NOW(), NOW() + INTERVAL 2 DAY, NOW());
    SET @r = LAST_INSERT_ID();
    INSERT INTO distribution_records (request_id, handed_over_by, handed_over_qty) VALUES (@r, 2, 10);
    SELECT ((SELECT delivered_quantity FROM v_donation_quantities WHERE donation_id = 1) = 0) INTO v_ok;
    IF v_ok <> 1 THEN SET v_failed = 1, v_detail = CONCAT(v_detail, 'assertion failed: delivered stays 0 until the NGO confirms; '); END IF;
    SELECT ((SELECT held_quantity FROM v_donation_quantities WHERE donation_id = 1) = 10) INTO v_ok;
    IF v_ok <> 1 THEN SET v_failed = 1, v_detail = CONCAT(v_detail, 'assertion failed: quantity is still held; '); END IF;
    SELECT ((SELECT status FROM distribution_records WHERE request_id = @r) = 'AWAITING_NGO_CONFIRMATION') INTO v_ok;
    IF v_ok <> 1 THEN SET v_failed = 1, v_detail = CONCAT(v_detail, 'assertion failed: record awaits NGO confirmation; '); END IF;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T08', '8  Collected but NGO has not confirmed', 'Handover recorded, NGO silent: NOT counted as delivered, still held', 'success', IF(v_failed = 0, 'PASS', 'FAIL'),
            IF(v_failed = 0, 'all assertions held', v_detail));
  END;

  -- ---- T08b: Handed 10 but NGO says 9, marked CONFIRMED without a dispute: refused
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T08b', '8  Quantity mismatch', 'Handed 10 but NGO says 9, marked CONFIRMED without a dispute: refused', 'error 5009', IF(v_errno = 5009, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO pickup_plans (donation_id, plan_type, pickup_source, pickup_slot_id, status, collection_deadline, approved_at) VALUES (1, 'DIRECT', 'DONOR', 1, 'APPROVED', NOW() + INTERVAL 2 DAY, NOW());
    SET @p = LAST_INSERT_ID();
    INSERT INTO donation_requests (donation_id, ngo_id, plan_id, quantity, status, ngo_agreed_at, expires_at, responded_at) VALUES (1, 1, @p, 10, 'ACCEPTED', NOW(), NOW() + INTERVAL 2 DAY, NOW());
    SET @r = LAST_INSERT_ID();
    INSERT INTO distribution_records (request_id, handed_over_by, handed_over_qty, received_qty, received_at, confirmed_by, status) VALUES (@r, 2, 10, 9, NOW(), 5, 'CONFIRMED');
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T08b', '8  Quantity mismatch', 'Handed 10 but NGO says 9, marked CONFIRMED without a dispute: refused', 'error 5009', 'FAIL', 'no error was raised');
  END;

  -- ---- T11a: Bright Future (user 6) tries to confirm Asha's delivery
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T11a', '11 NGO confirms another NGOs delivery', 'Bright Future (user 6) tries to confirm Asha''s delivery', 'error 5015', IF(v_errno = 5015, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO pickup_plans (donation_id, plan_type, pickup_source, pickup_slot_id, status, collection_deadline, approved_at) VALUES (1, 'DIRECT', 'DONOR', 1, 'APPROVED', NOW() + INTERVAL 2 DAY, NOW());
    SET @p = LAST_INSERT_ID();
    INSERT INTO donation_requests (donation_id, ngo_id, plan_id, quantity, status, ngo_agreed_at, expires_at, responded_at) VALUES (1, 1, @p, 10, 'ACCEPTED', NOW(), NOW() + INTERVAL 2 DAY, NOW());
    SET @r = LAST_INSERT_ID();
    INSERT INTO distribution_records (request_id, handed_over_by, handed_over_qty, received_qty, received_at, confirmed_by, status) VALUES (@r, 2, 10, 10, NOW(), 6, 'CONFIRMED');
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T11a', '11 NGO confirms another NGOs delivery', 'Bright Future (user 6) tries to confirm Asha''s delivery', 'error 5015', 'FAIL', 'no error was raised');
  END;

  -- ---- T09: Donor withdraws an AVAILABLE donation with no requests
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T09', '9  Withdraw when permitted', 'Donor withdraws an AVAILABLE donation with no requests', 'success', 'FAIL',
              LEFT(CONCAT('unexpected error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    UPDATE donations SET status = 'WITHDRAWN' WHERE donation_id = 1;
    SELECT ((SELECT status FROM donations WHERE donation_id = 1) = 'WITHDRAWN') INTO v_ok;
    IF v_ok <> 1 THEN SET v_failed = 1, v_detail = CONCAT(v_detail, 'assertion failed: status is WITHDRAWN; '); END IF;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T09', '9  Withdraw when permitted', 'Donor withdraws an AVAILABLE donation with no requests', 'success', IF(v_failed = 0, 'PASS', 'FAIL'),
            IF(v_failed = 0, 'all assertions held', v_detail));
  END;

  -- ---- T09b: Withdrawal refused while a request still holds quantity
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T09b', '9  Withdraw blocked', 'Withdrawal refused while a request still holds quantity', 'error 5010', IF(v_errno = 5010, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO donation_requests (donation_id, ngo_id, quantity, expires_at) VALUES (1, 1, 5, NOW() + INTERVAL 3 DAY);
    UPDATE donations SET status = 'WITHDRAWN' WHERE donation_id = 1;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T09b', '9  Withdraw blocked', 'Withdrawal refused while a request still holds quantity', 'error 5010', 'FAIL', 'no error was raised');
  END;

  -- ---- T09c: Withdrawal refused after collection (donation 9 is COLLECTED)
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T09c', '9  Withdraw blocked', 'Withdrawal refused after collection (donation 9 is COLLECTED)', 'error 5002', IF(v_errno = 5002, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    UPDATE donations SET status = 'WITHDRAWN' WHERE donation_id = 9;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T09c', '9  Withdraw blocked', 'Withdrawal refused after collection (donation 9 is COLLECTED)', 'error 5002', 'FAIL', 'no error was raised');
  END;

  -- ---- T10a: Same NGO cannot hold two active requests on one donation
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T10a', '10 Duplicates', 'Same NGO cannot hold two active requests on one donation', 'error 1062', IF(v_errno = 1062, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO donation_requests (donation_id, ngo_id, quantity, expires_at) VALUES (1, 1, 5, NOW() + INTERVAL 3 DAY);
    INSERT INTO donation_requests (donation_id, ngo_id, quantity, expires_at) VALUES (1, 1, 3, NOW() + INTERVAL 3 DAY);
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T10a', '10 Duplicates', 'Same NGO cannot hold two active requests on one donation', 'error 1062', 'FAIL', 'no error was raised');
  END;

  -- ---- T10b: Same audit event_key cannot be recorded twice
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T10b', '10 Duplicates', 'Same audit event_key cannot be recorded twice', 'error 1062', IF(v_errno = 1062, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO donation_events (donation_id, request_id, event_type, event_key) VALUES (4, 1, 'COLLECTION_FAILED', 'COLLECTION_FAILED:REQ:1');
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T10b', '10 Duplicates', 'Same audit event_key cannot be recorded twice', 'error 1062', 'FAIL', 'no error was raised');
  END;

  -- ---- T10c: A failed request cannot open a second recovery case
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T10c', '10 Duplicates', 'A failed request cannot open a second recovery case', 'error 1062', IF(v_errno = 1062, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO recovery_cases (donation_id, trigger_request_id, trigger_reason, quantity_released) VALUES (4, 1, 'COLLECTION_FAILED', 10);
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T10c', '10 Duplicates', 'A failed request cannot open a second recovery case', 'error 1062', 'FAIL', 'no error was raised');
  END;

  -- ---- T10d: Recovery attempt numbers cannot repeat inside one case
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T10d', '10 Duplicates', 'Recovery attempt numbers cannot repeat inside one case', 'error 1062', IF(v_errno = 1062, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO recovery_attempts (case_id, attempt_no, triggered_by, outcome, quantity_to_place) VALUES (1, 1, 'ADMIN_MANUAL', 'NO_MATCH', 10);
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T10d', '10 Duplicates', 'Recovery attempt numbers cannot repeat inside one case', 'error 1062', 'FAIL', 'no error was raised');
  END;

  -- ---- T11b: An NGO account cannot create a donation
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T11b', '11 Unauthorized / wrong role', 'An NGO account cannot create a donation', 'error 5004', IF(v_errno = 5004, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO donations (donor_id, category_id, item_name, item_condition, total_quantity, area_id, pickup_address) VALUES (5, 2, 'x', 'GOOD', 5, 1, 'x');
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T11b', '11 Unauthorized / wrong role', 'An NGO account cannot create a donation', 'error 5004', 'FAIL', 'no error was raised');
  END;

  -- ---- T11c: A user role can never be changed
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T11c', '11 Unauthorized / wrong role', 'A user role can never be changed', 'error 5004', IF(v_errno = 5004, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    UPDATE users SET role = 'ADMIN' WHERE user_id = 2;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T11c', '11 Unauthorized / wrong role', 'A user role can never be changed', 'error 5004', 'FAIL', 'no error was raised');
  END;

  -- ---- T11d: A donor user cannot get an NGO profile (composite FK)
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T11d', '11 Unauthorized / wrong role', 'A donor user cannot get an NGO profile (composite FK)', 'error 1452', IF(v_errno = 1452, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO ngo_profiles (user_id, org_name, address, home_area_id, contact_person) VALUES (2, 'Fake NGO', 'x', 1, 'x');
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T11d', '11 Unauthorized / wrong role', 'A donor user cannot get an NGO profile (composite FK)', 'error 1452', 'FAIL', 'no error was raised');
  END;

  -- ---- T11e: NGO awaiting approval cannot request a donation
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T11e', '11 Unauthorized / wrong role', 'NGO awaiting approval cannot request a donation', 'error 5005', IF(v_errno = 5005, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO donation_requests (donation_id, ngo_id, quantity, expires_at) VALUES (1, 5, 5, NOW() + INTERVAL 3 DAY);
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T11e', '11 Unauthorized / wrong role', 'NGO awaiting approval cannot request a donation', 'error 5005', 'FAIL', 'no error was raised');
  END;

  -- ---- T11f: Unapproved volunteer cannot be assigned
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T11f', '11 Unauthorized / wrong role', 'Unapproved volunteer cannot be assigned', 'error 5005', IF(v_errno = 5005, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO pickup_assignments (plan_id, volunteer_id) VALUES (3, 3);
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T11f', '11 Unauthorized / wrong role', 'Unapproved volunteer cannot be assigned', 'error 5005', 'FAIL', 'no error was raised');
  END;

  -- ---- T12: Donation 4 has no match yet: still RECOVERY_PENDING, quantity free, case OPEN
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T12', '12 No match keeps donation active', 'Donation 4 has no match yet: still RECOVERY_PENDING, quantity free, case OPEN', 'success', 'FAIL',
              LEFT(CONCAT('unexpected error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    SELECT ((SELECT status FROM donations WHERE donation_id = 4) = 'RECOVERY_PENDING') INTO v_ok;
    IF v_ok <> 1 THEN SET v_failed = 1, v_detail = CONCAT(v_detail, 'assertion failed: donation 4 is RECOVERY_PENDING; '); END IF;
    SELECT ((SELECT available_quantity FROM v_donation_quantities WHERE donation_id = 4) = 10) INTO v_ok;
    IF v_ok <> 1 THEN SET v_failed = 1, v_detail = CONCAT(v_detail, 'assertion failed: all 10 units are available for future matching; '); END IF;
    SELECT ((SELECT status FROM recovery_cases WHERE case_id = 1) = 'OPEN') INTO v_ok;
    IF v_ok <> 1 THEN SET v_failed = 1, v_detail = CONCAT(v_detail, 'assertion failed: recovery case is OPEN; '); END IF;
    SELECT ((SELECT COUNT(*) FROM recovery_attempts WHERE case_id = 1 AND outcome = 'NO_MATCH') >= 1) INTO v_ok;
    IF v_ok <> 1 THEN SET v_failed = 1, v_detail = CONCAT(v_detail, 'assertion failed: the NO_MATCH attempt is on record; '); END IF;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T12', '12 No match keeps donation active', 'Donation 4 has no match yet: still RECOVERY_PENDING, quantity free, case OPEN', 'success', IF(v_failed = 0, 'PASS', 'FAIL'),
            IF(v_failed = 0, 'all assertions held', v_detail));
  END;

  -- ---- T14a: AVAILABLE -> COLLECTED is an illegal jump
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T14a', 'State machine', 'AVAILABLE -> COLLECTED is an illegal jump', 'error 5002', IF(v_errno = 5002, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    UPDATE donations SET status = 'COLLECTED' WHERE donation_id = 1;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T14a', 'State machine', 'AVAILABLE -> COLLECTED is an illegal jump', 'error 5002', 'FAIL', 'no error was raised');
  END;

  -- ---- T14b: FULLY_DISTRIBUTED is final (cannot go back to AVAILABLE)
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T14b', 'State machine', 'FULLY_DISTRIBUTED is final (cannot go back to AVAILABLE)', 'error 5002', IF(v_errno = 5002, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    UPDATE donations SET status = 'AVAILABLE' WHERE donation_id = 5;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T14b', 'State machine', 'FULLY_DISTRIBUTED is final (cannot go back to AVAILABLE)', 'error 5002', 'FAIL', 'no error was raised');
  END;

  -- ---- T14c: A COMPLETED request cannot become PENDING again
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T14c', 'State machine', 'A COMPLETED request cannot become PENDING again', 'error 5002', IF(v_errno = 5002, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    UPDATE donation_requests SET status = 'PENDING' WHERE request_id = 2;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T14c', 'State machine', 'A COMPLETED request cannot become PENDING again', 'error 5002', 'FAIL', 'no error was raised');
  END;

  -- ---- T14d: A COMPLETED plan cannot become APPROVED again
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T14d', 'State machine', 'A COMPLETED plan cannot become APPROVED again', 'error 5002', IF(v_errno = 5002, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    UPDATE pickup_plans SET status = 'APPROVED' WHERE plan_id = 2;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T14d', 'State machine', 'A COMPLETED plan cannot become APPROVED again', 'error 5002', 'FAIL', 'no error was raised');
  END;

  -- ---- T14e: A legal transition works: AVAILABLE -> REQUESTED
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T14e', 'State machine', 'A legal transition works: AVAILABLE -> REQUESTED', 'success', 'FAIL',
              LEFT(CONCAT('unexpected error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    UPDATE donations SET status = 'REQUESTED' WHERE donation_id = 1;
    SELECT ((SELECT status FROM donations WHERE donation_id = 1) = 'REQUESTED') INTO v_ok;
    IF v_ok <> 1 THEN SET v_failed = 1, v_detail = CONCAT(v_detail, 'assertion failed: status is REQUESTED; '); END IF;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T14e', 'State machine', 'A legal transition works: AVAILABLE -> REQUESTED', 'success', IF(v_failed = 0, 'PASS', 'FAIL'),
            IF(v_failed = 0, 'all assertions held', v_detail));
  END;

  -- ---- T14f: Cannot mark FULLY_DISTRIBUTED when nothing was delivered (donation 9)
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T14f', 'State machine', 'Cannot mark FULLY_DISTRIBUTED when nothing was delivered (donation 9)', 'error 5011', IF(v_errno = 5011, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    UPDATE donations SET status = 'FULLY_DISTRIBUTED' WHERE donation_id = 9;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T14f', 'State machine', 'Cannot mark FULLY_DISTRIBUTED when nothing was delivered (donation 9)', 'error 5011', 'FAIL', 'no error was raised');
  END;

  -- ---- T15a: Zero or negative donation quantity is refused (CHECK)
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T15a', 'Quantity rules', 'Zero or negative donation quantity is refused (CHECK)', 'error 3819', IF(v_errno = 3819, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO donations (donor_id, category_id, item_name, item_condition, total_quantity, area_id, pickup_address) VALUES (2, 2, 'x', 'GOOD', -5, 1, 'x');
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T15a', 'Quantity rules', 'Zero or negative donation quantity is refused (CHECK)', 'error 3819', 'FAIL', 'no error was raised');
  END;

  -- ---- T15b: Zero request quantity is refused (CHECK)
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T15b', 'Quantity rules', 'Zero request quantity is refused (CHECK)', 'error 3819', IF(v_errno = 3819, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO donation_requests (donation_id, ngo_id, quantity, expires_at) VALUES (1, 1, 0, NOW() + INTERVAL 3 DAY);
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T15b', 'Quantity rules', 'Zero request quantity is refused (CHECK)', 'error 3819', 'FAIL', 'no error was raised');
  END;

  -- ---- T15c: Donation total cannot drop below what is already delivered (donation 8 delivered 8)
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T15c', 'Quantity rules', 'Donation total cannot drop below what is already delivered (donation 8 delivered 8)', 'error 5013', IF(v_errno = 5013, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    UPDATE donations SET total_quantity = 5 WHERE donation_id = 8;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T15c', 'Quantity rules', 'Donation total cannot drop below what is already delivered (donation 8 delivered 8)', 'error 5013', 'FAIL', 'no error was raised');
  END;

  -- ---- T15d: Accepted quantity cannot be edited silently
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T15d', 'Quantity rules', 'Accepted quantity cannot be edited silently', 'error 5014', IF(v_errno = 5014, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    UPDATE donation_requests SET quantity = 20 WHERE request_id = 8;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T15d', 'Quantity rules', 'Accepted quantity cannot be edited silently', 'error 5014', 'FAIL', 'no error was raised');
  END;

  -- ---- T15e: A closed (fully distributed) donation cannot receive requests
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T15e', 'Quantity rules', 'A closed (fully distributed) donation cannot receive requests', 'error 5003', IF(v_errno = 5003, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO donation_requests (donation_id, ngo_id, quantity, expires_at) VALUES (5, 1, 1, NOW() + INTERVAL 3 DAY);
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T15e', 'Quantity rules', 'A closed (fully distributed) donation cannot receive requests', 'error 5003', 'FAIL', 'no error was raised');
  END;

  -- ---- T16a: Audit events cannot be updated
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T16a', 'Audit trail', 'Audit events cannot be updated', 'error 5006', IF(v_errno = 5006, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    UPDATE donation_events SET quantity = 999 WHERE event_id = 1;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T16a', 'Audit trail', 'Audit events cannot be updated', 'error 5006', 'FAIL', 'no error was raised');
  END;

  -- ---- T16b: Audit events cannot be deleted
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T16b', 'Audit trail', 'Audit events cannot be deleted', 'error 5006', IF(v_errno = 5006, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    DELETE FROM donation_events WHERE event_id = 1;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T16b', 'Audit trail', 'Audit events cannot be deleted', 'error 5006', 'FAIL', 'no error was raised');
  END;

  -- ---- T17a: A donor-offered slot used by a plan cannot be moved
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T17a', 'Pickup arrangements', 'A donor-offered slot used by a plan cannot be moved', 'error 5007', IF(v_errno = 5007, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    UPDATE donation_pickup_slots SET slot_end = slot_end + INTERVAL 1 HOUR WHERE slot_id = 7;
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T17a', 'Pickup arrangements', 'A donor-offered slot used by a plan cannot be moved', 'error 5007', 'FAIL', 'no error was raised');
  END;

  -- ---- T17b: A plan cannot use another donation's pickup slot (composite FK)
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T17b', 'Pickup arrangements', 'A plan cannot use another donation''s pickup slot (composite FK)', 'error 1452', IF(v_errno = 1452, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO pickup_plans (donation_id, plan_type, pickup_source, pickup_slot_id, collection_deadline) VALUES (1, 'DIRECT', 'DONOR', 3, NOW() + INTERVAL 2 DAY);
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T17b', 'Pickup arrangements', 'A plan cannot use another donation''s pickup slot (composite FK)', 'error 1452', 'FAIL', 'no error was raised');
  END;

  -- ---- T17c: A DIRECT plan cannot be given a volunteer
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T17c', 'Pickup arrangements', 'A DIRECT plan cannot be given a volunteer', 'error 5012', IF(v_errno = 5012, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO pickup_assignments (plan_id, volunteer_id) VALUES (2, 1);
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T17c', 'Pickup arrangements', 'A DIRECT plan cannot be given a volunteer', 'error 5012', 'FAIL', 'no error was raised');
  END;

  -- ---- T17d: A request cannot claim another NGO's need (composite FK)
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T17d', 'Pickup arrangements', 'A request cannot claim another NGO''s need (composite FK)', 'error 1452', IF(v_errno = 1452, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO donation_requests (donation_id, ngo_id, need_id, quantity, expires_at) VALUES (1, 2, 1, 5, NOW() + INTERVAL 3 DAY);
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T17d', 'Pickup arrangements', 'A request cannot claim another NGO''s need (composite FK)', 'error 1452', 'FAIL', 'no error was raised');
  END;

  -- ---- T18: Duplicate e-mail is refused (UNIQUE)
  BEGIN
    DECLARE v_errno  INT DEFAULT NULL;
    DECLARE v_msg    TEXT;
    DECLARE v_ok     INT DEFAULT 0;
    DECLARE v_failed INT DEFAULT 0;
    DECLARE v_detail VARCHAR(300) DEFAULT '';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
      GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO, v_msg = MESSAGE_TEXT;
      ROLLBACK;
      INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
      VALUES ('T18', 'Identity', 'Duplicate e-mail is refused (UNIQUE)', 'error 1062', IF(v_errno = 1062, 'PASS', 'FAIL'),
              LEFT(CONCAT('error ', v_errno, ': ', v_msg), 400));
    END;
    START TRANSACTION;
    INSERT INTO users (email, password_hash, full_name, role) VALUES ('admin@demo.loopback.test', 'x', 'Dup', 'DONOR');
    ROLLBACK;
    INSERT INTO test_results (test_code, scenario, title, expected, outcome, detail)
    VALUES ('T18', 'Identity', 'Duplicate e-mail is refused (UNIQUE)', 'error 1062', 'FAIL', 'no error was raised');
  END;

END$$
DELIMITER ;

CALL sp_run_constraint_tests();
DROP PROCEDURE sp_run_constraint_tests;

-- Scoreboard
SELECT outcome, COUNT(*) AS tests FROM test_results GROUP BY outcome;
SELECT test_code, scenario, title, expected, outcome, detail FROM test_results ORDER BY run_no;

-- Proof that the demo data was not changed by the tests (should be 10, 8, 6):
SELECT (SELECT COUNT(*) FROM donations) AS donations,
       (SELECT COUNT(*) FROM donation_requests) AS requests,
       (SELECT COUNT(*) FROM donation_events WHERE event_id <= 6) AS first_events_intact;
