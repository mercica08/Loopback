package com.loopback.model;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Something an NGO is looking for. coveredQuantity comes from the view v_need_balance, not from a stored column. */
public record RecipientNeed(long id, long ngoId, int categoryId, String description, int quantityNeeded,
                            Urgency urgency, LocalDate neededBy, NeedStatus status, LocalDateTime createdAt,
                            int committedQuantity, int remainingQuantity) {
}
