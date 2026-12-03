-- =====================================================================
--  LoopBack: sql/03_reports.sql
--  Dashboard and report queries. They show JOINs, aggregates (GROUP BY,
--  HAVING), subqueries, EXISTS / NOT EXISTS, window functions, CASE and
--  views. The Java repositories will reuse most of them.
--
--  HOW TO RUN IN WORKBENCH: click inside ONE query and press
--  Ctrl+Enter (runs just that statement). Do not press the big
--  lightning bolt, or you will get 20 result tabs.
-- =====================================================================
USE loopback;

-- ---------------------------------------------------------------------
-- R1  Donation listing with live quantities (view + JOIN).
--     Filters: category and status. Used by the "Donation listings" page.
-- ---------------------------------------------------------------------
SELECT donation_id, item_name, category_name, area_name, status,
       total_quantity, held_quantity, delivered_quantity, available_quantity,
       IF(allow_split, 'Split allowed', 'Single NGO') AS mode
FROM v_donation_overview
WHERE status NOT IN ('WITHDRAWN', 'FULLY_DISTRIBUTED')
  -- AND category_name = 'School Bags'          -- category filter
  -- AND status = 'AVAILABLE'                   -- status filter
ORDER BY created_at DESC;

-- ---------------------------------------------------------------------
-- R2  Admin dashboard: headline statistics (aggregates + subqueries).
-- ---------------------------------------------------------------------
SELECT
    (SELECT COUNT(*) FROM donations)                                          AS total_donations,
    (SELECT COUNT(*) FROM donations WHERE status = 'FULLY_DISTRIBUTED')       AS fully_distributed,
    (SELECT COUNT(*) FROM donations WHERE status = 'RECOVERY_PENDING')        AS in_recovery,
    (SELECT SUM(total_quantity) FROM donations WHERE status <> 'WITHDRAWN')   AS items_offered,
    (SELECT COALESCE(SUM(delivered_quantity), 0) FROM v_donation_quantities)  AS items_delivered,
    (SELECT COUNT(*) FROM recovery_cases)                                     AS recovery_cases,
    (SELECT COUNT(*) FROM recovery_cases WHERE status = 'RESOLVED')           AS recovery_resolved,
    (SELECT COUNT(*) FROM users WHERE status = 'PENDING')                     AS accounts_awaiting_approval,
    (SELECT COUNT(*) FROM delivery_disputes WHERE status = 'OPEN')            AS open_disputes;

-- ---------------------------------------------------------------------
-- R3  Donations by category and status (GROUP BY + conditional counts).
-- ---------------------------------------------------------------------
SELECT c.category_name,
       COUNT(d.donation_id)                                        AS donations,
       SUM(d.status = 'AVAILABLE')                                 AS available,
       SUM(d.status IN ('REQUESTED','ACCEPTED','COLLECTION_SCHEDULED')) AS in_progress,
       SUM(d.status = 'RECOVERY_PENDING')                          AS recovery_pending,
       SUM(d.status = 'FULLY_DISTRIBUTED')                         AS fully_distributed,
       COALESCE(SUM(d.total_quantity), 0)                          AS items_offered,
       COALESCE(SUM(q.delivered_quantity), 0)                      AS items_delivered
FROM categories c
LEFT JOIN donations d             ON d.category_id = c.category_id
LEFT JOIN v_donation_quantities q ON q.donation_id = d.donation_id
GROUP BY c.category_id, c.category_name
ORDER BY items_offered DESC;

-- ---------------------------------------------------------------------
-- R4  Recovery effectiveness: how many failures were saved?
-- ---------------------------------------------------------------------
SELECT rc.trigger_reason,
       COUNT(*)                                                   AS cases,
       SUM(rc.status = 'RESOLVED')                                AS recovered,
       SUM(rc.status IN ('OPEN','PLAN_PROPOSED'))                 AS still_open,
       ROUND(100 * SUM(rc.status = 'RESOLVED') / COUNT(*), 1)     AS recovery_rate_pct,
       ROUND(AVG(TIMESTAMPDIFF(HOUR, rc.opened_at, rc.resolved_at)), 1) AS avg_hours_to_resolve
FROM recovery_cases rc
GROUP BY rc.trigger_reason;

-- Cases that still need work, with how many times the engine already tried.
SELECT * FROM v_open_recovery_cases ORDER BY opened_at;

-- ---------------------------------------------------------------------
-- R5  NGO scoreboard: items received and collection reliability
--     (JOIN, GROUP BY, HAVING, window function RANK).
-- ---------------------------------------------------------------------
SELECT RANK() OVER (ORDER BY COALESCE(SUM(dr.received_qty), 0) DESC) AS position,
       n.org_name,
       COALESCE(SUM(dr.received_qty), 0)                              AS items_received,
       SUM(r.status IN ('COMPLETED','PARTIALLY_DELIVERED'))           AS successful_requests,
       SUM(r.status = 'COLLECTION_FAILED')                            AS failed_collections,
       ROUND(100 * SUM(r.status IN ('COMPLETED','PARTIALLY_DELIVERED'))
             / NULLIF(SUM(r.status IN ('COMPLETED','PARTIALLY_DELIVERED','COLLECTION_FAILED')), 0), 0) AS reliability_pct
