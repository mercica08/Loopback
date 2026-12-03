package com.loopback.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Service;

import com.loopback.config.TxRunner;
import com.loopback.exception.BusinessException;
import com.loopback.model.Donation;
import com.loopback.model.RecipientNeed;
import com.loopback.model.Urgency;
import com.loopback.repository.NeedRepository;
import com.loopback.repository.ReferenceRepository;
import com.loopback.security.AuthUser;
import com.loopback.util.Validator;
import com.loopback.web.dto.CreateNeedRequest;

/** What an NGO is looking for. The matching engine (Phase 3C) reads these. */
@Service
public class NeedService {

    private final NeedRepository needs;
    private final ReferenceRepository reference;
    private final RecoveryEngine recoveryEngine;
    private final TxRunner tx;
    private final Clock clock;

    public NeedService(NeedRepository needs, ReferenceRepository reference, TxRunner tx, Clock clock,
                       RecoveryEngine recoveryEngine) {
        this.recoveryEngine = recoveryEngine;
        this.needs = needs;
        this.reference = reference;
        this.tx = tx;
        this.clock = clock;
    }

    public long create(AuthUser ngo, CreateNeedRequest in) {
        LocalDateTime now = LocalDateTime.now(clock);
        Validator v = new Validator();
        v.check(in.categoryId() != null && reference.findCategories().stream().anyMatch(c -> c.id() == in.categoryId()),
                "categoryId", "Choose a valid category");
        v.maxLength("description", in.description(), 255);
        v.range("quantityNeeded", in.quantityNeeded(), 1, Donation.MAX_QUANTITY);
        v.check(in.neededBy() != null && !in.neededBy().isBefore(now.toLocalDate()), "neededBy",
                "Choose today or a future date");
        Urgency urgency = null;
        try {
            urgency = Urgency.valueOf(in.urgency() == null ? "" : in.urgency().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            v.check(false, "urgency", "Choose LOW, MEDIUM or HIGH");
        }
        v.throwIfInvalid();
        Urgency chosen = urgency;
        String description = in.description() == null || in.description().isBlank() ? null : in.description().trim();
        LocalDate neededBy = in.neededBy();
        long needId = tx.run(() -> needs.insert(ngo.ngoId(), in.categoryId(), description, in.quantityNeeded(), chosen,
                neededBy, now));
        // A new need may give a waiting recovery case somewhere to go. A problem there must never undo the need.
        try {
            recoveryEngine.onNewNeed(in.categoryId());
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(NeedService.class).error("Re-matching after a new need failed", e);
        }
        return needId;
    }

    public List<RecipientNeed> listMine(AuthUser ngo) {
        return needs.findByNgo(ngo.ngoId());
    }

    public void close(AuthUser ngo, long needId) {
        tx.runVoid(() -> {
            RecipientNeed n = needs.findById(needId).filter(x -> x.ngoId() == ngo.ngoId())
                    .orElseThrow(() -> BusinessException.notFound("Need not found"));
            if (!needs.close(n.id(), LocalDateTime.now(clock))) {
                throw BusinessException.conflict("ALREADY_CLOSED", "This need is already closed.");
            }
        });
    }
}
