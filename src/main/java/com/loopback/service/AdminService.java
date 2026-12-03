package com.loopback.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Service;

import com.loopback.config.TxRunner;
import com.loopback.exception.BusinessException;
import com.loopback.model.AccountStatus;
import com.loopback.model.Role;
import com.loopback.model.User;
import com.loopback.repository.UserRepository;
import com.loopback.repository.UserRepository.AccountRow;
import com.loopback.security.AuthUser;

/** Account approval for NGOs and volunteers, and suspension of any non-admin account. */
@Service
public class AdminService {

    public enum Action { APPROVE, REJECT, SUSPEND, REACTIVATE }

    private final UserRepository users;
    private final NotificationService notifications;
    private final TxRunner tx;
    private final Clock clock;

    public AdminService(UserRepository users, NotificationService notifications, TxRunner tx, Clock clock) {
        this.users = users;
        this.notifications = notifications;
        this.tx = tx;
        this.clock = clock;
    }

    public List<AccountRow> listByStatus(String status) {
        AccountStatus s;
        try {
            s = AccountStatus.valueOf(status == null ? "PENDING" : status.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_STATUS", "Unknown status");
        }
        return users.findAccountsByStatus(s);
    }

    public void decide(AuthUser admin, long targetUserId, String actionText) {
        Action action;
        try {
            action = Action.valueOf(actionText == null ? "" : actionText.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_ACTION", "Unknown action");
        }
        tx.runVoid(() -> {
            User target = users.findById(targetUserId).orElseThrow(() -> BusinessException.notFound("User not found"));
            if (target.getRole() == Role.ADMIN) {
                throw BusinessException.forbidden("ADMIN_PROTECTED", "Administrator accounts cannot be changed here.");
            }
            AccountStatus next = switch (action) {
                case APPROVE, REACTIVATE -> AccountStatus.ACTIVE;
                case REJECT -> AccountStatus.REJECTED;
                case SUSPEND -> AccountStatus.SUSPENDED;
            };
            if ((action == Action.APPROVE && target.getStatus() != AccountStatus.PENDING)
                    || (action == Action.REACTIVATE && target.getStatus() != AccountStatus.SUSPENDED)
                    || !target.getStatus().canMoveTo(next)) {
                throw BusinessException.conflict("ILLEGAL_STATE",
                        "A " + target.getStatus() + " account cannot be changed with " + action + ".");
            }
            target.changeStatus(next);
            boolean approving = action == Action.APPROVE;
            users.updateStatus(targetUserId, next, approving ? admin.userId() : null,
                    approving ? LocalDateTime.now(clock) : null);
            String text = switch (action) {
                case APPROVE -> "Your account was approved. You can log in now.";
                case REJECT -> "Your registration was not approved.";
                case SUSPEND -> "Your account was suspended by an administrator.";
                case REACTIVATE -> "Your account is active again.";
            };
            notifications.notifyUser(targetUserId, null, "ACCOUNT_" + action.name(), "Account update", text);
        });
    }
}
