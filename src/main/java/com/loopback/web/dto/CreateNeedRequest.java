package com.loopback.web.dto;

import java.time.LocalDate;

public record CreateNeedRequest(Integer categoryId, String description, Integer quantityNeeded, String urgency,
                                LocalDate neededBy) {
}
