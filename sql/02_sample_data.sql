-- =====================================================================
--  LoopBack: sql/02_sample_data.sql
--  DEMO DATA ONLY. Every person, organisation, address and transaction
--  below is fictional and exists so the application can be demonstrated.
--  Every demo account has users.is_demo = TRUE; the UI shows a DEMO badge.
--
--  Run AFTER 01_schema.sql. Safe to re-run only on a fresh schema
--  (re-run 01_schema.sql first).
--
--  ALL DEMO LOGINS USE THE SAME PASSWORD:   Demo@1234
--  (local demo only; real registrations get their own salted BCrypt hash)
--
--  Dates are relative to NOW(), so the demo always looks fresh.
--
--  WHAT IS IN HERE
--   Live scenario (fresh, for demonstrating the workflow):
--     Donation 1  Priya   20 school bags       AVAILABLE, split allowed
--     Donation 2  Karthik 40 notebooks         AVAILABLE, single NGO only
--     Donation 3  Meena   15 winter clothes    AVAILABLE, split allowed
--     Donation 4  Meena   10 kitchen kits      RECOVERY_PENDING (no match yet)
--   History (so dashboards, reports and timelines are not empty):
--     Donation 5  full single-NGO success
--     Donation 6  split donation delivered by one volunteer to two NGOs
--     Donation 7  failed collection -> recovered -> delivered
--     Donation 8  short delivery (8 of 10) -> leftover in recovery
--     Donation 9  delivery with a quantity dispute awaiting the admin
--     Donation 10 withdrawn by the donor
-- =====================================================================
USE loopback;

SET @pw = '$2a$10$qMBoOVi8/jaDfKUsvq0XYOf/cAZMvvlSVDogE48INqJ5GHfo18GgW';   -- BCrypt of Demo@1234

-- ---------------------------------------------------------------------
-- USERS
-- ---------------------------------------------------------------------
INSERT INTO users (user_id, email, password_hash, full_name, phone, role, status, is_demo, approved_by, approved_at, created_at) VALUES
 (1,  'admin@demo.loopback.test',       @pw, 'Demo Admin',                 '+91 90000 00001', 'ADMIN',     'ACTIVE',  TRUE, NULL, NULL, NOW() - INTERVAL 60 DAY);

INSERT INTO users (user_id, email, password_hash, full_name, phone, role, status, is_demo, approved_by, approved_at, created_at) VALUES
 (2,  'priya.donor@demo.loopback.test',   @pw, 'Priya Raman',               '+91 90000 00002', 'DONOR',     'ACTIVE',  TRUE, NULL, NULL, NOW() - INTERVAL 55 DAY),
 (3,  'karthik.donor@demo.loopback.test', @pw, 'Karthik Subramanian',      '+91 90000 00003', 'DONOR',     'ACTIVE',  TRUE, NULL, NULL, NOW() - INTERVAL 50 DAY),
 (4,  'meena.donor@demo.loopback.test',   @pw, 'Meena Iyer',                '+91 90000 00004', 'DONOR',     'ACTIVE',  TRUE, NULL, NULL, NOW() - INTERVAL 45 DAY),
 (5,  'asha.ngo@demo.loopback.test',      @pw, 'Asha Learning Centre',      '+91 90000 00005', 'NGO',       'ACTIVE',  TRUE, 1, NOW() - INTERVAL 58 DAY, NOW() - INTERVAL 59 DAY),
 (6,  'bright.ngo@demo.loopback.test',    @pw, 'Bright Future Trust',       '+91 90000 00006', 'NGO',       'ACTIVE',  TRUE, 1, NOW() - INTERVAL 57 DAY, NOW() - INTERVAL 58 DAY),
 (7,  'kalvi.ngo@demo.loopback.test',     @pw, 'Kalvi Care Foundation',     '+91 90000 00007', 'NGO',       'ACTIVE',  TRUE, 1, NOW() - INTERVAL 56 DAY, NOW() - INTERVAL 57 DAY),
 (8,  'anbu.ngo@demo.loopback.test',      @pw, 'Anbu Illam Children''s Home','+91 90000 00008','NGO',       'ACTIVE',  TRUE, 1, NOW() - INTERVAL 54 DAY, NOW() - INTERVAL 55 DAY),
 (9,  'newhorizon.ngo@demo.loopback.test',@pw, 'New Horizon Society',       '+91 90000 00009', 'NGO',       'PENDING', TRUE, NULL, NULL, NOW() - INTERVAL 1 DAY),
 (10, 'arun.vol@demo.loopback.test',      @pw, 'Arun Kumar',                '+91 90000 00010', 'VOLUNTEER', 'ACTIVE',  TRUE, 1, NOW() - INTERVAL 50 DAY, NOW() - INTERVAL 51 DAY),
 (11, 'divya.vol@demo.loopback.test',     @pw, 'Divya Lakshmi',             '+91 90000 00011', 'VOLUNTEER', 'ACTIVE',  TRUE, 1, NOW() - INTERVAL 48 DAY, NOW() - INTERVAL 49 DAY),
 (12, 'ramesh.vol@demo.loopback.test',    @pw, 'Ramesh Babu',               '+91 90000 00012', 'VOLUNTEER', 'PENDING', TRUE, NULL, NULL, NOW() - INTERVAL 2 DAY);

