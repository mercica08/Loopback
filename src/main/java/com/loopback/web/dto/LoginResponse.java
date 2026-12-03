package com.loopback.web.dto;

public record LoginResponse(String token, UserView user) {
}
