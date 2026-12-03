package com.loopback.web;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.loopback.model.RecipientNeed;
import com.loopback.model.Role;
import com.loopback.security.AuthUser;
import com.loopback.security.RequiresRole;
import com.loopback.service.NeedService;
import com.loopback.web.dto.CreateNeedRequest;

@RestController
@RequestMapping("/api/ngo/needs")
public class NeedController {

    private final NeedService needs;

    public NeedController(NeedService needs) {
        this.needs = needs;
    }

    @GetMapping
    @RequiresRole(Role.NGO)
    public List<RecipientNeed> list(AuthUser user) {
        return needs.listMine(user);
    }

    @PostMapping
    @RequiresRole(Role.NGO)
    public ResponseEntity<Map<String, Object>> create(AuthUser user, @RequestBody CreateNeedRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", needs.create(user, body)));
    }

    @PostMapping("/{id}/close")
    @RequiresRole(Role.NGO)
    public Map<String, Object> close(AuthUser user, @PathVariable long id) {
        needs.close(user, id);
        return Map.of("ok", true);
    }
}