-- ---------------------------------------------------------------------
-- NGO PROFILES, service areas and weekly availability
-- ---------------------------------------------------------------------
INSERT INTO ngo_profiles (ngo_id, user_id, org_name, registration_no, address, home_area_id, contact_person, description) VALUES
 (1, 5, 'Asha Learning Centre',        'DEMO-NGO-001', '12 Demo Street, Adyar, Chennai',        1, 'S. Lakshmi',  'DEMO DATA - fictional after-school learning centre.'),
 (2, 6, 'Bright Future Trust',         'DEMO-NGO-002', '8 Sample Road, Velachery, Chennai',     3, 'R. Anand',    'DEMO DATA - fictional education support trust.'),
 (3, 7, 'Kalvi Care Foundation',       'DEMO-NGO-003', '21 Example Lane, Mylapore, Chennai',    6, 'M. Fathima',  'DEMO DATA - fictional foundation supporting students and families.'),
 (4, 8, 'Anbu Illam Children''s Home', 'DEMO-NGO-004', '5 Test Nagar Main Road, Tambaram, Chennai', 4, 'J. Selvam',  'DEMO DATA - fictional children''s home.'),
 (5, 9, 'New Horizon Society',         'DEMO-NGO-005', '33 Placeholder Street, Porur, Chennai', 9, 'K. Vimala',   'DEMO DATA - fictional NGO waiting for admin approval.');

INSERT INTO ngo_service_areas (ngo_id, area_id) VALUES
 (1, 1), (1, 2),            -- Asha:   Adyar, Guindy
 (2, 3), (2, 2),            -- Bright: Velachery, Guindy
 (3, 5), (3, 6), (3, 1),    -- Kalvi:  T. Nagar, Mylapore, Adyar
 (4, 4), (4, 2),            -- Anbu:   Tambaram, Guindy
 (5, 9), (5, 10);           -- New Horizon: Porur, Koyambedu

-- Every NGO is available every day of the week, each with its own daily window.
INSERT INTO ngo_availability (ngo_id, weekday, start_time, end_time)
SELECT w.ngo_id, d.n, w.start_time, w.end_time
FROM (SELECT 1 AS ngo_id, '09:00:00' AS start_time, '19:00:00' AS end_time
      UNION ALL SELECT 2, '14:00:00', '20:00:00'
      UNION ALL SELECT 3, '10:00:00', '17:00:00'
      UNION ALL SELECT 4, '08:00:00', '20:00:00'
      UNION ALL SELECT 5, '10:00:00', '16:00:00') w
CROSS JOIN (SELECT 1 AS n UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
            UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7) d;

-- ---------------------------------------------------------------------
-- VOLUNTEER PROFILES
-- ---------------------------------------------------------------------
INSERT INTO volunteer_profiles (volunteer_id, user_id, home_area_id, vehicle_type, capacity_items) VALUES
 (1, 10, 1, 'CAR',  60),     -- Arun, Adyar
 (2, 11, 8, 'BIKE', 25),     -- Divya, Anna Nagar
 (3, 12, 3, 'VAN', 200);     -- Ramesh, Velachery (pending approval)

-- ---------------------------------------------------------------------
-- DONATIONS
-- ---------------------------------------------------------------------
INSERT INTO donations (donation_id, donor_id, category_id, item_name, description, item_condition, total_quantity,
                       allow_split, area_id, pickup_address, handling_instructions, status, created_at) VALUES
 (1, 2, 2, 'School bags (backpacks)',
     'Sturdy backpacks, lightly used, suitable for primary and middle school.', 'LIKE_NEW', 20,
     TRUE,  1, '45 Demo Avenue, Adyar, Chennai', 'Please call 30 minutes before arrival. Bags are stacked in the garage.',
     'AVAILABLE', NOW() - INTERVAL 2 HOUR),
 (2, 3, 1, 'Notebooks and textbooks (grades 6-10)',
     'Clean notebooks and textbooks, two cartons.', 'GOOD', 40,
     FALSE, 3, 'Block C, Demo Apartments, Velachery, Chennai', 'Ground-floor pickup. Cartons are sealed.',
     'AVAILABLE', NOW() - INTERVAL 3 HOUR),
 (3, 4, 4, 'Winter clothes (sweaters and jackets)',
     'Washed and packed in bags of five.', 'GOOD', 15,
     TRUE,  5, '9 Sample Colony Road, T. Nagar, Chennai', NULL,
     'AVAILABLE', NOW() - INTERVAL 5 HOUR),
 (4, 4, 5, 'Steel utensil and kitchen starter kits',
     'Unused starter kits (plates, tumblers, pots).', 'NEW', 10,
     FALSE, 5, '9 Sample Colony Road, T. Nagar, Chennai', 'Heavy boxes, two people recommended.',
     'RECOVERY_PENDING', NOW() - INTERVAL 9 DAY),
 (5, 3, 1, 'Notebooks (unused)', 'Unused ruled notebooks.', 'NEW', 25,
     FALSE, 3, 'Block C, Demo Apartments, Velachery, Chennai', NULL,
     'FULLY_DISTRIBUTED', NOW() - INTERVAL 40 DAY),
 (6, 4, 4, 'Children''s clothes', 'Assorted children''s clothing, ages 6-12.', 'GOOD', 30,
     TRUE,  5, '9 Sample Colony Road, T. Nagar, Chennai', NULL,
     'FULLY_DISTRIBUTED', NOW() - INTERVAL 32 DAY),
 (7, 2, 3, 'Stationery sets', 'Boxed sets of pens, pencils and erasers.', 'NEW', 12,
     FALSE, 1, '45 Demo Avenue, Adyar, Chennai', NULL,
     'FULLY_DISTRIBUTED', NOW() - INTERVAL 25 DAY),
 (8, 3, 6, 'Educational board games', 'Board games for children, a few boxes incomplete.', 'GOOD', 10,
     FALSE, 3, 'Block C, Demo Apartments, Velachery, Chennai', NULL,
     'RECOVERY_PENDING', NOW() - INTERVAL 18 DAY),
 (9, 2, 5, 'Steel lunch boxes', 'Three-tier steel lunch boxes.', 'NEW', 14,
     FALSE, 1, '45 Demo Avenue, Adyar, Chennai', NULL,
     'COLLECTED', NOW() - INTERVAL 8 DAY),
 (10, 3, 3, 'Geometry boxes', 'Geometry boxes, withdrawn because the donor needed them.', 'NEW', 5,
     FALSE, 3, 'Block C, Demo Apartments, Velachery, Chennai', NULL,
     'WITHDRAWN', NOW() - INTERVAL 12 DAY);

