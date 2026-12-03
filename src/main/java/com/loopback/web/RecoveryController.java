package com.loopback.web;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.loopback.model.RecoveryTrigger;
import com.loopback.model.Role;
import com.loopback.repository.RequestRepository.RequestRow;
import com.loopback.security.AnyRole;
import com.loopback.security.AuthUser;
import com.loopback.security.RequiresRole;
import com.loopback.service.ProposalService;
import com.loopback.service.RecoveryEngine;
import com.loopback.service.RecoveryEngine.CaseView;
import com.loopback.service.RecoveryEngine.SweepResult;
import com.loopback.web.dto.ReasonInput;

/** Recovery: reporting a failed collection, answering proposals, and the administrator's view. */
@RestController
@RequestMapping("/api")
public class RecoveryController {

    private final RecoveryEngine engine;
    private final ProposalService proposals;

    public RecoveryController(RecoveryEngine engine, ProposalService proposals) {
        this.engine = engine;
        this.proposals = proposals;
    }

    /** Donor, organisation, assigned volunteer or admin reports that an accepted request will not be collected. */
    @PostMapping("/requests/{id}/collection-failed")
    @AnyRole
    public Map<String, Object> collectionFailed(AuthUser user, @PathVariable long id,
                                                @RequestBody(required = false) ReasonInput body) {
        return Map.of("caseId", engine.reportFailure(user, id, body == null ? null : body.reason()));
    }

    /** Recovery cases and every matching attempt of one donation (its donor or an admin). */
    @GetMapping("/donations/{id}/recovery")
    @AnyRole
    public List<CaseView> forDonation(AuthUser user, @PathVariable long id) {
        return engine.casesForDonation(user, id);
    }

    // ---- organisations --------------------------------------------------------------------------------------

    @GetMapping("/recovery/offers")
    @RequiresRole(Role.NGO)
    public List<RequestRow> offers(AuthUser user) {
        return proposals.offersForNgo(user);
    }

    @PostMapping("/recovery/offers/{requestId}/agree")
    @RequiresRole(Role.NGO)
    public Map<String, Object> agree(AuthUser user, @PathVariable long requestId) {
        proposals.ngoAgree(user, requestId);
        return Map.of("ok", true);
    }

    @PostMapping("/recovery/offers/{requestId}/decline")
    @RequiresRole(Role.NGO)
    public Map<String, Object> decline(AuthUser user, @PathVariable long requestId,
                                       @RequestBody(required = false) ReasonInput body) {
        proposals.ngoDecline(user, requestId, body == null ? null : body.reason());
        return Map.of("ok", true);
    }

    // ---- donors ---------------------------------------------------------------------------------------------

    @PostMapping("/recovery/plans/{planId}/approve")
    @RequiresRole(Role.DONOR)
    public Map<String, Object> approve(AuthUser user, @PathVariable long planId) {
        proposals.donorApprove(user, planId);
        return Map.of("ok", true);
    }

    @PostMapping("/recovery/plans/{planId}/decline")
    @RequiresRole(Role.DONOR)
    public Map<String, Object> declinePlan(AuthUser user, @PathVariable long planId,
                                           @RequestBody(required = false) ReasonInput body) {
        proposals.donorDecline(user, planId, body == null ? null : body.reason());
        return Map.of("ok", true);
    }

    // ---- administrators -------------------------------------------------------------------------------------

    @GetMapping("/admin/recovery")
    @RequiresRole(Role.ADMIN)
    public List<CaseView> unfinished(AuthUser user) {
        return engine.unfinishedCases();
    }

    /** "Run recovery now": expire, fail overdue plans, drop dead proposals and re-try every open case. */
    @PostMapping("/admin/recovery/run")
    @RequiresRole(Role.ADMIN)
    public SweepResult runNow(AuthUser user) {
        return engine.sweep(true);
    }

    @PostMapping("/admin/recovery/cases/{caseId}/attempt")
    @RequiresRole(Role.ADMIN)
    public Map<String, Object> attemptOne(AuthUser user, @PathVariable long caseId) {
        return Map.of("proposed", engine.attempt(caseId, RecoveryTrigger.ADMIN_MANUAL));
    }
}
