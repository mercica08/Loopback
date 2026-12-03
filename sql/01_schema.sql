-- =====================================================================
--  LoopBack: Smart Donation Recovery and Redistribution System
--  File    : sql/01_schema.sql
--  Purpose : Creates the database, all tables, constraints, indexes,
--            views, stored function and triggers, plus reference data.
--  Needs   : MySQL 8.0.16 or newer (earlier versions ignore CHECK).
--  WARNING : This script DROPS and re-creates the `loopback` database.
--            Everything inside it is deleted. Run it only when you want
--            a clean start.
--
--  HOW TO READ THIS FILE (beginner note)
--  -------------------------------------
--  1. TABLES hold the facts (who donated what, who requested it ...).
--  2. CONSTRAINTS (PRIMARY KEY, FOREIGN KEY, UNIQUE, CHECK, NOT NULL)
--     are rules the database itself enforces, even if a bug exists in
--     the Java code.
--  3. VIEWS are saved SELECT queries. We use one view to calculate
--     quantities so the formula exists in exactly ONE place.
--  4. TRIGGERS are small programs that run automatically before an
--     INSERT/UPDATE. We use them as a last line of defence for rules a
--     CHECK cannot express (e.g. "never over-allocate a donation").
--
--  QUANTITY MODEL (decision D1 - memorise this, it is the heart of the DB)
--  -----------------------------------------------------------------------
--      total_quantity     : stored on donations. The only stored number.
--      held_quantity      : SUM(quantity) of requests that are PENDING or
--                           ACCEPTED. "Promised, not yet handed over".
--      delivered_quantity : SUM(received_qty) of CONFIRMED distribution
--                           records. "Really reached an NGO".
--      remaining_stock    : total - delivered      (still physically with
--                           the donor or the volunteer)
--      available_quantity : total - held - delivered (can still be offered)
--  Held and delivered are NEVER stored on the donation row, so they can
--  never drift out of sync. When a request expires, its status changes and
--  it simply stops being counted: the quantity is "released" automatically.
-- =====================================================================

DROP DATABASE IF EXISTS loopback;
CREATE DATABASE loopback
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;
USE loopback;

-- ---------------------------------------------------------------------
-- 1. USERS  (supertype: every account, whatever its role)
--    Role-specific data lives in ngo_profiles / volunteer_profiles so that
--    no column is NULL just because "this user is not an NGO" (3NF).
-- ---------------------------------------------------------------------
CREATE TABLE users (
    user_id        INT UNSIGNED NOT NULL AUTO_INCREMENT,
    email          VARCHAR(190) NOT NULL,
    password_hash  VARCHAR(100) NOT NULL COMMENT 'BCrypt hash, never the plain password',
    full_name      VARCHAR(100) NOT NULL,
    phone          VARCHAR(20)  NULL,
    role           ENUM('DONOR','NGO','VOLUNTEER','ADMIN') NOT NULL,
    status         ENUM('PENDING','ACTIVE','SUSPENDED','REJECTED') NOT NULL DEFAULT 'PENDING',
    is_demo        BOOLEAN      NOT NULL DEFAULT FALSE COMMENT 'TRUE = sample account; UI shows a DEMO badge',
    approved_by    INT UNSIGNED NULL COMMENT 'admin who approved an NGO/volunteer',
    approved_at    DATETIME     NULL,
    created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id),
    UNIQUE KEY uq_users_email (email),
    -- (user_id, role) is unique so profile tables can point at it and
    -- guarantee "an NGO profile belongs to a user whose role is NGO".
    UNIQUE KEY uq_users_id_role (user_id, role),
    KEY idx_users_role_status (role, status),
    CONSTRAINT fk_users_approved_by FOREIGN KEY (approved_by) REFERENCES users (user_id),
    CONSTRAINT chk_users_email CHECK (email LIKE '%_@_%.__%'),
    CONSTRAINT chk_users_approval CHECK ((approved_by IS NULL) = (approved_at IS NULL))
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 2. REFERENCE TABLES: areas and categories
--    `zone` is a coarse grouping so we can say "same area" (strong match)
--    or "same zone" (weaker match) without any maps API (decision D6).
-- ---------------------------------------------------------------------
CREATE TABLE areas (
    area_id    SMALLINT UNSIGNED NOT NULL AUTO_INCREMENT,
    area_name  VARCHAR(80) NOT NULL,
    zone       VARCHAR(40) NOT NULL,
    city       VARCHAR(60) NOT NULL DEFAULT 'Chennai',
    PRIMARY KEY (area_id),
    UNIQUE KEY uq_areas_name (area_name, city),
    KEY idx_areas_zone (zone)
) ENGINE=InnoDB;