-- ---------------------------------------------------------------------
-- PICKUP SLOTS offered by donors
-- ---------------------------------------------------------------------
INSERT INTO donation_pickup_slots (slot_id, donation_id, slot_start, slot_end) VALUES
 -- live donations: future windows
 (1,  1, TIMESTAMP(CURDATE() + INTERVAL 1 DAY, '10:00:00'), TIMESTAMP(CURDATE() + INTERVAL 1 DAY, '13:00:00')),
 (2,  1, TIMESTAMP(CURDATE() + INTERVAL 2 DAY, '16:00:00'), TIMESTAMP(CURDATE() + INTERVAL 2 DAY, '19:00:00')),
 (3,  2, TIMESTAMP(CURDATE() + INTERVAL 2 DAY, '17:00:00'), TIMESTAMP(CURDATE() + INTERVAL 2 DAY, '20:00:00')),
 (4,  2, TIMESTAMP(CURDATE() + INTERVAL 3 DAY, '10:00:00'), TIMESTAMP(CURDATE() + INTERVAL 3 DAY, '13:00:00')),
 (5,  3, TIMESTAMP(CURDATE() + INTERVAL 1 DAY, '15:00:00'), TIMESTAMP(CURDATE() + INTERVAL 1 DAY, '18:00:00')),
 (6,  3, TIMESTAMP(CURDATE() + INTERVAL 3 DAY, '11:00:00'), TIMESTAMP(CURDATE() + INTERVAL 3 DAY, '14:00:00')),
 -- donation 4: the used (missed) slot and a still-future slot for recovery
 (7,  4, TIMESTAMP(CURDATE() - INTERVAL 3 DAY, '10:00:00'), TIMESTAMP(CURDATE() - INTERVAL 3 DAY, '13:00:00')),
 (8,  4, TIMESTAMP(CURDATE() + INTERVAL 4 DAY, '10:00:00'), TIMESTAMP(CURDATE() + INTERVAL 4 DAY, '13:00:00')),
 -- history
 (9,  5, TIMESTAMP(CURDATE() - INTERVAL 38 DAY, '10:00:00'), TIMESTAMP(CURDATE() - INTERVAL 38 DAY, '12:00:00')),
 (10, 6, TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '15:00:00'), TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '18:00:00')),
 (11, 7, TIMESTAMP(CURDATE() - INTERVAL 23 DAY, '10:00:00'), TIMESTAMP(CURDATE() - INTERVAL 23 DAY, '13:00:00')),
 (12, 7, TIMESTAMP(CURDATE() - INTERVAL 20 DAY, '10:00:00'), TIMESTAMP(CURDATE() - INTERVAL 20 DAY, '13:00:00')),
 (13, 8, TIMESTAMP(CURDATE() - INTERVAL 16 DAY, '11:00:00'), TIMESTAMP(CURDATE() - INTERVAL 16 DAY, '13:00:00')),
 (14, 9, TIMESTAMP(CURDATE() - INTERVAL 6 DAY,  '16:00:00'), TIMESTAMP(CURDATE() - INTERVAL 6 DAY,  '18:00:00')),
 (15, 10, TIMESTAMP(CURDATE() - INTERVAL 10 DAY, '10:00:00'), TIMESTAMP(CURDATE() - INTERVAL 10 DAY, '12:00:00'));

-- ---------------------------------------------------------------------
-- RECIPIENT NEEDS  (open needs designed for the live demo)
--   School bags: Asha 8 + Bright 7 + Kalvi 5 = 20, and Anbu alone needs 20.
--   So a 20-bag donation can go to Anbu in one piece, and if Anbu fails
--   the other three can share it (8 + 7 + 5).
-- ---------------------------------------------------------------------
INSERT INTO recipient_needs (need_id, ngo_id, category_id, description, quantity_needed, urgency, needed_by, status, created_at) VALUES
 (1, 1, 2, 'School bags for new academic-year students', 8,  'HIGH',   CURDATE() + INTERVAL 14 DAY, 'OPEN', NOW() - INTERVAL 5 DAY),
 (2, 1, 1, 'Notebooks and textbooks for evening classes', 40, 'MEDIUM', CURDATE() + INTERVAL 20 DAY, 'OPEN', NOW() - INTERVAL 4 DAY),
 (3, 2, 2, 'School bags for scholarship students',       7,  'MEDIUM', CURDATE() + INTERVAL 14 DAY, 'OPEN', NOW() - INTERVAL 5 DAY),
 (4, 2, 3, 'Stationery for exam season',                  30, 'LOW',    CURDATE() + INTERVAL 25 DAY, 'OPEN', NOW() - INTERVAL 3 DAY),
 (5, 3, 2, 'School bags for primary section',            5,  'LOW',    CURDATE() + INTERVAL 21 DAY, 'OPEN', NOW() - INTERVAL 6 DAY),
 (6, 3, 4, 'Winter clothes for families',                15, 'HIGH',   CURDATE() + INTERVAL 10 DAY, 'OPEN', NOW() - INTERVAL 2 DAY),
 (7, 4, 2, 'School bags for all residents',              20, 'HIGH',   CURDATE() + INTERVAL 12 DAY, 'OPEN', NOW() - INTERVAL 6 DAY);

