package com.loopback.web;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.loopback.model.Role;
import com.loopback.repository.DeliveryRepository.DisputeRow;
import com.loopback.repository.UserRepository.AccountRow;
import com.loopback.security.AuthUser;
import com.loopback.security.RequiresRole;
import com.loopback.service.AdminService;
import com.loopback.service.DeliveryService;
import com.loopback.web.dto.ResolveDisputeInput;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final AdminService admin;
    private final DeliveryService deliveries;

    public AdminController(AdminService admin, DeliveryService deliveries) {
        this.admin = admin;
        this.deliveries = deliveries;
    }

    /** status = PENDING (default), ACTIVE, SUSPENDED or REJECTED. */
    @GetMapping("/accounts")
    @RequiresRole(Role.ADMIN)
    public List<AccountRow> accounts(AuthUser user, @RequestParam(required = false) String status) {
        return admin.listByStatus(status);
    }

    /** action = approve, reject, suspend or reactivate. */
    @PostMapping("/accounts/{userId}/{action}")
    @RequiresRole(Role.ADMIN)
    public Map<String, Object> decide(AuthUser user, @PathVariable long userId, @PathVariable String action) {
        admin.decide(user, userId, action);
        return Map.of("ok", true);
    }

    @GetMapping("/disputes")
    @RequiresRole(Role.ADMIN)
    public List<DisputeRow> disputes(AuthUser user, @RequestParam(defaultValue = "true") boolean openOnly) {
        return deliveries.listDisputes(openOnly);
    }

    @PostMapping("/disputes/{recordId}/resolve")
    @RequiresRole(Role.ADMIN)
    public Map<String, Object> resolve(AuthUser user, @PathVariable long recordId, @RequestBody ResolveDisputeInput body) {
        deliveries.resolveDispute(user, recordId, body.finalQuantity(), body.note());
        return Map.of("ok", true);
    }
}
