package com.loopback.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.loopback.security.AnyRole;
import com.loopback.security.AuthUser;
import com.loopback.service.AuthService;
import com.loopback.web.dto.UserView;

@RestController
@RequestMapping("/api/me")
public class MeController {

    private final AuthService auth;

    public MeController(AuthService auth) {
        this.auth = auth;
    }

    /** Any logged-in user (no @RequiresRole), but a valid token is mandatory because of the AuthUser parameter. */
    @AnyRole
    @GetMapping
    public UserView me(AuthUser user) {
        return auth.currentUser(user);
    }
}