-- ---------------------------------------------------------------------
-- HISTORY: pickup plans, requests, assignments, records
-- (inserted directly in their final states; the triggers only police
--  changes and holding requests, so history can be loaded as-is)
-- ---------------------------------------------------------------------
INSERT INTO pickup_plans (plan_id, donation_id, plan_type, pickup_source, pickup_slot_id, status, collection_deadline,
                          proposed_at, approved_at, collected_at, collected_qty, donor_confirmed_at, completed_at, failure_reason) VALUES
 -- plan 1: donation 4, Kalvi never collected
 (1, 4, 'DIRECT', 'DONOR', 7, 'FAILED', TIMESTAMP(CURDATE() - INTERVAL 3 DAY, '13:00:00'),
     NOW() - INTERVAL 6 DAY, NOW() - INTERVAL 5 DAY, NULL, NULL, NULL, NULL, 'NGO did not collect within the agreed window'),
 -- plan 2: donation 5, single NGO success
 (2, 5, 'DIRECT', 'DONOR', 9, 'COMPLETED', TIMESTAMP(CURDATE() - INTERVAL 38 DAY, '12:00:00'),
     NOW() - INTERVAL 39 DAY, NOW() - INTERVAL 38 DAY - INTERVAL 20 HOUR,
     TIMESTAMP(CURDATE() - INTERVAL 38 DAY, '11:10:00'), 25, TIMESTAMP(CURDATE() - INTERVAL 38 DAY, '11:15:00'),
     TIMESTAMP(CURDATE() - INTERVAL 38 DAY, '11:30:00'), NULL),
 -- plan 3: donation 6, volunteer-assisted split
 (3, 6, 'VOLUNTEER_CONSOLIDATED', 'DONOR', 10, 'COMPLETED', TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '18:00:00'),
     NOW() - INTERVAL 31 DAY, NOW() - INTERVAL 31 DAY + INTERVAL 3 HOUR,
     TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '15:20:00'), 30, TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '15:25:00'),
     TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '17:40:00'), NULL),
 -- plan 4: donation 7, Bright failed
 (4, 7, 'DIRECT', 'DONOR', 11, 'FAILED', TIMESTAMP(CURDATE() - INTERVAL 23 DAY, '13:00:00'),
     NOW() - INTERVAL 24 DAY, NOW() - INTERVAL 23 DAY - INTERVAL 20 HOUR, NULL, NULL, NULL, NULL,
     'NGO did not collect within the agreed window'),
 -- plan 5: donation 7, recovery plan to Asha
 (5, 7, 'DIRECT', 'DONOR', 12, 'COMPLETED', TIMESTAMP(CURDATE() - INTERVAL 20 DAY, '13:00:00'),
     NOW() - INTERVAL 22 DAY, NOW() - INTERVAL 21 DAY,
     TIMESTAMP(CURDATE() - INTERVAL 20 DAY, '11:00:00'), 12, TIMESTAMP(CURDATE() - INTERVAL 20 DAY, '11:05:00'),
     TIMESTAMP(CURDATE() - INTERVAL 20 DAY, '11:20:00'), NULL),
 -- plan 6: donation 8, Anbu collected only 8 of 10
 (6, 8, 'DIRECT', 'DONOR', 13, 'COMPLETED', TIMESTAMP(CURDATE() - INTERVAL 16 DAY, '13:00:00'),
     NOW() - INTERVAL 17 DAY, NOW() - INTERVAL 17 DAY + INTERVAL 5 HOUR,
     TIMESTAMP(CURDATE() - INTERVAL 16 DAY, '11:30:00'), 8, TIMESTAMP(CURDATE() - INTERVAL 16 DAY, '11:35:00'),
     TIMESTAMP(CURDATE() - INTERVAL 16 DAY, '11:45:00'), NULL),
 -- plan 7: donation 9, collected, delivery in dispute
 (7, 9, 'DIRECT', 'DONOR', 14, 'COLLECTED', TIMESTAMP(CURDATE() - INTERVAL 6 DAY, '18:00:00'),
     NOW() - INTERVAL 7 DAY, NOW() - INTERVAL 7 DAY + INTERVAL 4 HOUR,
     TIMESTAMP(CURDATE() - INTERVAL 6 DAY, '16:30:00'), 14, TIMESTAMP(CURDATE() - INTERVAL 6 DAY, '16:35:00'),
     NULL, NULL);

