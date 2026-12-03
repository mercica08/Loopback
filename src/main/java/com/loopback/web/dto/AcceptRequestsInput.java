package com.loopback.web.dto;

import java.util.List;

/** Donor accepts one or more PENDING requests and picks one of the offered pickup slots. */
public record AcceptRequestsInput(List<Long> requestIds, Long slotId, Boolean consolidate) {
}
