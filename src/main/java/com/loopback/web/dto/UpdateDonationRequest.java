package com.loopback.web.dto;

public record UpdateDonationRequest(String description, String handlingInstructions, String pickupAddress,
                                    Integer totalQuantity) {
}