INSERT INTO donation_requests (request_id, donation_id, ngo_id, need_id, plan_id, origin, quantity, status,
                               requested_at, ngo_agreed_at, expires_at, responded_at, closed_at, status_reason) VALUES
 (1, 4, 3, NULL, 1, 'NGO_REQUEST', 10, 'COLLECTION_FAILED',
     NOW() - INTERVAL 7 DAY, NOW() - INTERVAL 7 DAY, NOW() - INTERVAL 4 DAY, NOW() - INTERVAL 5 DAY,
     TIMESTAMP(CURDATE() - INTERVAL 3 DAY, '13:05:00'), 'Collection deadline missed'),
 (2, 5, 1, NULL, 2, 'NGO_REQUEST', 25, 'COMPLETED',
     NOW() - INTERVAL 39 DAY, NOW() - INTERVAL 39 DAY, NOW() - INTERVAL 36 DAY, NOW() - INTERVAL 38 DAY - INTERVAL 20 HOUR,
     TIMESTAMP(CURDATE() - INTERVAL 38 DAY, '11:30:00'), NULL),
 (3, 6, 3, NULL, 3, 'NGO_REQUEST', 18, 'COMPLETED',
     NOW() - INTERVAL 31 DAY - INTERVAL 6 HOUR, NOW() - INTERVAL 31 DAY - INTERVAL 6 HOUR, NOW() - INTERVAL 28 DAY, NOW() - INTERVAL 31 DAY + INTERVAL 3 HOUR,
     TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '17:00:00'), NULL),
 (4, 6, 4, NULL, 3, 'NGO_REQUEST', 12, 'COMPLETED',
     NOW() - INTERVAL 31 DAY - INTERVAL 5 HOUR, NOW() - INTERVAL 31 DAY - INTERVAL 5 HOUR, NOW() - INTERVAL 28 DAY, NOW() - INTERVAL 31 DAY + INTERVAL 3 HOUR,
     TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '17:40:00'), NULL),
 (5, 7, 2, NULL, 4, 'NGO_REQUEST', 12, 'COLLECTION_FAILED',
     NOW() - INTERVAL 24 DAY, NOW() - INTERVAL 24 DAY, NOW() - INTERVAL 21 DAY, NOW() - INTERVAL 23 DAY - INTERVAL 20 HOUR,
     TIMESTAMP(CURDATE() - INTERVAL 23 DAY, '13:05:00'), 'Collection deadline missed'),
 (6, 7, 1, NULL, 5, 'RECOVERY_PROPOSAL', 12, 'COMPLETED',
     NOW() - INTERVAL 22 DAY, NOW() - INTERVAL 22 DAY + INTERVAL 2 HOUR, NOW() - INTERVAL 19 DAY, NOW() - INTERVAL 21 DAY,
     TIMESTAMP(CURDATE() - INTERVAL 20 DAY, '11:20:00'), NULL),
 (7, 8, 4, NULL, 6, 'NGO_REQUEST', 10, 'PARTIALLY_DELIVERED',
     NOW() - INTERVAL 17 DAY - INTERVAL 6 HOUR, NOW() - INTERVAL 17 DAY - INTERVAL 6 HOUR, NOW() - INTERVAL 14 DAY, NOW() - INTERVAL 17 DAY + INTERVAL 5 HOUR,
     TIMESTAMP(CURDATE() - INTERVAL 16 DAY, '11:45:00'), 'NGO received 8 of 10 (two boxes were incomplete)'),
 (8, 9, 1, NULL, 7, 'NGO_REQUEST', 14, 'ACCEPTED',
     NOW() - INTERVAL 8 DAY, NOW() - INTERVAL 8 DAY, NOW() - INTERVAL 5 DAY, NOW() - INTERVAL 7 DAY + INTERVAL 4 HOUR,
     NULL, NULL);

INSERT INTO pickup_assignments (assignment_id, plan_id, volunteer_id, status, assigned_at, started_at, completed_at) VALUES
 (1, 3, 1, 'COMPLETED', NOW() - INTERVAL 31 DAY + INTERVAL 3 HOUR,
     TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '15:00:00'), TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '17:40:00'));

INSERT INTO distribution_records (record_id, request_id, handed_over_by, handed_over_qty, handed_over_at,
                                  received_qty, received_at, confirmed_by, status) VALUES
 (1, 2,  3, 25, TIMESTAMP(CURDATE() - INTERVAL 38 DAY, '11:10:00'), 25, TIMESTAMP(CURDATE() - INTERVAL 38 DAY, '11:30:00'), 5, 'CONFIRMED'),
 (2, 3, 10, 18, TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '16:30:00'), 18, TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '17:00:00'), 7, 'CONFIRMED'),
 (3, 4, 10, 12, TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '17:20:00'), 12, TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '17:40:00'), 8, 'CONFIRMED'),
 (4, 6,  2, 12, TIMESTAMP(CURDATE() - INTERVAL 20 DAY, '11:00:00'), 12, TIMESTAMP(CURDATE() - INTERVAL 20 DAY, '11:20:00'), 5, 'CONFIRMED'),
 (5, 7,  3,  8, TIMESTAMP(CURDATE() - INTERVAL 16 DAY, '11:30:00'),  8, TIMESTAMP(CURDATE() - INTERVAL 16 DAY, '11:45:00'), 8, 'CONFIRMED'),
 (6, 8,  2, 14, TIMESTAMP(CURDATE() - INTERVAL 6 DAY,  '16:30:00'), 12, TIMESTAMP(CURDATE() - INTERVAL 6 DAY,  '17:10:00'), 5, 'DISPUTED');

INSERT INTO delivery_disputes (dispute_id, record_id, raised_by, reason, handed_over_qty_seen, received_qty_seen, status, created_at) VALUES
 (1, 6, 5, 'We counted 12 lunch boxes but the donor recorded 14 handed over.', 14, 12, 'OPEN', TIMESTAMP(CURDATE() - INTERVAL 6 DAY, '17:15:00'));

-- ---------------------------------------------------------------------
-- RECOVERY CASES AND ATTEMPTS
-- ---------------------------------------------------------------------
INSERT INTO recovery_cases (case_id, donation_id, trigger_request_id, trigger_reason, quantity_released, status, opened_at, resolved_at) VALUES
 (1, 4, 1, 'COLLECTION_FAILED', 10, 'OPEN',     TIMESTAMP(CURDATE() - INTERVAL 3 DAY,  '13:06:00'), NULL),
 (2, 7, 5, 'COLLECTION_FAILED', 12, 'RESOLVED', TIMESTAMP(CURDATE() - INTERVAL 23 DAY, '13:06:00'), NOW() - INTERVAL 21 DAY),
 (3, 8, 7, 'SHORT_DELIVERY',     2, 'OPEN',     TIMESTAMP(CURDATE() - INTERVAL 16 DAY, '11:46:00'), NULL);

