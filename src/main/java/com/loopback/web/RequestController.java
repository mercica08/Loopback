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
import com.loopback.repository.RequestRepository.RequestRow;
import com.loopback.security.AuthUser;
import com.loopback.security.RequiresRole;
import com.loopback.service.DeliveryService;
import com.loopback.service.RequestService;
import com.loopback.web.dto.QuantityInput;
import com.loopback.web.dto.ReasonInput;

@RestController
@RequestMapping("/api/requests")
public class RequestController {

    private final RequestService requests;
    private final DeliveryService deliveries;

    public RequestController(RequestService requests, DeliveryService deliveries) {
        this.requests = requests;
        this.deliveries = deliveries;
    }

    @GetMapping("/mine")
    @RequiresRole(Role.NGO)
    public List<RequestRow> mine(AuthUser user) {
        return requests.listForNgo(user);
    }

    @PostMapping("/{id}/cancel")
    @RequiresRole(Role.NGO)
    public Map<String, Object> cancel(AuthUser user, @PathVariable long id) {
        requests.cancel(user, id);
        return Map.of("ok", true);
    }

    @PostMapping("/{id}/reject")
    @RequiresRole(Role.DONOR)
    public Map<String, Object> reject(AuthUser user, @PathVariable long id, @RequestBody(required = false) ReasonInput body) {
        requests.reject(user, id, body == null ? null : body.reason());
        return Map.of("ok", true);
    }

    /** A volunteer reports handing items to the organisation that made this request. */
    @PostMapping("/{id}/handover")
    @RequiresRole(Role.VOLUNTEER)
    public Map<String, Object> handover(AuthUser user, @PathVariable long id, @RequestBody QuantityInput body) {
        return Map.of("recordId", deliveries.handoverByVolunteer(user, id, body.quantity()));
    }
}
