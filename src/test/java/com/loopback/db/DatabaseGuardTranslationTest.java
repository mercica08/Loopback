package com.loopback.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

import com.loopback.exception.BusinessException;
import com.loopback.exception.DbErrorTranslator;
import com.loopback.model.DonationStatus;
import com.loopback.model.RequestOrigin;

/**
 * The database's own safety rules (triggers) must still hold if somebody bypasses the Java checks,
 * and DbErrorTranslator must turn the raw errors into friendly ones.
 */
@Tag("db")
class DatabaseGuardTranslationTest {

    private final TestApp app = new TestApp();

    private String codeOf(Runnable action) {
        DataAccessException e = assertThrows(DataAccessException.class, action::run);
        RuntimeException translated = DbErrorTranslator.translate(e);
        return translated instanceof BusinessException b ? b.getCode() : "UNTRANSLATED:" + e.getMessage();
    }

    @Test
    void overAllocationIsStoppedByTheDatabaseItself() {
        app.tx.runAndRollback(() -> {
            long id = app.newDonation(10, true);
            LocalDateTime now = LocalDateTime.now(app.clock);
            app.requests.insert(id, app.ngo(1).ngoId(), null, RequestOrigin.NGO_REQUEST, 8, now, now, now.plusHours(72));
            // bypass RequestService completely: the trigger must still refuse
            assertEquals("OVER_ALLOCATION", codeOf(() ->
                    app.requests.insert(id, app.ngo(2).ngoId(), null, RequestOrigin.NGO_REQUEST, 3, now, now, now.plusHours(72))));
        });
    }

    @Test
    void illegalStatusJumpIsStoppedByTheDatabase() {
        app.tx.runAndRollback(() -> {
            long id = app.newDonation(10, true);
            assertEquals("ILLEGAL_STATUS_CHANGE", codeOf(() -> app.donations.updateStatus(id, DonationStatus.COLLECTED)));
        });
    }

    @Test
    void auditTrailCannotBeEditedOrDeleted() {
        app.tx.runAndRollback(() -> {
            long id = app.newDonation(10, true);
            assertEquals("AUDIT_APPEND_ONLY", codeOf(() ->
                    app.jdbc.update("DELETE FROM donation_events WHERE donation_id = ?", id)));
            assertEquals("AUDIT_APPEND_ONLY", codeOf(() ->
                    app.jdbc.update("UPDATE donation_events SET quantity = 999 WHERE donation_id = ?", id)));
        });
    }

    @Test
    void duplicateAuditKeyIsIgnoredByAppendOnce() {
        app.tx.runAndRollback(() -> {
            long id = app.newDonation(10, true);
            String key = "TEST:ONCE:" + id;
            org.junit.jupiter.api.Assertions.assertTrue(app.events.appendOnce(id, null, null,
                    com.loopback.model.EventType.DONATION_UPDATED, null, null, null, null, null, key));
            org.junit.jupiter.api.Assertions.assertFalse(app.events.appendOnce(id, null, null,
                    com.loopback.model.EventType.DONATION_UPDATED, null, null, null, null, null, key));
            assertEquals(1, app.events.countByType(id, com.loopback.model.EventType.DONATION_UPDATED));
        });
    }

    @Test
    void suspendedAccountCannotCreateRequests() {
        app.tx.runAndRollback(() -> {
            long id = app.newDonation(10, true);
            long pendingUser = app.users.findAuthRow("newhorizon.ngo@demo.loopback.test").orElseThrow().userId();
            long pendingNgo = ((com.loopback.model.RecipientOrganization) app.users.findById(pendingUser).orElseThrow()).getNgoId();
            LocalDateTime now = LocalDateTime.now(app.clock);
            assertEquals("ACCOUNT_NOT_APPROVED", codeOf(() ->
                    app.requests.insert(id, pendingNgo, null, RequestOrigin.NGO_REQUEST, 1, now, now, now.plusHours(72))));
        });
    }
}