INSERT INTO recovery_attempts (attempt_id, case_id, attempt_no, triggered_by, outcome, quantity_to_place,
                               candidates_evaluated, proposed_plan_id, ranking_details, attempted_at) VALUES
 (1, 1, 1, 'FAILURE_EVENT',     'NO_MATCH',      10, 0, NULL, JSON_ARRAY(), TIMESTAMP(CURDATE() - INTERVAL 3 DAY, '13:06:30')),
 (2, 1, 2, 'SCHEDULED_RECHECK', 'NO_MATCH',      10, 0, NULL, JSON_ARRAY(), NOW() - INTERVAL 1 DAY),
 (3, 2, 1, 'FAILURE_EVENT',     'PLAN_PROPOSED', 12, 1, 5,
     JSON_ARRAY(JSON_OBJECT('ngo_id', 1, 'org', 'Asha Learning Centre', 'score', 82, 'offered_quantity', 12,
                            'why', 'needs stationery, same service area, fits whole donation')),
     TIMESTAMP(CURDATE() - INTERVAL 23 DAY, '13:07:00')),
 (4, 3, 1, 'FAILURE_EVENT',     'NO_MATCH',       2, 0, NULL, JSON_ARRAY(), TIMESTAMP(CURDATE() - INTERVAL 16 DAY, '11:46:30'));