CREATE TABLE categories (
    category_id    TINYINT UNSIGNED NOT NULL AUTO_INCREMENT,
    category_name  VARCHAR(60)  NOT NULL,
    description    VARCHAR(255) NULL,
    is_accepted    BOOLEAN NOT NULL DEFAULT TRUE COMMENT 'FALSE hides a category without deleting history',
    PRIMARY KEY (category_id),
    UNIQUE KEY uq_categories_name (category_name)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 3. NGO PROFILE and its multi-valued attributes
--    "Service areas" and "availability" are lists, so they get their own
--    tables (First Normal Form: one value per column).
-- ---------------------------------------------------------------------
CREATE TABLE ngo_profiles (
    ngo_id           INT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id          INT UNSIGNED NOT NULL,
    user_role        ENUM('DONOR','NGO','VOLUNTEER','ADMIN') NOT NULL DEFAULT 'NGO',
    org_name         VARCHAR(150) NOT NULL,
    registration_no  VARCHAR(50)  NULL,
    address          VARCHAR(255) NOT NULL,
    home_area_id     SMALLINT UNSIGNED NOT NULL,
    contact_person   VARCHAR(100) NOT NULL,
    description      TEXT NULL,
    created_at       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (ngo_id),
    UNIQUE KEY uq_ngo_user (user_id),
    UNIQUE KEY uq_ngo_registration (registration_no),
    UNIQUE KEY uq_ngo_id_user (ngo_id, user_id),
    CONSTRAINT fk_ngo_user FOREIGN KEY (user_id, user_role) REFERENCES users (user_id, role),
    CONSTRAINT fk_ngo_home_area FOREIGN KEY (home_area_id) REFERENCES areas (area_id),
    CONSTRAINT chk_ngo_role CHECK (user_role = 'NGO')
) ENGINE=InnoDB;

CREATE TABLE ngo_service_areas (
    ngo_id   INT UNSIGNED NOT NULL,
    area_id  SMALLINT UNSIGNED NOT NULL,
    PRIMARY KEY (ngo_id, area_id),
    CONSTRAINT fk_nsa_ngo  FOREIGN KEY (ngo_id)  REFERENCES ngo_profiles (ngo_id) ON DELETE CASCADE,
    CONSTRAINT fk_nsa_area FOREIGN KEY (area_id) REFERENCES areas (area_id)
) ENGINE=InnoDB;

-- Weekly recurring collection windows. weekday follows ISO: 1=Mon ... 7=Sun.
CREATE TABLE ngo_availability (
    ngo_id      INT UNSIGNED NOT NULL,
    weekday     TINYINT UNSIGNED NOT NULL,
    start_time  TIME NOT NULL,
    end_time    TIME NOT NULL,
    PRIMARY KEY (ngo_id, weekday, start_time),
    CONSTRAINT fk_nav_ngo FOREIGN KEY (ngo_id) REFERENCES ngo_profiles (ngo_id) ON DELETE CASCADE,
    CONSTRAINT chk_nav_weekday CHECK (weekday BETWEEN 1 AND 7),
    CONSTRAINT chk_nav_times CHECK (end_time > start_time)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 4. VOLUNTEER PROFILE
-- ---------------------------------------------------------------------
CREATE TABLE volunteer_profiles (
    volunteer_id   INT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id        INT UNSIGNED NOT NULL,
    user_role      ENUM('DONOR','NGO','VOLUNTEER','ADMIN') NOT NULL DEFAULT 'VOLUNTEER',
    home_area_id   SMALLINT UNSIGNED NOT NULL,
    vehicle_type   ENUM('NONE','BIKE','CAR','VAN') NOT NULL DEFAULT 'BIKE',
    capacity_items SMALLINT UNSIGNED NOT NULL DEFAULT 30 COMMENT 'max items carried in one trip',
    created_at     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (volunteer_id),
    UNIQUE KEY uq_vol_user (user_id),
    CONSTRAINT fk_vol_user FOREIGN KEY (user_id, user_role) REFERENCES users (user_id, role),
    CONSTRAINT fk_vol_area FOREIGN KEY (home_area_id) REFERENCES areas (area_id),
    CONSTRAINT chk_vol_role CHECK (user_role = 'VOLUNTEER'),
    CONSTRAINT chk_vol_capacity CHECK (capacity_items > 0)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 5. DONATIONS and the pickup times the donor offers
-- ---------------------------------------------------------------------
CREATE TABLE donations (
    donation_id            INT UNSIGNED NOT NULL AUTO_INCREMENT,
    donor_id               INT UNSIGNED NOT NULL,
    category_id            TINYINT UNSIGNED NOT NULL,
    item_name              VARCHAR(120) NOT NULL,
    description            TEXT NULL,
    item_condition         ENUM('NEW','LIKE_NEW','GOOD','FAIR') NOT NULL,
    total_quantity         INT NOT NULL,
    allow_split            BOOLEAN NOT NULL DEFAULT FALSE
                           COMMENT 'FALSE = single NGO only (default); TRUE = may be shared by several NGOs',
    area_id                SMALLINT UNSIGNED NOT NULL,
    pickup_address         VARCHAR(255) NOT NULL,
    handling_instructions  TEXT NULL,
    status                 ENUM('AVAILABLE','REQUESTED','ACCEPTED','COLLECTION_SCHEDULED','COLLECTED',
                                'PARTIALLY_DISTRIBUTED','RECOVERY_PENDING','FULLY_DISTRIBUTED','WITHDRAWN')
                           NOT NULL DEFAULT 'AVAILABLE',
    created_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (donation_id),
    -- Matching searches by category + status + area, so one index serves it.
    KEY idx_don_match (category_id, status, area_id),
    KEY idx_don_donor (donor_id, status),
    KEY idx_don_status (status, created_at),
    CONSTRAINT fk_don_donor    FOREIGN KEY (donor_id)    REFERENCES users (user_id),
    CONSTRAINT fk_don_category FOREIGN KEY (category_id) REFERENCES categories (category_id),
    CONSTRAINT fk_don_area     FOREIGN KEY (area_id)     REFERENCES areas (area_id),
    CONSTRAINT chk_don_quantity CHECK (total_quantity > 0)
) ENGINE=InnoDB;

-- Each row is ONE pickup window the donor is willing to offer.
CREATE TABLE donation_pickup_slots (
    slot_id      INT UNSIGNED NOT NULL AUTO_INCREMENT,
    donation_id  INT UNSIGNED NOT NULL,
    slot_start   DATETIME NOT NULL,
    slot_end     DATETIME NOT NULL,
    PRIMARY KEY (slot_id),
    UNIQUE KEY uq_slot_donation (donation_id, slot_id),   -- target of a composite FK from pickup_plans
    UNIQUE KEY uq_slot_start (donation_id, slot_start),
    CONSTRAINT fk_slot_donation FOREIGN KEY (donation_id) REFERENCES donations (donation_id),
    CONSTRAINT chk_slot_times CHECK (slot_end > slot_start)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 6. RECIPIENT NEEDS  (what an NGO is looking for)
--    How much of a need is already covered is calculated (view
--    v_need_balance), not stored.
-- ---------------------------------------------------------------------
CREATE TABLE recipient_needs (
    need_id          INT UNSIGNED NOT NULL AUTO_INCREMENT,
    ngo_id           INT UNSIGNED NOT NULL,
    category_id      TINYINT UNSIGNED NOT NULL,
    description      VARCHAR(255) NULL,
    quantity_needed  INT NOT NULL,
    urgency          ENUM('LOW','MEDIUM','HIGH') NOT NULL DEFAULT 'MEDIUM',
    needed_by        DATE NOT NULL,
    status           ENUM('OPEN','CLOSED') NOT NULL DEFAULT 'OPEN',
    created_at       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    closed_at        DATETIME NULL,
    PRIMARY KEY (need_id),
    UNIQUE KEY uq_need_ngo (ngo_id, need_id),             -- target of a composite FK from donation_requests
    KEY idx_need_match (category_id, status, needed_by),
    KEY idx_need_ngo (ngo_id, status),
    CONSTRAINT fk_need_ngo      FOREIGN KEY (ngo_id)      REFERENCES ngo_profiles (ngo_id),
    CONSTRAINT fk_need_category FOREIGN KEY (category_id) REFERENCES categories (category_id),
    CONSTRAINT chk_need_qty CHECK (quantity_needed > 0),
    CONSTRAINT chk_need_closed CHECK ((status = 'CLOSED') = (closed_at IS NOT NULL))
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 7. PICKUP PLANS  (how a set of requests will physically be collected)
--    DIRECT                 : one NGO collects from the donor.
--    VOLUNTEER_CONSOLIDATED : a volunteer collects once, delivers to many NGOs.
--    LEFTOVER_REDISTRIBUTION: items already collected (volunteer holds them)
--                             are re-offered to other NGOs; no donor visit.
--    A plan can only use a slot the DONOR offered (composite FK), so the
--    system can never silently invent a new pickup time.
-- ---------------------------------------------------------------------
CREATE TABLE pickup_plans (
    plan_id              INT UNSIGNED NOT NULL AUTO_INCREMENT,
    donation_id          INT UNSIGNED NOT NULL,
    plan_type            ENUM('DIRECT','VOLUNTEER_CONSOLIDATED','LEFTOVER_REDISTRIBUTION') NOT NULL,
    pickup_source        ENUM('DONOR','VOLUNTEER_CUSTODY') NOT NULL DEFAULT 'DONOR',
    pickup_slot_id       INT UNSIGNED NULL,
    status               ENUM('PROPOSED','APPROVED','COLLECTED','COMPLETED','FAILED','CANCELLED')
                         NOT NULL DEFAULT 'PROPOSED',
    collection_deadline  DATETIME NOT NULL COMMENT 'if nothing is collected by now the plan FAILS and recovery starts',
    proposed_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    approved_at          DATETIME NULL COMMENT 'donor approval time',
    collected_at         DATETIME NULL,
    collected_qty        INT NULL,
    donor_confirmed_at   DATETIME NULL,
    completed_at         DATETIME NULL,
    failure_reason       VARCHAR(255) NULL,
    updated_at           DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (plan_id),
    UNIQUE KEY uq_plan_donation (donation_id, plan_id),   -- target of a composite FK from donation_requests
    KEY idx_plan_deadline (status, collection_deadline),  -- scheduler scan: "approved plans past deadline"
    CONSTRAINT fk_plan_donation FOREIGN KEY (donation_id) REFERENCES donations (donation_id),
    CONSTRAINT fk_plan_slot FOREIGN KEY (donation_id, pickup_slot_id)
        REFERENCES donation_pickup_slots (donation_id, slot_id),
    CONSTRAINT chk_plan_source_slot CHECK (
        (pickup_source = 'DONOR' AND pickup_slot_id IS NOT NULL) OR
        (pickup_source = 'VOLUNTEER_CUSTODY' AND pickup_slot_id IS NULL)),
    CONSTRAINT chk_plan_type_source CHECK (
        (plan_type = 'LEFTOVER_REDISTRIBUTION') = (pickup_source = 'VOLUNTEER_CUSTODY')),
    CONSTRAINT chk_plan_approved CHECK (
        status NOT IN ('APPROVED','COLLECTED','COMPLETED') OR approved_at IS NOT NULL),
    CONSTRAINT chk_plan_collected CHECK (
        (collected_at IS NULL) = (collected_qty IS NULL) AND (collected_qty IS NULL OR collected_qty > 0))
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 8. DONATION REQUESTS  (one NGO asks for / is offered a quantity)
--    A donation has MANY requests; that is how several NGOs share one
--    donation. This is the junction table between donations and NGOs.
--    PENDING and ACCEPTED requests HOLD quantity. Every other status
--    releases it.
-- ---------------------------------------------------------------------
CREATE TABLE donation_requests (
    request_id     INT UNSIGNED NOT NULL AUTO_INCREMENT,
    donation_id    INT UNSIGNED NOT NULL,
    ngo_id         INT UNSIGNED NOT NULL,
    need_id        INT UNSIGNED NULL COMMENT 'the NGO need this request serves (optional)',
    plan_id        INT UNSIGNED NULL COMMENT 'set when the request becomes part of a pickup plan',
    origin         ENUM('NGO_REQUEST','RECOVERY_PROPOSAL') NOT NULL DEFAULT 'NGO_REQUEST',
    quantity       INT NOT NULL,
    status         ENUM('PENDING','ACCEPTED','REJECTED','EXPIRED','CANCELLED',
                        'COLLECTION_FAILED','PARTIALLY_DELIVERED','COMPLETED') NOT NULL DEFAULT 'PENDING',
    requested_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ngo_agreed_at  DATETIME NULL COMMENT 'when the NGO agreed (immediately for NGO_REQUEST)',
    expires_at     DATETIME NOT NULL COMMENT 'decision deadline while PENDING',
    responded_at   DATETIME NULL COMMENT 'when the donor accepted or rejected',
    closed_at      DATETIME NULL COMMENT 'when the request reached a final status',
    status_reason  VARCHAR(255) NULL,
    -- 1 while the request holds stock, NULL otherwise. Used by the UNIQUE
    -- key below: an NGO may have only ONE holding request per donation, but
    -- any number of finished ones (NULLs are not considered equal).
    is_holding     TINYINT GENERATED ALWAYS AS (IF(status IN ('PENDING','ACCEPTED'), 1, NULL)) VIRTUAL,
    PRIMARY KEY (request_id),
    UNIQUE KEY uq_request_one_active (donation_id, ngo_id, is_holding),
    KEY idx_req_donation_status (donation_id, status),
    KEY idx_req_ngo_status (ngo_id, status),
    KEY idx_req_expiry (status, expires_at),              -- scheduler scan: "pending requests past expiry"
    KEY idx_req_plan (plan_id),
    CONSTRAINT fk_req_donation FOREIGN KEY (donation_id) REFERENCES donations (donation_id),
    CONSTRAINT fk_req_ngo      FOREIGN KEY (ngo_id)      REFERENCES ngo_profiles (ngo_id),
    CONSTRAINT fk_req_need     FOREIGN KEY (ngo_id, need_id)     REFERENCES recipient_needs (ngo_id, need_id),
    CONSTRAINT fk_req_plan     FOREIGN KEY (donation_id, plan_id) REFERENCES pickup_plans (donation_id, plan_id),
    CONSTRAINT chk_req_quantity CHECK (quantity > 0),
    CONSTRAINT chk_req_expiry   CHECK (expires_at > requested_at),
    CONSTRAINT chk_req_closed   CHECK ((status IN ('PENDING','ACCEPTED')) = (closed_at IS NULL)),
    CONSTRAINT chk_req_accepted CHECK (
        status NOT IN ('ACCEPTED','COMPLETED','PARTIALLY_DELIVERED','COLLECTION_FAILED')
        OR (plan_id IS NOT NULL AND ngo_agreed_at IS NOT NULL AND responded_at IS NOT NULL))
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 9. PICKUP ASSIGNMENTS  (which volunteer does which plan)
--    Old assignments are kept (REASSIGNED / CANCELLED) for history; the
--    UNIQUE key allows only one ACTIVE volunteer per plan.
-- ---------------------------------------------------------------------
CREATE TABLE pickup_assignments (
    assignment_id  INT UNSIGNED NOT NULL AUTO_INCREMENT,
    plan_id        INT UNSIGNED NOT NULL,
    volunteer_id   INT UNSIGNED NOT NULL,
    status         ENUM('ASSIGNED','IN_PROGRESS','COMPLETED','REASSIGNED','CANCELLED') NOT NULL DEFAULT 'ASSIGNED',
    assigned_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at     DATETIME NULL,
    completed_at   DATETIME NULL,
    is_active      TINYINT GENERATED ALWAYS AS (IF(status IN ('ASSIGNED','IN_PROGRESS'), 1, NULL)) VIRTUAL,
    PRIMARY KEY (assignment_id),
    UNIQUE KEY uq_assignment_one_active (plan_id, is_active),
    KEY idx_assign_volunteer (volunteer_id, status),
    CONSTRAINT fk_assign_plan      FOREIGN KEY (plan_id)      REFERENCES pickup_plans (plan_id),
    CONSTRAINT fk_assign_volunteer FOREIGN KEY (volunteer_id) REFERENCES volunteer_profiles (volunteer_id)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 10. DISTRIBUTION RECORDS  (the fulfilment ledger: what really changed hands)
--     One record per request (optional 1:1). The REQUEST is the agreement;
--     the RECORD is the two-sided handover:
--       handed_over_qty : reported by whoever handed items over
--                         (donor in DIRECT mode, volunteer otherwise)
--       received_qty    : reported by the recipient NGO
--     Equal numbers => CONFIRMED. Different numbers => DISPUTED (admin).
-- ---------------------------------------------------------------------
CREATE TABLE distribution_records (
    record_id         INT UNSIGNED NOT NULL AUTO_INCREMENT,
    request_id        INT UNSIGNED NOT NULL,
    handed_over_by    INT UNSIGNED NOT NULL,
    handed_over_qty   INT NOT NULL,
    handed_over_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    received_qty      INT NULL,
    received_at       DATETIME NULL,
    confirmed_by      INT UNSIGNED NULL,
    status            ENUM('AWAITING_NGO_CONFIRMATION','CONFIRMED','DISPUTED')
                      NOT NULL DEFAULT 'AWAITING_NGO_CONFIRMATION',
    PRIMARY KEY (record_id),
    UNIQUE KEY uq_record_request (request_id),
    KEY idx_record_status (status),
    CONSTRAINT fk_record_request    FOREIGN KEY (request_id)     REFERENCES donation_requests (request_id),
    CONSTRAINT fk_record_handed_by  FOREIGN KEY (handed_over_by) REFERENCES users (user_id),
    CONSTRAINT fk_record_confirmed  FOREIGN KEY (confirmed_by)   REFERENCES users (user_id),
    CONSTRAINT chk_record_handed CHECK (handed_over_qty > 0),
    CONSTRAINT chk_record_received CHECK (received_qty IS NULL OR received_qty > 0),
    CONSTRAINT chk_record_confirmation_trio CHECK (
        (received_qty IS NULL) = (received_at IS NULL) AND (received_qty IS NULL) = (confirmed_by IS NULL)),
    CONSTRAINT chk_record_awaiting CHECK (
        (status = 'AWAITING_NGO_CONFIRMATION') = (received_qty IS NULL))
) ENGINE=InnoDB;

CREATE TABLE delivery_disputes (
    dispute_id             INT UNSIGNED NOT NULL AUTO_INCREMENT,
    record_id              INT UNSIGNED NOT NULL,
    raised_by              INT UNSIGNED NOT NULL,
    reason                 VARCHAR(255) NOT NULL,
    handed_over_qty_seen   INT NOT NULL COMMENT 'snapshot when the dispute was raised',
    received_qty_seen      INT NOT NULL COMMENT 'snapshot when the dispute was raised',
    status                 ENUM('OPEN','RESOLVED') NOT NULL DEFAULT 'OPEN',
    resolved_by            INT UNSIGNED NULL,
    resolved_qty           INT NULL,
    resolution_note        VARCHAR(500) NULL,
    created_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at            DATETIME NULL,
    PRIMARY KEY (dispute_id),
    UNIQUE KEY uq_dispute_record (record_id),
    KEY idx_dispute_status (status),
    CONSTRAINT fk_dispute_record   FOREIGN KEY (record_id)   REFERENCES distribution_records (record_id),
    CONSTRAINT fk_dispute_raised   FOREIGN KEY (raised_by)   REFERENCES users (user_id),
    CONSTRAINT fk_dispute_resolved FOREIGN KEY (resolved_by) REFERENCES users (user_id),
    CONSTRAINT chk_dispute_resolved CHECK (
        (status = 'RESOLVED') = (resolved_by IS NOT NULL AND resolved_at IS NOT NULL AND resolved_qty IS NOT NULL)),
    CONSTRAINT chk_dispute_qty CHECK (resolved_qty IS NULL OR resolved_qty > 0)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 11. RECOVERY: one CASE per failed/short request, many ATTEMPTS per case
--     UNIQUE(trigger_request_id) is what stops the same failure from being
--     processed twice (idempotency): the second INSERT simply fails.
-- ---------------------------------------------------------------------
CREATE TABLE recovery_cases (
    case_id             INT UNSIGNED NOT NULL AUTO_INCREMENT,
    donation_id         INT UNSIGNED NOT NULL,
    trigger_request_id  INT UNSIGNED NOT NULL,
    trigger_reason      ENUM('COLLECTION_FAILED','SHORT_DELIVERY','REQUEST_CANCELLED') NOT NULL,
    quantity_released   INT NOT NULL COMMENT 'quantity that came back to the pool when the case opened (informational)',
    status              ENUM('OPEN','PLAN_PROPOSED','RESOLVED','CLOSED') NOT NULL DEFAULT 'OPEN',
    opened_at           DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at         DATETIME NULL,
    PRIMARY KEY (case_id),
    UNIQUE KEY uq_case_trigger (trigger_request_id),
    KEY idx_case_status (status, opened_at),               -- "pending recovery cases"
    KEY idx_case_donation (donation_id),
    CONSTRAINT fk_case_donation FOREIGN KEY (donation_id)        REFERENCES donations (donation_id),
    CONSTRAINT fk_case_request  FOREIGN KEY (trigger_request_id) REFERENCES donation_requests (request_id),
    CONSTRAINT chk_case_qty CHECK (quantity_released > 0),
    CONSTRAINT chk_case_resolved CHECK ((status IN ('RESOLVED','CLOSED')) = (resolved_at IS NOT NULL))
) ENGINE=InnoDB;

CREATE TABLE recovery_attempts (
    attempt_id           INT UNSIGNED NOT NULL AUTO_INCREMENT,
    case_id              INT UNSIGNED NOT NULL,
    attempt_no           INT NOT NULL,
    triggered_by         ENUM('FAILURE_EVENT','SCHEDULED_RECHECK','NEW_NEED_POSTED','ADMIN_MANUAL') NOT NULL,
    outcome              ENUM('PLAN_PROPOSED','NO_MATCH') NOT NULL,
    quantity_to_place    INT NOT NULL,
    candidates_evaluated INT NOT NULL DEFAULT 0,
    proposed_plan_id     INT UNSIGNED NULL,
    ranking_details      JSON NULL COMMENT 'scores of every candidate, so the decision can be explained',
    attempted_at         DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (attempt_id),
    UNIQUE KEY uq_attempt_no (case_id, attempt_no),
    CONSTRAINT fk_attempt_case FOREIGN KEY (case_id)          REFERENCES recovery_cases (case_id),
    CONSTRAINT fk_attempt_plan FOREIGN KEY (proposed_plan_id) REFERENCES pickup_plans (plan_id),
    CONSTRAINT chk_attempt_no CHECK (attempt_no > 0),
    CONSTRAINT chk_attempt_qty CHECK (quantity_to_place > 0),
    CONSTRAINT chk_attempt_outcome CHECK ((outcome = 'PLAN_PROPOSED') = (proposed_plan_id IS NOT NULL))
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 12. DONATION EVENTS  (append-only audit trail; triggers forbid UPDATE/DELETE)
--     event_key is UNIQUE: the engine builds a key such as
--     'COLLECTION_FAILED:REQ:17'. Processing the same event twice hits the
--     UNIQUE key, so no duplicate row and no duplicate action.
-- ---------------------------------------------------------------------
CREATE TABLE donation_events (
    event_id      BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    donation_id   INT UNSIGNED NOT NULL,
    request_id    INT UNSIGNED NULL,
    plan_id       INT UNSIGNED NULL,
    event_type    ENUM('DONATION_CREATED','DONATION_UPDATED','DONATION_WITHDRAWN','STATUS_CHANGED',
                       'REQUEST_CREATED','REQUEST_ACCEPTED','REQUEST_REJECTED','REQUEST_EXPIRED',
                       'REQUEST_CANCELLED','RESERVATION_RELEASED',
                       'PLAN_PROPOSED','PLAN_APPROVED','PLAN_CANCELLED','VOLUNTEER_ASSIGNED',
                       'PICKUP_CONFIRMED_BY_VOLUNTEER','PICKUP_CONFIRMED_BY_DONOR','COLLECTION_FAILED',
                       'RECOVERY_OPENED','RECOVERY_ATTEMPTED','RECOVERY_NO_MATCH','RECOVERY_RESOLVED',
                       'DELIVERY_RECORDED','DELIVERY_CONFIRMED','DELIVERY_DISPUTED','DISPUTE_RESOLVED',
                       'DONATION_FULLY_DISTRIBUTED') NOT NULL,
    actor_user_id INT UNSIGNED NULL COMMENT 'NULL = the system (scheduler / recovery engine)',
    from_status   VARCHAR(30) NULL,
    to_status     VARCHAR(30) NULL,
    quantity      INT NULL,
    details       JSON NULL,
    event_key     VARCHAR(150) NULL,
    occurred_at   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (event_id),
    UNIQUE KEY uq_event_key (event_key),
    KEY idx_event_donation (donation_id, occurred_at),
    CONSTRAINT fk_event_donation FOREIGN KEY (donation_id)  REFERENCES donations (donation_id),
    CONSTRAINT fk_event_request  FOREIGN KEY (request_id)   REFERENCES donation_requests (request_id),
    CONSTRAINT fk_event_plan     FOREIGN KEY (plan_id)      REFERENCES pickup_plans (plan_id),
    CONSTRAINT fk_event_actor    FOREIGN KEY (actor_user_id) REFERENCES users (user_id)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 13. NOTIFICATIONS  (in-app; email can be added later behind an interface)
-- ---------------------------------------------------------------------
CREATE TABLE notifications (
    notification_id  INT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id          INT UNSIGNED NOT NULL,
    donation_id      INT UNSIGNED NULL,
    type             VARCHAR(40)  NOT NULL,
    title            VARCHAR(120) NOT NULL,
    message          VARCHAR(500) NOT NULL,
    is_read          BOOLEAN NOT NULL DEFAULT FALSE,
    created_at       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    read_at          DATETIME NULL,
    PRIMARY KEY (notification_id),
    KEY idx_notif_user (user_id, is_read, created_at),
    CONSTRAINT fk_notif_user     FOREIGN KEY (user_id)     REFERENCES users (user_id),
    CONSTRAINT fk_notif_donation FOREIGN KEY (donation_id) REFERENCES donations (donation_id)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 14. STATUS TRANSITIONS  (the state machine as DATA)
--     Triggers consult this table, so an illegal jump such as
--     AVAILABLE -> COLLECTED is refused by the database itself.
-- ---------------------------------------------------------------------
CREATE TABLE status_transitions (
    entity       ENUM('DONATION','REQUEST','PLAN') NOT NULL,
    from_status  VARCHAR(30) NOT NULL,
    to_status    VARCHAR(30) NOT NULL,
    PRIMARY KEY (entity, from_status, to_status)
) ENGINE=InnoDB;

-- =====================================================================
--  REFERENCE DATA (needed by the application even without demo data)
-- =====================================================================
INSERT INTO categories (category_id, category_name, description) VALUES
 (1, 'Books & Notebooks',       'Textbooks, storybooks, notebooks'),
 (2, 'School Bags',             'Backpacks and school bags'),
 (3, 'Stationery',              'Pens, geometry boxes, art supplies'),
 (4, 'Clothes',                 'Clean, wearable clothing'),
 (5, 'Household Essentials',    'Utensils, bedding, lunch boxes and other non-perishable home items'),
 (6, 'Other Reusable Supplies', 'Games, toys and other reusable non-perishable items');

INSERT INTO areas (area_id, area_name, zone) VALUES
 (1,  'Adyar',          'SOUTH'),
 (2,  'Guindy',         'SOUTH'),
 (3,  'Velachery',      'SOUTH'),
 (4,  'Tambaram',       'SOUTH'),
 (5,  'T. Nagar',       'CENTRAL'),
 (6,  'Mylapore',       'CENTRAL'),
 (7,  'Egmore',         'CENTRAL'),
 (8,  'Anna Nagar',     'WEST'),
 (9,  'Porur',          'WEST'),
 (10, 'Koyambedu',      'WEST'),
 (11, 'Sholinganallur', 'OMR'),
 (12, 'Thoraipakkam',   'OMR'),
 (13, 'Perambur',       'NORTH');

INSERT INTO status_transitions (entity, from_status, to_status) VALUES
 -- Donation lifecycle
 ('DONATION','AVAILABLE','REQUESTED'),
 ('DONATION','AVAILABLE','WITHDRAWN'),
 ('DONATION','REQUESTED','AVAILABLE'),
 ('DONATION','REQUESTED','ACCEPTED'),
 ('DONATION','REQUESTED','RECOVERY_PENDING'),
 ('DONATION','REQUESTED','WITHDRAWN'),
 ('DONATION','ACCEPTED','REQUESTED'),
 ('DONATION','ACCEPTED','COLLECTION_SCHEDULED'),
 ('DONATION','ACCEPTED','COLLECTED'),               -- leftover stock already held by a volunteer
 ('DONATION','ACCEPTED','PARTIALLY_DISTRIBUTED'),   -- leftover stock already held by a volunteer
 ('DONATION','ACCEPTED','RECOVERY_PENDING'),
 ('DONATION','ACCEPTED','WITHDRAWN'),
 ('DONATION','COLLECTION_SCHEDULED','COLLECTED'),
 ('DONATION','COLLECTION_SCHEDULED','RECOVERY_PENDING'),
 ('DONATION','COLLECTED','PARTIALLY_DISTRIBUTED'),
 ('DONATION','COLLECTED','FULLY_DISTRIBUTED'),
 ('DONATION','COLLECTED','RECOVERY_PENDING'),
 ('DONATION','PARTIALLY_DISTRIBUTED','FULLY_DISTRIBUTED'),
 ('DONATION','PARTIALLY_DISTRIBUTED','RECOVERY_PENDING'),
 ('DONATION','RECOVERY_PENDING','REQUESTED'),
 ('DONATION','RECOVERY_PENDING','ACCEPTED'),
 ('DONATION','RECOVERY_PENDING','WITHDRAWN'),
 -- Request lifecycle
 ('REQUEST','PENDING','ACCEPTED'),
 ('REQUEST','PENDING','REJECTED'),
 ('REQUEST','PENDING','EXPIRED'),
 ('REQUEST','PENDING','CANCELLED'),
 ('REQUEST','ACCEPTED','COMPLETED'),
 ('REQUEST','ACCEPTED','PARTIALLY_DELIVERED'),
 ('REQUEST','ACCEPTED','COLLECTION_FAILED'),
 ('REQUEST','ACCEPTED','CANCELLED'),
 -- Pickup plan lifecycle
 ('PLAN','PROPOSED','APPROVED'),
 ('PLAN','PROPOSED','CANCELLED'),
 ('PLAN','APPROVED','COLLECTED'),
 ('PLAN','APPROVED','COMPLETED'),                   -- LEFTOVER plans skip COLLECTED
 ('PLAN','APPROVED','FAILED'),
 ('PLAN','APPROVED','CANCELLED'),
 ('PLAN','COLLECTED','COMPLETED');

-- =====================================================================
--  VIEWS  (the single source of truth for quantities)
-- =====================================================================

-- Quantity breakdown for every donation. Java and the reports ALWAYS read
-- quantities from here instead of re-deriving them in different ways.
CREATE VIEW v_donation_quantities AS
SELECT
    d.donation_id,
    d.total_quantity,
    CAST((SELECT COALESCE(SUM(r.quantity), 0)
            FROM donation_requests r
           WHERE r.donation_id = d.donation_id
             AND r.status IN ('PENDING','ACCEPTED')) AS SIGNED) AS held_quantity,
    CAST((SELECT COALESCE(SUM(dr.received_qty), 0)
            FROM distribution_records dr
            JOIN donation_requests r2 ON r2.request_id = dr.request_id
           WHERE r2.donation_id = d.donation_id
             AND dr.status = 'CONFIRMED') AS SIGNED) AS delivered_quantity,
    CAST(d.total_quantity
         - (SELECT COALESCE(SUM(r3.quantity), 0)
              FROM donation_requests r3
             WHERE r3.donation_id = d.donation_id
               AND r3.status IN ('PENDING','ACCEPTED'))
         - (SELECT COALESCE(SUM(dr3.received_qty), 0)
              FROM distribution_records dr3
              JOIN donation_requests r4 ON r4.request_id = dr3.request_id
             WHERE r4.donation_id = d.donation_id
               AND dr3.status = 'CONFIRMED') AS SIGNED) AS available_quantity,
    CAST(d.total_quantity
         - (SELECT COALESCE(SUM(dr4.received_qty), 0)
              FROM distribution_records dr4
              JOIN donation_requests r5 ON r5.request_id = dr4.request_id
             WHERE r5.donation_id = d.donation_id
               AND dr4.status = 'CONFIRMED') AS SIGNED) AS remaining_stock
FROM donations d;

-- How much of each NGO need is still uncovered.
-- A request counts against the need while it is PENDING/ACCEPTED (its full
-- quantity) and, once finished, by what the NGO really received.
CREATE VIEW v_need_balance AS
SELECT
    n.need_id,
    n.ngo_id,
    n.category_id,
    n.quantity_needed,
    n.urgency,
    n.needed_by,
    n.status,
    CAST(COALESCE(SUM(CASE
            WHEN r.status IN ('PENDING','ACCEPTED')               THEN r.quantity
            WHEN r.status IN ('COMPLETED','PARTIALLY_DELIVERED')  THEN dr.received_qty
            ELSE 0 END), 0) AS SIGNED) AS committed_quantity,
    CAST(GREATEST(n.quantity_needed - COALESCE(SUM(CASE
            WHEN r.status IN ('PENDING','ACCEPTED')               THEN r.quantity
            WHEN r.status IN ('COMPLETED','PARTIALLY_DELIVERED')  THEN dr.received_qty
            ELSE 0 END), 0), 0) AS SIGNED) AS remaining_quantity
FROM recipient_needs n
LEFT JOIN donation_requests r     ON r.need_id = n.need_id
LEFT JOIN distribution_records dr ON dr.request_id = r.request_id AND dr.status = 'CONFIRMED'
GROUP BY n.need_id, n.ngo_id, n.category_id, n.quantity_needed, n.urgency, n.needed_by, n.status;

-- Everything the "donation listings" page needs in one query.
CREATE VIEW v_donation_overview AS
SELECT
    d.donation_id, d.item_name, d.description, d.item_condition, d.status, d.allow_split,
    d.created_at, d.pickup_address, d.handling_instructions,
    c.category_id, c.category_name,
    a.area_id, a.area_name, a.zone,
    u.user_id AS donor_id, u.full_name AS donor_name, u.is_demo,
    q.total_quantity, q.held_quantity, q.delivered_quantity, q.available_quantity, q.remaining_stock
FROM donations d
JOIN categories c            ON c.category_id = d.category_id
JOIN areas a                 ON a.area_id     = d.area_id
JOIN users u                 ON u.user_id     = d.donor_id
JOIN v_donation_quantities q ON q.donation_id = d.donation_id;

-- Recovery cases that still need work, oldest first.
CREATE VIEW v_open_recovery_cases AS
SELECT
    rc.case_id, rc.donation_id, d.item_name, rc.trigger_reason, rc.quantity_released,
    rc.status, rc.opened_at,
    TIMESTAMPDIFF(HOUR, rc.opened_at, NOW()) AS hours_open,
    (SELECT COUNT(*) FROM recovery_attempts ra WHERE ra.case_id = rc.case_id) AS attempts_made,
    q.available_quantity
FROM recovery_cases rc
JOIN donations d             ON d.donation_id = rc.donation_id
JOIN v_donation_quantities q ON q.donation_id = rc.donation_id
WHERE rc.status IN ('OPEN','PLAN_PROPOSED');

-- =====================================================================
--  STORED FUNCTION + TRIGGERS  (last line of defence inside the database)
--
--  Custom error numbers (the Java layer maps these to friendly messages):
--    5001 over-allocation               5009 handover/receipt mismatch needs admin
--    5002 illegal status change         5010 withdrawal not allowed
--    5003 donation closed to requests   5011 cannot mark fully distributed
--    5004 wrong role / category         5012 volunteer needs a volunteer plan
--    5005 account not approved/active   5013 quantity below committed amount
--    5006 audit log is append-only      5014 field cannot be changed any more
--    5007 pickup slot is in use         5015 only the recipient NGO may confirm
--    5008 delivery exceeds agreed qty
-- =====================================================================
DELIMITER $$

CREATE FUNCTION fn_transition_allowed(p_entity VARCHAR(10), p_from VARCHAR(30), p_to VARCHAR(30))
RETURNS TINYINT(1)
READS SQL DATA
BEGIN
    RETURN EXISTS (SELECT 1 FROM status_transitions
                    WHERE entity = p_entity AND from_status = p_from AND to_status = p_to);
END$$

-- Roles never change after sign-up (profile tables rely on it).
CREATE TRIGGER trg_users_bu BEFORE UPDATE ON users FOR EACH ROW
BEGIN
    IF NEW.role <> OLD.role THEN
        SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5004, MESSAGE_TEXT = 'A user role cannot be changed';
    END IF;
END$$

-- A donation must belong to an ACTIVE donor and an accepted category.
CREATE TRIGGER trg_donations_bi BEFORE INSERT ON donations FOR EACH ROW
BEGIN
    DECLARE v_role   VARCHAR(20);
    DECLARE v_status VARCHAR(20);
    DECLARE v_ok     TINYINT;
    SELECT role, status INTO v_role, v_status FROM users WHERE user_id = NEW.donor_id;
    IF v_role IS NOT NULL AND v_role <> 'DONOR' THEN
        SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5004, MESSAGE_TEXT = 'Only a DONOR account can create a donation';
    END IF;
    IF v_status IS NOT NULL AND v_status <> 'ACTIVE' THEN
        SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5005, MESSAGE_TEXT = 'Donor account is not active';
    END IF;
    SELECT is_accepted INTO v_ok FROM categories WHERE category_id = NEW.category_id;
    IF v_ok IS NOT NULL AND v_ok = 0 THEN
        SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5004, MESSAGE_TEXT = 'This category is not accepted';
    END IF;
END$$

-- Donation status machine + quantity safety nets.
CREATE TRIGGER trg_donations_bu BEFORE UPDATE ON donations FOR EACH ROW
BEGIN
    DECLARE v_held      INT DEFAULT 0;
    DECLARE v_delivered INT DEFAULT 0;
    DECLARE v_collected INT DEFAULT 0;
    DECLARE v_msg       VARCHAR(200);

    IF NEW.status <> OLD.status
       AND fn_transition_allowed('DONATION', OLD.status, NEW.status) = 0 THEN
        -- SIGNAL accepts only literals/variables, so build the text first.
        SET v_msg = CONCAT('Illegal donation status change: ', OLD.status, ' -> ', NEW.status);
        SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5002, MESSAGE_TEXT = v_msg;
    END IF;

    IF NEW.total_quantity <> OLD.total_quantity
       OR (NEW.status <> OLD.status AND NEW.status IN ('FULLY_DISTRIBUTED','WITHDRAWN')) THEN

        SELECT COALESCE(SUM(quantity), 0) INTO v_held
          FROM donation_requests
         WHERE donation_id = OLD.donation_id AND status IN ('PENDING','ACCEPTED')
         FOR SHARE;
        SELECT COALESCE(SUM(dr.received_qty), 0) INTO v_delivered
          FROM distribution_records dr
          JOIN donation_requests r ON r.request_id = dr.request_id
         WHERE r.donation_id = OLD.donation_id AND dr.status = 'CONFIRMED'
         FOR SHARE;

        IF NEW.total_quantity <> OLD.total_quantity AND NEW.total_quantity < v_held + v_delivered THEN
            SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5013,
                MESSAGE_TEXT = 'Total quantity cannot drop below what is already reserved or delivered';
        END IF;

        IF NEW.status <> OLD.status AND NEW.status = 'FULLY_DISTRIBUTED'
           AND (v_delivered <> NEW.total_quantity OR v_held <> 0) THEN
            SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5011,
                MESSAGE_TEXT = 'Cannot mark fully distributed: delivered quantity does not equal the total';
        END IF;

        IF NEW.status <> OLD.status AND NEW.status = 'WITHDRAWN' THEN
            SELECT COUNT(*) INTO v_collected FROM pickup_plans
             WHERE donation_id = OLD.donation_id AND collected_at IS NOT NULL;
            IF v_held <> 0 OR v_collected <> 0 OR v_delivered <> 0 THEN
                SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5010,
                    MESSAGE_TEXT = 'Cannot withdraw: active requests exist or items were already collected';
            END IF;
        END IF;
    END IF;
END$$

-- The donor's offered times may not be edited once a plan relies on them.
CREATE TRIGGER trg_slots_bu BEFORE UPDATE ON donation_pickup_slots FOR EACH ROW
BEGIN
    IF (NEW.slot_start <> OLD.slot_start OR NEW.slot_end <> OLD.slot_end)
       AND EXISTS (SELECT 1 FROM pickup_plans WHERE pickup_slot_id = OLD.slot_id) THEN
        SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5007,
            MESSAGE_TEXT = 'This pickup slot is part of a plan and cannot be changed';
    END IF;
END$$

-- NEVER OVER-ALLOCATE (requirement: concurrent requests for the same stock).
-- Step 1 locks the donation row. Anyone else inserting a request for the
-- same donation must wait here until we commit. Step 2 then reads the
-- latest committed numbers (FOR SHARE bypasses any older snapshot).
CREATE TRIGGER trg_requests_bi BEFORE INSERT ON donation_requests FOR EACH ROW
BEGIN
    DECLARE v_total      INT;
    DECLARE v_don_status VARCHAR(30);
    DECLARE v_held       INT DEFAULT 0;
    DECLARE v_delivered  INT DEFAULT 0;
    DECLARE v_ngo_status VARCHAR(20);
    DECLARE v_msg        VARCHAR(200);

    IF NEW.status IN ('PENDING','ACCEPTED') THEN
        SELECT total_quantity, status INTO v_total, v_don_status
          FROM donations WHERE donation_id = NEW.donation_id FOR UPDATE;

        IF v_total IS NOT NULL THEN
            IF v_don_status IN ('WITHDRAWN','FULLY_DISTRIBUTED') THEN
                SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5003,
                    MESSAGE_TEXT = 'This donation is closed and cannot receive requests';
            END IF;

            SELECT u.status INTO v_ngo_status
              FROM ngo_profiles n JOIN users u ON u.user_id = n.user_id
             WHERE n.ngo_id = NEW.ngo_id;
            IF v_ngo_status IS NOT NULL AND v_ngo_status <> 'ACTIVE' THEN
                SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5005,
                    MESSAGE_TEXT = 'NGO account is not approved';
            END IF;

            SELECT COALESCE(SUM(quantity), 0) INTO v_held
              FROM donation_requests
             WHERE donation_id = NEW.donation_id AND status IN ('PENDING','ACCEPTED')
             FOR SHARE;
            SELECT COALESCE(SUM(dr.received_qty), 0) INTO v_delivered
              FROM distribution_records dr
              JOIN donation_requests r ON r.request_id = dr.request_id
             WHERE r.donation_id = NEW.donation_id AND dr.status = 'CONFIRMED'
             FOR SHARE;

            IF v_held + v_delivered + NEW.quantity > v_total THEN
                SET v_msg = CONCAT('Over-allocation: requested ', NEW.quantity,
                                   ' but only ', v_total - v_held - v_delivered, ' available');
                SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5001, MESSAGE_TEXT = v_msg;
            END IF;
        END IF;
    END IF;
END$$

CREATE TRIGGER trg_requests_bu BEFORE UPDATE ON donation_requests FOR EACH ROW
BEGIN
    DECLARE v_total     INT;
    DECLARE v_held      INT DEFAULT 0;
    DECLARE v_delivered INT DEFAULT 0;
    DECLARE v_msg       VARCHAR(200);

    IF NEW.donation_id <> OLD.donation_id OR NEW.ngo_id <> OLD.ngo_id THEN
        SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5014, MESSAGE_TEXT = 'A request cannot be moved to another donation or NGO';
    END IF;

    IF NEW.status <> OLD.status
       AND fn_transition_allowed('REQUEST', OLD.status, NEW.status) = 0 THEN
        SET v_msg = CONCAT('Illegal request status change: ', OLD.status, ' -> ', NEW.status);
        SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5002, MESSAGE_TEXT = v_msg;
    END IF;

    IF NEW.quantity <> OLD.quantity THEN
        IF OLD.status <> 'PENDING' THEN
            SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5014,
                MESSAGE_TEXT = 'Quantity can only change while the request is PENDING';
        END IF;
        IF NEW.quantity > OLD.quantity THEN
            SELECT total_quantity INTO v_total FROM donations WHERE donation_id = OLD.donation_id FOR UPDATE;
            SELECT COALESCE(SUM(quantity), 0) INTO v_held
              FROM donation_requests
             WHERE donation_id = OLD.donation_id AND status IN ('PENDING','ACCEPTED')
               AND request_id <> OLD.request_id
             FOR SHARE;
            SELECT COALESCE(SUM(dr.received_qty), 0) INTO v_delivered
              FROM distribution_records dr
              JOIN donation_requests r ON r.request_id = dr.request_id
             WHERE r.donation_id = OLD.donation_id AND dr.status = 'CONFIRMED'
             FOR SHARE;
            IF v_held + v_delivered + NEW.quantity > v_total THEN
                SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5001, MESSAGE_TEXT = 'Over-allocation: not enough quantity available';
            END IF;
        END IF;
    END IF;
END$$

CREATE TRIGGER trg_plans_bu BEFORE UPDATE ON pickup_plans FOR EACH ROW
BEGIN
    DECLARE v_msg VARCHAR(200);
    IF NEW.status <> OLD.status
       AND fn_transition_allowed('PLAN', OLD.status, NEW.status) = 0 THEN
        SET v_msg = CONCAT('Illegal plan status change: ', OLD.status, ' -> ', NEW.status);
        SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5002, MESSAGE_TEXT = v_msg;
    END IF;
END$$

-- Volunteers are only assigned to volunteer-assisted plans, and only if approved.
CREATE TRIGGER trg_assignments_bi BEFORE INSERT ON pickup_assignments FOR EACH ROW
BEGIN
    DECLARE v_type VARCHAR(30);
    DECLARE v_user_status VARCHAR(20);
    SELECT plan_type INTO v_type FROM pickup_plans WHERE plan_id = NEW.plan_id;
    IF v_type = 'DIRECT' THEN
        SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5012,
            MESSAGE_TEXT = 'A DIRECT plan is collected by the NGO and needs no volunteer';
    END IF;
    SELECT u.status INTO v_user_status
      FROM volunteer_profiles v JOIN users u ON u.user_id = v.user_id
     WHERE v.volunteer_id = NEW.volunteer_id;
    IF v_user_status IS NOT NULL AND v_user_status <> 'ACTIVE' THEN
        SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5005, MESSAGE_TEXT = 'Volunteer account is not approved';
    END IF;
END$$

-- Shared checks for distribution records (called by both triggers below).
CREATE PROCEDURE sp_validate_record(IN p_request_id INT UNSIGNED, IN p_handed INT, IN p_received INT,
                                    IN p_status VARCHAR(30), IN p_record_id INT UNSIGNED,
                                    IN p_confirmed_by INT UNSIGNED)
BEGIN
    DECLARE v_req_qty INT;
    DECLARE v_ngo_user INT UNSIGNED;

    SELECT r.quantity, n.user_id INTO v_req_qty, v_ngo_user
      FROM donation_requests r JOIN ngo_profiles n ON n.ngo_id = r.ngo_id
     WHERE r.request_id = p_request_id;

    IF v_req_qty IS NOT NULL THEN
        IF p_handed > v_req_qty OR (p_received IS NOT NULL AND p_received > v_req_qty) THEN
            SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5008,
                MESSAGE_TEXT = 'Delivered quantity is larger than the quantity agreed in the request';
        END IF;
        IF p_confirmed_by IS NOT NULL AND p_confirmed_by <> v_ngo_user THEN
            SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5015,
                MESSAGE_TEXT = 'Only the recipient NGO can confirm this delivery';
        END IF;
        IF p_status = 'CONFIRMED' AND p_received <> p_handed
           AND NOT EXISTS (SELECT 1 FROM delivery_disputes
                            WHERE record_id = p_record_id AND status = 'RESOLVED') THEN
            SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5009,
                MESSAGE_TEXT = 'Handed-over and received quantities differ: raise a dispute for the admin to resolve';
        END IF;
    END IF;
END$$

CREATE TRIGGER trg_records_bi BEFORE INSERT ON distribution_records FOR EACH ROW
BEGIN
    CALL sp_validate_record(NEW.request_id, NEW.handed_over_qty, NEW.received_qty, NEW.status, NULL, NEW.confirmed_by);
END$$

CREATE TRIGGER trg_records_bu BEFORE UPDATE ON distribution_records FOR EACH ROW
BEGIN
    CALL sp_validate_record(NEW.request_id, NEW.handed_over_qty, NEW.received_qty, NEW.status, OLD.record_id, NEW.confirmed_by);
END$$

-- Audit trail is append-only.
CREATE TRIGGER trg_events_bu BEFORE UPDATE ON donation_events FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5006, MESSAGE_TEXT = 'The audit log is append-only';
END$$

CREATE TRIGGER trg_events_bd BEFORE DELETE ON donation_events FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 5006, MESSAGE_TEXT = 'The audit log is append-only';
END$$

DELIMITER ;

-- End of 01_schema.sql
