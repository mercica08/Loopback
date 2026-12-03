package com.loopback.web.dto;

import java.util.List;

public record CreateDonationRequest(Integer categoryId, String itemName, String description, String condition,
                                    Integer totalQuantity, Boolean allowSplit, Integer areaId, String pickupAddress,
                                    String handlingInstructions, List<SlotInput> slots) {
}