-- ---------------------------------------------------------------------
-- DONATION EVENTS (audit trail / timelines)
-- ---------------------------------------------------------------------
INSERT INTO donation_events (donation_id, request_id, plan_id, event_type, actor_user_id, from_status, to_status, quantity, details, event_key, occurred_at) VALUES
 -- live donations
 (1, NULL, NULL, 'DONATION_CREATED', 2, NULL, 'AVAILABLE', 20, NULL, NULL, NOW() - INTERVAL 2 HOUR),
 (2, NULL, NULL, 'DONATION_CREATED', 3, NULL, 'AVAILABLE', 40, NULL, NULL, NOW() - INTERVAL 3 HOUR),
 (3, NULL, NULL, 'DONATION_CREATED', 4, NULL, 'AVAILABLE', 15, NULL, NULL, NOW() - INTERVAL 5 HOUR),
 -- donation 4: failed collection with no immediate match
 (4, NULL, NULL, 'DONATION_CREATED',     4,    NULL,        'AVAILABLE',        10, NULL, NULL, NOW() - INTERVAL 9 DAY),
 (4, 1,    NULL, 'REQUEST_CREATED',      7,    NULL,        'PENDING',          10, NULL, NULL, NOW() - INTERVAL 7 DAY),
 (4, 1,    1,    'REQUEST_ACCEPTED',     4,    'PENDING',   'ACCEPTED',         10, NULL, NULL, NOW() - INTERVAL 5 DAY),
 (4, 1,    1,    'PLAN_APPROVED',        4,    'PROPOSED',  'APPROVED',         10, NULL, NULL, NOW() - INTERVAL 5 DAY),
 (4, 1,    1,    'COLLECTION_FAILED',    NULL, 'ACCEPTED',  'COLLECTION_FAILED',10, JSON_OBJECT('reason','deadline missed'), 'COLLECTION_FAILED:REQ:1', TIMESTAMP(CURDATE() - INTERVAL 3 DAY, '13:05:00')),
 (4, 1,    NULL, 'RESERVATION_RELEASED', NULL, NULL,        NULL,               10, NULL, 'RELEASE:REQ:1', TIMESTAMP(CURDATE() - INTERVAL 3 DAY, '13:05:01')),
 (4, 1,    NULL, 'RECOVERY_OPENED',      NULL, 'ACCEPTED',  'RECOVERY_PENDING', 10, JSON_OBJECT('case_id',1), 'RECOVERY_OPENED:REQ:1', TIMESTAMP(CURDATE() - INTERVAL 3 DAY, '13:06:00')),
 (4, NULL, NULL, 'RECOVERY_NO_MATCH',    NULL, NULL,        NULL,               10, JSON_OBJECT('case_id',1,'attempt_no',1), 'RECOVERY_ATTEMPT:CASE:1:1', TIMESTAMP(CURDATE() - INTERVAL 3 DAY, '13:06:30')),
 (4, NULL, NULL, 'RECOVERY_NO_MATCH',    NULL, NULL,        NULL,               10, JSON_OBJECT('case_id',1,'attempt_no',2), 'RECOVERY_ATTEMPT:CASE:1:2', NOW() - INTERVAL 1 DAY),
 -- donation 5: single NGO success
 (5, NULL, NULL, 'DONATION_CREATED',   3, NULL,      'AVAILABLE', 25, NULL, NULL, NOW() - INTERVAL 40 DAY),
 (5, 2,    NULL, 'REQUEST_CREATED',    5, NULL,      'PENDING',   25, NULL, NULL, NOW() - INTERVAL 39 DAY),
 (5, 2,    2,    'REQUEST_ACCEPTED',   3, 'PENDING', 'ACCEPTED',  25, NULL, NULL, NOW() - INTERVAL 38 DAY - INTERVAL 20 HOUR),
 (5, 2,    2,    'DELIVERY_RECORDED',  3, NULL,      NULL,        25, NULL, NULL, TIMESTAMP(CURDATE() - INTERVAL 38 DAY, '11:10:00')),
 (5, 2,    2,    'DELIVERY_CONFIRMED', 5, NULL,      NULL,        25, NULL, NULL, TIMESTAMP(CURDATE() - INTERVAL 38 DAY, '11:30:00')),
 (5, NULL, NULL, 'DONATION_FULLY_DISTRIBUTED', NULL, 'COLLECTED', 'FULLY_DISTRIBUTED', 25, NULL, 'FULLY_DISTRIBUTED:DON:5', TIMESTAMP(CURDATE() - INTERVAL 38 DAY, '11:30:01')),
 -- donation 6: split via one volunteer
 (6, NULL, NULL, 'DONATION_CREATED',   4, NULL,      'AVAILABLE', 30, NULL, NULL, NOW() - INTERVAL 32 DAY),
 (6, 3,    NULL, 'REQUEST_CREATED',    7, NULL,      'PENDING',   18, NULL, NULL, NOW() - INTERVAL 31 DAY - INTERVAL 6 HOUR),
 (6, 4,    NULL, 'REQUEST_CREATED',    8, NULL,      'PENDING',   12, NULL, NULL, NOW() - INTERVAL 31 DAY - INTERVAL 5 HOUR),
 (6, NULL, 3,    'PLAN_PROPOSED',      NULL, NULL,   'PROPOSED',  30, JSON_OBJECT('type','VOLUNTEER_CONSOLIDATED'), NULL, NOW() - INTERVAL 31 DAY),
 (6, NULL, 3,    'PLAN_APPROVED',      4, 'PROPOSED','APPROVED',  30, NULL, NULL, NOW() - INTERVAL 31 DAY + INTERVAL 3 HOUR),
 (6, NULL, 3,    'VOLUNTEER_ASSIGNED', NULL, NULL,   NULL,        NULL, JSON_OBJECT('volunteer_id',1), NULL, NOW() - INTERVAL 31 DAY + INTERVAL 3 HOUR),
 (6, NULL, 3,    'PICKUP_CONFIRMED_BY_VOLUNTEER', 10, NULL, NULL, 30, NULL, NULL, TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '15:20:00')),
 (6, NULL, 3,    'PICKUP_CONFIRMED_BY_DONOR',     4,  NULL, NULL, 30, NULL, NULL, TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '15:25:00')),
 (6, 3,    3,    'DELIVERY_CONFIRMED', 7, NULL,      NULL,        18, NULL, NULL, TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '17:00:00')),
 (6, 4,    3,    'DELIVERY_CONFIRMED', 8, NULL,      NULL,        12, NULL, NULL, TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '17:40:00')),
 (6, NULL, NULL, 'DONATION_FULLY_DISTRIBUTED', NULL, 'PARTIALLY_DISTRIBUTED', 'FULLY_DISTRIBUTED', 30, NULL, 'FULLY_DISTRIBUTED:DON:6', TIMESTAMP(CURDATE() - INTERVAL 30 DAY, '17:40:01')),
 -- donation 7: failure -> recovery -> success
 (7, NULL, NULL, 'DONATION_CREATED',   2, NULL,      'AVAILABLE', 12, NULL, NULL, NOW() - INTERVAL 25 DAY),
 (7, 5,    NULL, 'REQUEST_CREATED',    6, NULL,      'PENDING',   12, NULL, NULL, NOW() - INTERVAL 24 DAY),
 (7, 5,    4,    'REQUEST_ACCEPTED',   2, 'PENDING', 'ACCEPTED',  12, NULL, NULL, NOW() - INTERVAL 23 DAY - INTERVAL 20 HOUR),
 (7, 5,    4,    'COLLECTION_FAILED',  NULL, 'ACCEPTED', 'COLLECTION_FAILED', 12, NULL, 'COLLECTION_FAILED:REQ:5', TIMESTAMP(CURDATE() - INTERVAL 23 DAY, '13:05:00')),
 (7, 5,    NULL, 'RESERVATION_RELEASED', NULL, NULL,   NULL,      12, NULL, 'RELEASE:REQ:5', TIMESTAMP(CURDATE() - INTERVAL 23 DAY, '13:05:01')),
 (7, 5,    NULL, 'RECOVERY_OPENED',    NULL, 'ACCEPTED', 'RECOVERY_PENDING', 12, JSON_OBJECT('case_id',2), 'RECOVERY_OPENED:REQ:5', TIMESTAMP(CURDATE() - INTERVAL 23 DAY, '13:06:00')),
 (7, 6,    5,    'PLAN_PROPOSED',      NULL, NULL,   'PROPOSED',  12, JSON_OBJECT('case_id',2,'attempt_no',1), 'RECOVERY_ATTEMPT:CASE:2:1', TIMESTAMP(CURDATE() - INTERVAL 23 DAY, '13:07:00')),
 (7, 6,    5,    'REQUEST_ACCEPTED',   2, 'PENDING', 'ACCEPTED',  12, NULL, NULL, NOW() - INTERVAL 21 DAY),
 (7, 6,    5,    'DELIVERY_RECORDED',  2, NULL,      NULL,        12, NULL, NULL, TIMESTAMP(CURDATE() - INTERVAL 20 DAY, '11:00:00')),
 (7, 6,    5,    'DELIVERY_CONFIRMED', 5, NULL,      NULL,        12, NULL, NULL, TIMESTAMP(CURDATE() - INTERVAL 20 DAY, '11:20:00')),
 (7, NULL, NULL, 'RECOVERY_RESOLVED',  NULL, NULL,   NULL,        12, JSON_OBJECT('case_id',2), 'RECOVERY_RESOLVED:CASE:2', TIMESTAMP(CURDATE() - INTERVAL 20 DAY, '11:20:01')),
 (7, NULL, NULL, 'DONATION_FULLY_DISTRIBUTED', NULL, 'COLLECTED', 'FULLY_DISTRIBUTED', 12, NULL, 'FULLY_DISTRIBUTED:DON:7', TIMESTAMP(CURDATE() - INTERVAL 20 DAY, '11:20:02')),
 -- donation 8: short delivery
 (8, NULL, NULL, 'DONATION_CREATED',   3, NULL,      'AVAILABLE', 10, NULL, NULL, NOW() - INTERVAL 18 DAY),
 (8, 7,    NULL, 'REQUEST_CREATED',    8, NULL,      'PENDING',   10, NULL, NULL, NOW() - INTERVAL 17 DAY - INTERVAL 6 HOUR),
 (8, 7,    6,    'REQUEST_ACCEPTED',   3, 'PENDING', 'ACCEPTED',  10, NULL, NULL, NOW() - INTERVAL 17 DAY + INTERVAL 5 HOUR),
 (8, 7,    6,    'DELIVERY_CONFIRMED', 8, NULL,      NULL,         8, JSON_OBJECT('planned',10,'received',8), NULL, TIMESTAMP(CURDATE() - INTERVAL 16 DAY, '11:45:00')),
 (8, 7,    NULL, 'RECOVERY_OPENED',    NULL, 'PARTIALLY_DISTRIBUTED', 'RECOVERY_PENDING', 2, JSON_OBJECT('case_id',3,'reason','SHORT_DELIVERY'), 'RECOVERY_OPENED:REQ:7', TIMESTAMP(CURDATE() - INTERVAL 16 DAY, '11:46:00')),
 (8, NULL, NULL, 'RECOVERY_NO_MATCH',  NULL, NULL,   NULL,         2, JSON_OBJECT('case_id',3,'attempt_no',1), 'RECOVERY_ATTEMPT:CASE:3:1', TIMESTAMP(CURDATE() - INTERVAL 16 DAY, '11:46:30')),
 -- donation 9: dispute
 (9, NULL, NULL, 'DONATION_CREATED',   2, NULL,      'AVAILABLE', 14, NULL, NULL, NOW() - INTERVAL 8 DAY),
 (9, 8,    NULL, 'REQUEST_CREATED',    5, NULL,      'PENDING',   14, NULL, NULL, NOW() - INTERVAL 8 DAY),
 (9, 8,    7,    'REQUEST_ACCEPTED',   2, 'PENDING', 'ACCEPTED',  14, NULL, NULL, NOW() - INTERVAL 7 DAY + INTERVAL 4 HOUR),
 (9, 8,    7,    'DELIVERY_RECORDED',  2, NULL,      NULL,        14, NULL, NULL, TIMESTAMP(CURDATE() - INTERVAL 6 DAY, '16:30:00')),
 (9, 8,    7,    'DELIVERY_DISPUTED',  5, NULL,      NULL,        12, JSON_OBJECT('handed_over',14,'received',12), NULL, TIMESTAMP(CURDATE() - INTERVAL 6 DAY, '17:15:00')),
 -- donation 10: withdrawn
 (10, NULL, NULL, 'DONATION_CREATED',   3, NULL,      'AVAILABLE', 5, NULL, NULL, NOW() - INTERVAL 12 DAY),
 (10, NULL, NULL, 'DONATION_WITHDRAWN', 3, 'AVAILABLE','WITHDRAWN', 5, NULL, NULL, NOW() - INTERVAL 11 DAY);

