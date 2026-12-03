# LoopBack: Smart Donation Recovery and Redistribution System

Status: **Phase 3B** (backend: accounts, donations, NGO needs and requests, no-overbooking reservations, pickup plans,
volunteer pickups, two-sided delivery confirmation with disputes, admin approvals, audit trail). The Recovery Engine
and matching arrive in Phase 3C; the web pages in Phase 4.

## One-time setup (Windows)
1. Make sure the database exists: run `sql/01_schema.sql` then `sql/02_sample_data.sql` in MySQL Workbench.
2. In `src/main/resources/`, copy `application-local.properties.example` to `application-local.properties`.
3. Open the new file and set `spring.datasource.password` (the password you gave the `loopback_app` MySQL user)
   and `loopback.jwt.secret` (any long random text, 32+ characters). This file is git-ignored.

## Run
Open a terminal in this folder (in VS Code: Terminal > New Terminal) and run:

    .\mvnw.cmd spring-boot:run

The first run downloads Maven and the libraries (a few minutes). When you see `Started LoopBackApplication`,
open http://localhost:8080/api/health. You should see `"status":"UP"` and `"database":"UP"`.

## Try the login (PowerShell)
    $body = '{"email":"priya.donor@demo.loopback.test","password":"Demo@1234"}'
    Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/auth/login -ContentType 'application/json' -Body $body

## Tests
    .\mvnw.cmd test            # unit tests (no database needed)
    .\mvnw.cmd test -Pdb       # also the database tests (needs the loopback database; set LOOPBACK_DB_PASSWORD first)

## Troubleshooting
| Message | Meaning / fix |
|---|---|
| `Access denied for user 'loopback_app'` | Wrong password in `application-local.properties`. |
| `Communications link failure` | MySQL is not running (start the MySQL80 service). |
| `Unknown database 'loopback'` | Run `sql/01_schema.sql` first. |
| `Port 8080 was already in use` | Close the other program, or add `server.port=8081` to `application-local.properties`. |
| `JAVA_HOME not defined` / wrong Java | Reopen the terminal after installing JDK 21; check `java -version`. |
| `loopback.jwt.secret must be at least 32 characters` | Make the secret longer. |

## What the backend can do now (Phase 3B)
Full list of endpoints: `docs/API.md`. In short:

| Who | Can do |
|---|---|
| Donor | offer a donation with pickup times, edit or withdraw it, accept or reject NGO requests, hand over items, see the full history |
| NGO | post needs, browse open donations (no private address), request a quantity, cancel a pending request, confirm what it received |
| Volunteer | see unclaimed pickups, claim one, report the pickup, hand items to each NGO |
| Admin | approve/reject/suspend accounts, assign volunteers, settle delivery disputes, see every donation |

Safety rules worth knowing (all tested):
* A donation can never be over-booked, even when several organisations ask at the same instant.
* Only items an NGO has **confirmed receiving** count as delivered. If its number differs from the giver's, an administrator settles it.
* Every change is written to an append-only history (`donation_events`) which nobody can edit.
* Every endpoint declares who may use it; a test fails if one forgets.

## Try the whole flow without a web page
With the app running, open a second PowerShell window in the project folder and run:

    .\docs\demo-flow.ps1

(If PowerShell refuses to run scripts: `Set-ExecutionPolicy -Scope Process Bypass`, then run it again.) It uses demo accounts, creates one demo donation, and prints its history. This script has not been run on a real Windows machine yet; if it errors, send me the message.

## More tests
    .\mvnw.cmd test -Pdb      # includes workflow tests; each one rolls back, so your demo data stays intact

The race tests (several threads at once) save real rows, so they are off by default. To run them:

    $env:LOOPBACK_ALLOW_COMMIT_TESTS = 'yes'
    $env:LOOPBACK_DB_PASSWORD = 'your loopback_app password'
    .\mvnw.cmd test -Pdb

Afterwards run `sql/01_schema.sql` and `sql/02_sample_data.sql` again in Workbench to get a clean demo database.
Database tests read the password from the environment variable `LOOPBACK_DB_PASSWORD` (default: empty), so set it first:
`$env:LOOPBACK_DB_PASSWORD = 'your loopback_app password'`.
