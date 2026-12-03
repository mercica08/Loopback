package com.loopback.web;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.loopback.model.Role;
import com.loopback.repository.DonationRepository.Overview;
import com.loopback.repository.EventRepository.EventRow;
import com.loopback.repository.RequestRepository.RequestRow;
import com.loopback.security.AnyRole;
import com.loopback.security.AuthUser;
import com.loopback.security.RequiresRole;
import com.loopback.service.DonationService;
import com.loopback.service.PlanService;
import com.loopback.service.RequestService;
import com.loopback.web.dto.AcceptRequestsInput;
import com.loopback.web.dto.CreateDonationRequest;
import com.loopback.web.dto.CreateRequestInput;
import com.loopback.web.dto.DonationDetail;
import com.loopback.web.dto.SlotInput;
import com.loopback.web.dto.UpdateDonationRequest;

@RestController
@RequestMapping("/api/donations")
public class DonationController {

    private final DonationService donations;
    private final RequestService requests;
    private final PlanService plans;

    public DonationController(DonationService donations, RequestService requests, PlanService plans) {
        this.donations = donations;
        this.requests = requests;
        this.plans = plans;
    }

    @PostMapping
    @RequiresRole(Role.DONOR)
    public ResponseEntity<Map<String, Object>> create(AuthUser user, @RequestBody CreateDonationRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", donations.create(user, body)));
    }

    @GetMapping("/mine")
    @RequiresRole(Role.DONOR)
    public List<Overview> mine(AuthUser user) {
        return donations.listMine(user);
    }

    @GetMapping("/browse")
    @RequiresRole(Role.NGO)
    public List<Overview> browse(AuthUser user, @RequestParam(required = false) Integer categoryId,
                                 @RequestParam(required = false) Integer areaId) {
        return donations.browse(categoryId, areaId);
    }

    @GetMapping
    @RequiresRole(Role.ADMIN)
    public List<Overview> all(AuthUser user, @RequestParam(required = false) String status) {
        return donations.listAll(status);
    }

    @GetMapping("/{id}")
    @AnyRole
    public DonationDetail detail(AuthUser user, @PathVariable long id) {
        return donations.detail(user, id);
    }

    @PutMapping("/{id}")
    @RequiresRole(Role.DONOR)
    public Map<String, Object> update(AuthUser user, @PathVariable long id, @RequestBody UpdateDonationRequest body) {
        donations.update(user, id, body);
        return Map.of("ok", true);
    }

    @PostMapping("/{id}/slots")
    @RequiresRole(Role.DONOR)
    public Map<String, Object> addSlot(AuthUser user, @PathVariable long id, @RequestBody SlotInput body) {
        return Map.of("slotId", donations.addSlot(user, id, body));
    }

    @PostMapping("/{id}/withdraw")
    @RequiresRole(Role.DONOR)
    public Map<String, Object> withdraw(AuthUser user, @PathVariable long id) {
        donations.withdraw(user, id);
        return Map.of("ok", true);
    }

    @GetMapping("/{id}/timeline")
    @RequiresRole({Role.DONOR, Role.ADMIN})
    public List<EventRow> timeline(AuthUser user, @PathVariable long id) {
        return donations.timeline(user, id);
    }

    @GetMapping("/{id}/requests")
    @RequiresRole({Role.DONOR, Role.ADMIN})
    public List<RequestRow> requestsOf(AuthUser user, @PathVariable long id) {
        return requests.listForDonation(user, id);
    }

    @PostMapping("/{id}/requests")
    @RequiresRole(Role.NGO)
    public ResponseEntity<Map<String, Object>> request(AuthUser user, @PathVariable long id,
                                                       @RequestBody CreateRequestInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", requests.create(user, id, body)));
    }

    @PostMapping("/{id}/accept")
    @RequiresRole(Role.DONOR)
    public Map<String, Object> accept(AuthUser user, @PathVariable long id, @RequestBody AcceptRequestsInput body) {
        return Map.of("planIds", plans.acceptRequests(user, id, body));
    }
}