-- ---------------------------------------------------------------------
-- NOTIFICATIONS
-- ---------------------------------------------------------------------
INSERT INTO notifications (user_id, donation_id, type, title, message, is_read, created_at) VALUES
 (1, NULL, 'APPROVAL_NEEDED',  'NGO awaiting approval',        'New Horizon Society has registered and needs approval.', FALSE, NOW() - INTERVAL 1 DAY),
 (1, NULL, 'APPROVAL_NEEDED',  'Volunteer awaiting approval',  'Ramesh Babu has registered as a volunteer.',             FALSE, NOW() - INTERVAL 2 DAY),
 (1, 9,    'DISPUTE_OPENED',   'Delivery dispute',             'Asha Learning Centre reports 12 lunch boxes received; donor recorded 14.', FALSE, TIMESTAMP(CURDATE() - INTERVAL 6 DAY, '17:15:00')),
 (4, 4,    'RECOVERY_PENDING', 'Still looking for a new recipient', 'Kalvi Care Foundation did not collect your 10 kitchen kits. We are searching for another NGO and your donation stays active.', FALSE, TIMESTAMP(CURDATE() - INTERVAL 3 DAY, '13:06:00')),
 (4, 4,    'RECOVERY_PENDING', 'Still searching',              'No NGO currently needs kitchen kits. We will check again whenever a new need is posted.', TRUE, NOW() - INTERVAL 1 DAY),
 (2, 1,    'DONATION_LISTED',  'Your donation is live',        'Your 20 school bags are now visible to matching NGOs.',  FALSE, NOW() - INTERVAL 2 HOUR),
 (3, 8,    'RECOVERY_PENDING', 'Leftover items',               '2 board games from your donation are still available for another NGO.', TRUE, TIMESTAMP(CURDATE() - INTERVAL 16 DAY, '11:46:00'));

-- End of 02_sample_data.sql