FROM ngo_profiles n
JOIN users u                          ON u.user_id = n.user_id AND u.status = 'ACTIVE'
LEFT JOIN donation_requests r         ON r.ngo_id = n.ngo_id
LEFT JOIN distribution_records dr     ON dr.request_id = r.request_id AND dr.status = 'CONFIRMED'
GROUP BY n.ngo_id, n.org_name
ORDER BY position, n.org_name;

-- NGOs that failed at least one collection (HAVING).
SELECT n.org_name, COUNT(*) AS failed_collections
FROM donation_requests r
JOIN ngo_profiles n ON n.ngo_id = r.ngo_id
WHERE r.status = 'COLLECTION_FAILED'
GROUP BY n.ngo_id, n.org_name
HAVING COUNT(*) >= 1;

-- ---------------------------------------------------------------------
-- R6  Open needs that are not yet covered (view + JOIN), most urgent first.
-- ---------------------------------------------------------------------
SELECT n.org_name, c.category_name, b.quantity_needed, b.committed_quantity, b.remaining_quantity,
       b.urgency, b.needed_by
FROM v_need_balance b
JOIN ngo_profiles n ON n.ngo_id = b.ngo_id
JOIN categories c   ON c.category_id = b.category_id
WHERE b.status = 'OPEN' AND b.remaining_quantity > 0 AND b.needed_by >= CURDATE()
ORDER BY FIELD(b.urgency, 'HIGH', 'MEDIUM', 'LOW'), b.needed_by;

-- Active NGOs with NO open need at all (NOT EXISTS subquery).
SELECT n.org_name
FROM ngo_profiles n
JOIN users u ON u.user_id = n.user_id AND u.status = 'ACTIVE'
WHERE NOT EXISTS (SELECT 1 FROM recipient_needs rn WHERE rn.ngo_id = n.ngo_id AND rn.status = 'OPEN');

-- ---------------------------------------------------------------------
-- R7  MATCHING PREVIEW (SQL half of the matching engine; Java adds
--     scoring weights, quantity fit and pickup compatibility on top).
--     Hard filters: category match, open + unexpired need with something
--     still uncovered, NGO approved, NGO did NOT already fail on this
--     donation, NGO covers the donor's area or zone.
--     Change @donation_id to try other donations.
-- ---------------------------------------------------------------------
SET @donation_id = 1;

SELECT n.ngo_id, n.org_name, nb.need_id, nb.urgency, nb.remaining_quantity AS ngo_still_needs,
       CASE
         WHEN EXISTS (SELECT 1 FROM ngo_service_areas s WHERE s.ngo_id = n.ngo_id AND s.area_id = d.area_id) THEN 30
         WHEN EXISTS (SELECT 1 FROM ngo_service_areas s JOIN areas sa ON sa.area_id = s.area_id
                       WHERE s.ngo_id = n.ngo_id AND sa.zone = a.zone) THEN 15
         ELSE 0 END AS location_points,
       CASE nb.urgency WHEN 'HIGH' THEN 25 WHEN 'MEDIUM' THEN 15 ELSE 5 END AS urgency_points
FROM donations d
JOIN v_donation_quantities q ON q.donation_id = d.donation_id
JOIN areas a                 ON a.area_id = d.area_id
JOIN v_need_balance nb       ON nb.category_id = d.category_id AND nb.status = 'OPEN'
                            AND nb.remaining_quantity > 0 AND nb.needed_by >= CURDATE()
JOIN ngo_profiles n          ON n.ngo_id = nb.ngo_id
JOIN users u                 ON u.user_id = n.user_id AND u.status = 'ACTIVE'
WHERE d.donation_id = @donation_id
  AND NOT EXISTS (SELECT 1 FROM donation_requests fr
                   WHERE fr.donation_id = d.donation_id AND fr.ngo_id = n.ngo_id
                     AND fr.status IN ('COLLECTION_FAILED','EXPIRED','REJECTED','CANCELLED'))
HAVING location_points > 0
ORDER BY (location_points + urgency_points) DESC;

-- ---------------------------------------------------------------------
-- R8  Scheduler scans (these queries are what the indexes are for).
-- ---------------------------------------------------------------------
-- (a) PENDING requests whose decision deadline has passed -> expire them.
SELECT request_id, donation_id, ngo_id, quantity, expires_at
FROM donation_requests
WHERE status = 'PENDING' AND expires_at < NOW();

