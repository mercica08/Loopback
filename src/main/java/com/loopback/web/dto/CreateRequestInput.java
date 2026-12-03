package com.loopback.web.dto;

/** An NGO asks for a quantity of a donation, optionally linked to one of its needs. */
public record CreateRequestInput(Integer quantity, Long needId) {
}
