package com.loopback.web;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.loopback.model.Role;
import com.loopback.repository.PlanRepository.PlanRow;
import com.loopback.security.AnyRole;
import com.loopback.security.AuthUser;
import com.loopback.security.RequiresRole;
import com.loopback.service.DeliveryService;
import com.loopback.service.PlanService;
import com.loopback.web.dto.AssignInput;
import com.loopback.web.dto.QuantityInput;

@RestController
@RequestMapping("/api/plans")
public class PlanController {

    private final PlanService plans;
    private final DeliveryService deliveries;

    public PlanController(PlanService plans, DeliveryService deliveries) {
        this.plans = plans;
        this.deliveries = deliveries;
    }

    @GetMapping("/open")
    @RequiresRole({Role.VOLUNTEER, Role.ADMIN})
    public List<PlanRow> open(AuthUser user) {
        return plans.openPlans();
    }

    @GetMapping("/mine")
    @RequiresRole(Role.VOLUNTEER)
    public List<PlanRow> mine(AuthUser user) {
        return plans.myTasks(user);
    }

    @GetMapping("/{id}")
    @AnyRole
    public PlanRow detail(AuthUser user, @PathVariable long id) {
        return plans.detail(user, id);
    }

    /** The organisations and quantities inside one plan (only people involved in it). */
    @GetMapping("/{id}/requests")
    @AnyRole
    public List<com.loopback.repository.RequestRepository.RequestRow> requestsOf(AuthUser user, @PathVariable long id) {
        return plans.requestsOf(user, id);
    }

    @PostMapping("/{id}/claim")
    @RequiresRole(Role.VOLUNTEER)
    public Map<String, Object> claim(AuthUser user, @PathVariable long id) {
        plans.claim(user, id);
        return Map.of("ok", true);
    }

    @PostMapping("/{id}/release")
    @RequiresRole(Role.VOLUNTEER)
    public Map<String, Object> release(AuthUser user, @PathVariable long id) {
        plans.release(user, id);
        return Map.of("ok", true);
    }

    @PostMapping("/{id}/pickup")
    @RequiresRole(Role.VOLUNTEER)
    public Map<String, Object> pickup(AuthUser user, @PathVariable long id, @RequestBody QuantityInput body) {
        plans.pickup(user, id, body.quantity());
        return Map.of("ok", true);
    }

    @PostMapping("/{id}/donor-confirm")
    @RequiresRole(Role.DONOR)
    public Map<String, Object> donorConfirm(AuthUser user, @PathVariable long id) {
        plans.donorConfirmPickup(user, id);
        return Map.of("ok", true);
    }

    /** DIRECT plan: the donor reports handing the items to the organisation. */
    @PostMapping("/{id}/handover")
    @RequiresRole(Role.DONOR)
    public Map<String, Object> handover(AuthUser user, @PathVariable long id, @RequestBody QuantityInput body) {
        return Map.of("recordId", deliveries.handoverDirect(user, id, body.quantity()));
    }

    @PostMapping("/{id}/assign")
    @RequiresRole(Role.ADMIN)
    public Map<String, Object> assign(AuthUser user, @PathVariable long id, @RequestBody AssignInput body) {
        plans.adminAssign(user, id, body.volunteerId());
        return Map.of("ok", true);
    }
}