-- (b) APPROVED plans whose collection deadline has passed -> mark FAILED, start recovery.
SELECT plan_id, donation_id, plan_type, collection_deadline
FROM pickup_plans
WHERE status = 'APPROVED' AND collected_at IS NULL AND collection_deadline < NOW();

-- (c) Open recovery cases that should be re-checked.
SELECT case_id, donation_id, attempts_made, hours_open
FROM v_open_recovery_cases
WHERE status = 'OPEN';

-- ---------------------------------------------------------------------
-- R9  Volunteer workload (LEFT JOIN so idle volunteers still appear).
-- ---------------------------------------------------------------------
SELECT u.full_name AS volunteer, v.vehicle_type, v.capacity_items,
       COALESCE(SUM(pa.status IN ('ASSIGNED','IN_PROGRESS')), 0) AS active_tasks,
       COALESCE(SUM(pa.status = 'COMPLETED'), 0)                 AS completed_tasks
FROM volunteer_profiles v
JOIN users u                    ON u.user_id = v.user_id
LEFT JOIN pickup_assignments pa ON pa.volunteer_id = v.volunteer_id
WHERE u.status = 'ACTIVE'
GROUP BY v.volunteer_id, u.full_name, v.vehicle_type, v.capacity_items;

-- ---------------------------------------------------------------------
-- R10 Recovery status timeline for ONE donation (the UI timeline).
-- ---------------------------------------------------------------------
SET @timeline_donation = 7;

SELECT e.occurred_at, e.event_type, COALESCE(u.full_name, 'System') AS actor,
       e.from_status, e.to_status, e.quantity
FROM donation_events e
LEFT JOIN users u ON u.user_id = e.actor_user_id
WHERE e.donation_id = @timeline_donation
ORDER BY e.occurred_at, e.event_id;

-- ---------------------------------------------------------------------
-- R11 Disputes the admin has to investigate.
-- ---------------------------------------------------------------------
SELECT dd.dispute_id, d.item_name, n.org_name,
       dd.handed_over_qty_seen AS donor_says, dd.received_qty_seen AS ngo_says,
       ABS(dd.handed_over_qty_seen - dd.received_qty_seen) AS difference,
       dd.reason, dd.created_at
FROM delivery_disputes dd
JOIN distribution_records dr ON dr.record_id = dd.record_id
JOIN donation_requests r     ON r.request_id = dr.request_id
JOIN donations d             ON d.donation_id = r.donation_id
JOIN ngo_profiles n          ON n.ngo_id = r.ngo_id
WHERE dd.status = 'OPEN';

-- ---------------------------------------------------------------------
-- R12 Monthly trend of delivered items (date functions + GROUP BY).
-- ---------------------------------------------------------------------
SELECT DATE_FORMAT(dr.received_at, '%Y-%m') AS month,
       COUNT(*)                              AS deliveries,
       SUM(dr.received_qty)                  AS items_delivered
FROM distribution_records dr
WHERE dr.status = 'CONFIRMED'
GROUP BY DATE_FORMAT(dr.received_at, '%Y-%m')
ORDER BY month;

-- ---------------------------------------------------------------------
-- R13 DATA-CONSISTENCY AUDIT. Every query here should return ZERO rows.
--     Run after any bulk change; the same checks are used in the tests.
-- ---------------------------------------------------------------------
-- (a) Never over-allocated: held + delivered must not exceed the total.
SELECT donation_id, total_quantity, held_quantity, delivered_quantity
FROM v_donation_quantities
WHERE held_quantity + delivered_quantity > total_quantity;

-- (b) FULLY_DISTRIBUTED donations must be fully delivered.
SELECT o.donation_id, o.total_quantity, o.delivered_quantity
FROM v_donation_overview o
WHERE o.status = 'FULLY_DISTRIBUTED' AND o.delivered_quantity <> o.total_quantity;

-- (c) Finished requests must not still be counted as holding quantity,
--     and every ACCEPTED request must belong to a plan.
SELECT request_id FROM donation_requests WHERE status = 'ACCEPTED' AND plan_id IS NULL;

-- (d) Records marked CONFIRMED must agree on quantity (unless admin resolved).
SELECT dr.record_id
FROM distribution_records dr
WHERE dr.status = 'CONFIRMED' AND dr.received_qty <> dr.handed_over_qty
  AND NOT EXISTS (SELECT 1 FROM delivery_disputes dd WHERE dd.record_id = dr.record_id AND dd.status = 'RESOLVED');

-- (e) Every failed request must have exactly one recovery case.
SELECT r.request_id
FROM donation_requests r
LEFT JOIN recovery_cases rc ON rc.trigger_request_id = r.request_id
WHERE r.status = 'COLLECTION_FAILED' AND rc.case_id IS NULL;

-- End of 03_reports.sql
