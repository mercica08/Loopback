# LoopBack: database scripts (Phase 2)

Run these in order in MySQL Workbench (File > Open SQL Script, then the lightning-bolt button).

| Order | File | What it does | Safe to re-run? |
|---|---|---|---|
| 1 | `01_schema.sql` | Drops and re-creates the `loopback` database: tables, constraints, indexes, views, function, triggers, reference data (areas, categories, status transitions) | Yes, but it **wipes everything** |
| 2 | `02_sample_data.sql` | Loads clearly labelled DEMO users, donations, needs and history | Only right after 01 |
| 3 | `03_reports.sql` | Dashboard and report queries. Run **one statement at a time** (Ctrl+Enter) | Yes (read-only) |
| 4 | `04_constraint_tests.sql` | 39 database-level tests; every test rolls back, so demo data stays intact | Yes |

Demo logins (all use the password `Demo@1234`, for local demos only):

| Role | Email |
|---|---|
| Admin | admin@demo.loopback.test |
| Donors | priya.donor@ / karthik.donor@ / meena.donor@demo.loopback.test |
| NGOs | asha.ngo@ / bright.ngo@ / kalvi.ngo@ / anbu.ngo@demo.loopback.test |
| NGO awaiting approval | newhorizon.ngo@demo.loopback.test |
| Volunteers | arun.vol@ / divya.vol@demo.loopback.test |
| Volunteer awaiting approval | ramesh.vol@demo.loopback.test |

Custom database error numbers (the Java layer will translate these into friendly messages):

| Code | Meaning |
|---|---|
| 5001 | Over-allocation: more than the available quantity was requested |
| 5002 | Illegal status change |
| 5003 | Donation is closed to new requests |
| 5004 | Wrong role or category |
| 5005 | Account not approved or not active |
| 5006 | Audit log is append-only |
| 5007 | Pickup slot is part of a plan and cannot be changed |
| 5008 | Delivery exceeds the agreed quantity |
| 5009 | Handover and receipt quantities differ; an admin must resolve it |
| 5010 | Withdrawal not allowed |
| 5011 | Cannot mark fully distributed |
| 5012 | Volunteer assignment needs a volunteer-assisted plan |
| 5013 | Quantity below what is already committed |
| 5014 | Field cannot be changed any more |
| 5015 | Only the recipient NGO can confirm a delivery |

Tested on MySQL 8.0.46. MySQL 8.0.16 or newer is required (older versions silently ignore CHECK constraints).
