package com.loopback.web.dto;

import java.util.List;

import com.loopback.model.DonationSlot;
import com.loopback.repository.DonationRepository.Overview;
import com.loopback.repository.PlanRepository.PlanRow;
import com.loopback.repository.RequestRepository.RequestRow;

/** Everything the donation page shows. What is filled in depends on who is looking (see DonationService). */
public record DonationDetail(Overview donation, List<DonationSlot> slots, List<RequestRow> requests,
                             List<PlanRow> plans) {
}
