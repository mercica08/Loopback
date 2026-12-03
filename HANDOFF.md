# LoopBack handoff (state at end of this session)

DONE and verified in the sandbox against real MySQL 8 (98 tests pass: `mvn -Pdb test` equivalent):
- Phases 1-3B (schema, backend, auth, donations, requests, plans, deliveries, admin).
- Phase 3C: matching (`com.loopback.matching`: rules quantity 30 + urgency 25 + location 30 + pickup 15 = 100,
  Allocator), `RecoveryEngine`, `ProposalService`, `RecoveryScheduler`, `RecoveryController`, `RecoveryRepository`.
  Tests: `RecoveryDatabaseTest` (14), `MatchingServiceTest` (9), plus the older ones.
- Phase 4 first version: `src/main/resources/static/{index.html,app.css,app.js}`. Smoke-tested in a headless
  browser with mocked API responses (shapes dumped from the real services). NOT yet run against the real Spring Boot server.

NOT verified anywhere yet (needs the user's Windows run): Spring Boot 3.5 startup with the new beans, the controllers,
and the web pages against the live server.

TODO next:
1. User runs `.\mvnw.cmd spring-boot:run`, opens http://localhost:8080, signs in with demo buttons, fixes any bug found.
2. Recovery demo script `docs/recovery-demo.ps1` (donor creates donation -> NGO requests -> donor accepts ->
   donor reports collection failure -> NGO agrees to offer -> donor approves -> handover -> confirm).
3. Mark a few demo steps in the UI polish; admin "Overview" stats.
4. Phase 5: README update (recovery + web pages), docs/matching.md (worked example is in MatchingServiceTest.workedExample),
   a table mapping the 13 required scenarios to tests, mapping to OOP/DBMS course requirements, demo script for the viva.
