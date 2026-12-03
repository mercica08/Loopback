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
import com.loopback.repository.DeliveryRepository.RecordRow;
import com.loopback.security.AuthUser;
import com.loopback.security.RequiresRole;
import com.loopback.service.DeliveryService;
import com.loopback.web.dto.QuantityInput;

@RestController
@RequestMapping("/api/deliveries")
public class DeliveryController {

    private final DeliveryService deliveries;

    public DeliveryController(DeliveryService deliveries) {
        this.deliveries = deliveries;
    }

    @GetMapping("/mine")
    @RequiresRole(Role.NGO)
    public List<RecordRow> mine(AuthUser user) {
        return deliveries.listForNgo(user);
    }

    /** The receiving NGO states how many items it really received. */
    @PostMapping("/{recordId}/confirm")
    @RequiresRole(Role.NGO)
    public Map<String, Object> confirm(AuthUser user, @PathVariable long recordId, @RequestBody QuantityInput body) {
        return Map.of("status", deliveries.confirmReceipt(user, recordId, body.quantity()).name());
    }
}
