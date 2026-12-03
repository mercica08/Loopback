package com.loopback.exception;

import java.sql.SQLException;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;

/**
 * The database has its own safety rules (triggers with error numbers 5001-5015, unique keys ...).
 * If one fires, this class converts the raw SQL error into a friendly BusinessException.
 * This is the second line of defence: the Java services check first, the database has the last word.
 */
public final class DbErrorTranslator {

    private DbErrorTranslator() {
    }

    public static RuntimeException translate(DataAccessException ex) {
        SQLException sql = findSql(ex);
        int code = sql == null ? 0 : sql.getErrorCode();
        String text = sql == null || sql.getMessage() == null ? "" : sql.getMessage();
        switch (code) {
            case 5001:
                return BusinessException.conflict("OVER_ALLOCATION", "That quantity is no longer available.");
            case 5002:
                return BusinessException.conflict("ILLEGAL_STATUS_CHANGE", "That status change is not allowed.");
            case 5003:
                return BusinessException.conflict("DONATION_CLOSED", "This donation is not open for new requests.");
            case 5004:
                return BusinessException.forbidden("WRONG_ROLE", "This account cannot do that.");
            case 5005:
                return BusinessException.forbidden("ACCOUNT_NOT_APPROVED", "The account is not approved or not active.");
            case 5006:
                return BusinessException.conflict("AUDIT_APPEND_ONLY", "History records cannot be changed.");
            case 5007:
                return BusinessException.conflict("SLOT_LOCKED", "That pickup slot is already part of a plan.");
            case 5008:
                return BusinessException.conflict("DELIVERY_TOO_LARGE", "The delivery is more than was agreed.");
            case 5009:
                return BusinessException.conflict("QUANTITY_MISMATCH", "The quantities differ; an administrator must resolve it.");
            case 5010:
                return BusinessException.conflict("WITHDRAWAL_NOT_ALLOWED", "This donation cannot be withdrawn now.");
            case 5011:
                return BusinessException.conflict("NOT_FULLY_DELIVERED", "Not everything has been delivered yet.");
            case 5012:
                return BusinessException.conflict("PLAN_NEEDS_VOLUNTEER_TYPE", "A volunteer can only join a volunteer-assisted plan.");
            case 5013:
                return BusinessException.conflict("QUANTITY_BELOW_COMMITTED", "The quantity is lower than what is already committed.");
            case 5014:
                return BusinessException.conflict("FIELD_LOCKED", "That field can no longer be changed.");
            case 5015:
                return BusinessException.forbidden("ONLY_RECIPIENT_CONFIRMS", "Only the receiving NGO can confirm a delivery.");
            default:
                break;
        }
        if (ex instanceof DuplicateKeyException || code == 1062) {
            if (text.contains("uq_users_email")) {
                return BusinessException.conflict("EMAIL_TAKEN", "An account with this email already exists.");
            }
            return BusinessException.conflict("DUPLICATE", "That record already exists (or is already active).");
        }
        if (code == 1213 || code == 1205) {
            return BusinessException.conflict("BUSY", "The system was busy. Please try again.");
        }
        return ex;
    }

    private static SQLException findSql(Throwable t) {
        while (t != null) {
            if (t instanceof SQLException s) {
                return s;
            }
            t = t.getCause();
        }
        return null;
    }
}
