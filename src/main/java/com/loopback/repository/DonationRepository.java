package com.loopback.repository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.loopback.model.Donation;
import com.loopback.model.DonationSlot;
import com.loopback.model.DonationStatus;
import com.loopback.model.ItemCondition;
import com.loopback.model.QuantitySnapshot;

@Repository
public class DonationRepository {

    /** One row of the listing pages (from the view v_donation_overview). Address is added only when allowed. */
    public record Overview(long id, String itemName, String description, String condition, String status,
                           boolean allowSplit, LocalDateTime createdAt, String pickupAddress,
                           String handlingInstructions, int categoryId, String categoryName, int areaId,
                           String areaName, String zone, long donorId, String donorName, boolean demo,
                           int totalQuantity, int heldQuantity, int deliveredQuantity, int availableQuantity,
                           int remainingStock) {

        /** Same row without the private address and instructions (what other users may see). */
        public Overview withoutPrivateDetails() {
            return new Overview(id, itemName, description, condition, status, allowSplit, createdAt, null, null,
                    categoryId, categoryName, areaId, areaName, zone, donorId, donorName, demo, totalQuantity,
                    heldQuantity, deliveredQuantity, availableQuantity, remainingStock);
        }
    }

    private static final String DONATION_COLUMNS = "donation_id, donor_id, category_id, item_name, description,"
            + " item_condition, total_quantity, allow_split, area_id, pickup_address, handling_instructions,"
            + " status, created_at";

    private static final RowMapper<Donation> DONATION_MAPPER = (rs, i) -> new Donation(rs.getLong("donation_id"),
            rs.getLong("donor_id"), rs.getInt("category_id"), rs.getString("item_name"), rs.getString("description"),
            ItemCondition.valueOf(rs.getString("item_condition")), rs.getInt("total_quantity"),
            rs.getBoolean("allow_split"), rs.getInt("area_id"), rs.getString("pickup_address"),
            rs.getString("handling_instructions"), DonationStatus.valueOf(rs.getString("status")),
            JdbcSupport.ts(rs, "created_at"));

    private static final RowMapper<Overview> OVERVIEW_MAPPER = (rs, i) -> new Overview(rs.getLong("donation_id"),
            rs.getString("item_name"), rs.getString("description"), rs.getString("item_condition"),
            rs.getString("status"), rs.getBoolean("allow_split"), JdbcSupport.ts(rs, "created_at"),
            rs.getString("pickup_address"), rs.getString("handling_instructions"), rs.getInt("category_id"),
            rs.getString("category_name"), rs.getInt("area_id"), rs.getString("area_name"), rs.getString("zone"),
            rs.getLong("donor_id"), rs.getString("donor_name"), rs.getBoolean("is_demo"),
            rs.getInt("total_quantity"), rs.getInt("held_quantity"), rs.getInt("delivered_quantity"),
            rs.getInt("available_quantity"), rs.getInt("remaining_stock"));

    private final JdbcTemplate jdbc;

    public DonationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(long donorId, int categoryId, String itemName, String description, ItemCondition condition,
                       int totalQuantity, boolean allowSplit, int areaId, String pickupAddress, String handling) {
        return JdbcSupport.insertAndGetId(jdbc,
                "INSERT INTO donations (donor_id, category_id, item_name, description, item_condition, total_quantity,"
                        + " allow_split, area_id, pickup_address, handling_instructions) VALUES (?,?,?,?,?,?,?,?,?,?)",
                donorId, categoryId, itemName, description, condition.name(), totalQuantity, allowSplit, areaId,
                pickupAddress, handling);
    }

    public long insertSlot(long donationId, LocalDateTime start, LocalDateTime end) {
        return JdbcSupport.insertAndGetId(jdbc,
                "INSERT INTO donation_pickup_slots (donation_id, slot_start, slot_end) VALUES (?,?,?)",
                donationId, start, end);
    }

    public Optional<Donation> findById(long id) {
        return jdbc.query("SELECT " + DONATION_COLUMNS + " FROM donations WHERE donation_id = ?", DONATION_MAPPER, id)
                .stream().findFirst();
    }

    /**
     * Reads the donation AND locks its row until the transaction ends. Every method that changes stock first calls
     * this, so two people can never change the same donation at the same moment.
     */
    public Optional<Donation> lockById(long id) {
        return jdbc.query("SELECT " + DONATION_COLUMNS + " FROM donations WHERE donation_id = ? FOR UPDATE",
                DONATION_MAPPER, id).stream().findFirst();
    }

    public List<DonationSlot> findSlots(long donationId) {
        return jdbc.query("SELECT slot_id, donation_id, slot_start, slot_end FROM donation_pickup_slots"
                        + " WHERE donation_id = ? ORDER BY slot_start",
                (rs, i) -> new DonationSlot(rs.getLong("slot_id"), rs.getLong("donation_id"),
                        JdbcSupport.ts(rs, "slot_start"), JdbcSupport.ts(rs, "slot_end")),
                donationId);
    }

    public Optional<DonationSlot> findSlot(long donationId, long slotId) {
        return jdbc.query("SELECT slot_id, donation_id, slot_start, slot_end FROM donation_pickup_slots"
                        + " WHERE donation_id = ? AND slot_id = ?",
                (rs, i) -> new DonationSlot(rs.getLong("slot_id"), rs.getLong("donation_id"),
                        JdbcSupport.ts(rs, "slot_start"), JdbcSupport.ts(rs, "slot_end")),
                donationId, slotId).stream().findFirst();
    }

    /** Quantities straight from the view v_donation_quantities (the single source of truth). */
    public QuantitySnapshot quantities(long donationId) {
        return jdbc.queryForObject(
                "SELECT total_quantity, held_quantity, delivered_quantity FROM v_donation_quantities WHERE donation_id = ?",
                (rs, i) -> QuantitySnapshot.of(rs.getInt("total_quantity"), rs.getInt("held_quantity"),
                        rs.getInt("delivered_quantity")),
                donationId);
    }

    public void updateStatus(long donationId, DonationStatus status) {
        jdbc.update("UPDATE donations SET status = ? WHERE donation_id = ?", status.name(), donationId);
    }

    public void updateDetails(long donationId, String description, String handling, String pickupAddress,
                              int totalQuantity) {
        jdbc.update("UPDATE donations SET description = ?, handling_instructions = ?, pickup_address = ?,"
                + " total_quantity = ? WHERE donation_id = ?", description, handling, pickupAddress, totalQuantity,
                donationId);
    }

    public Optional<Overview> findOverview(long donationId) {
        return jdbc.query("SELECT * FROM v_donation_overview WHERE donation_id = ?", OVERVIEW_MAPPER, donationId)
                .stream().findFirst();
    }

    public List<Overview> findOverviewsByDonor(long donorId) {
        return jdbc.query("SELECT * FROM v_donation_overview WHERE donor_id = ? ORDER BY created_at DESC, donation_id DESC",
                OVERVIEW_MAPPER, donorId);
    }

    public List<Overview> findAllOverviews(String statusOrNull) {
        if (statusOrNull == null) {
            return jdbc.query("SELECT * FROM v_donation_overview ORDER BY created_at DESC, donation_id DESC",
                    OVERVIEW_MAPPER);
        }
        return jdbc.query("SELECT * FROM v_donation_overview WHERE status = ? ORDER BY created_at DESC, donation_id DESC",
                OVERVIEW_MAPPER, statusOrNull);
    }

    /** Donations an NGO may still ask for: open status and something left to offer. Filters are optional. */
    public List<Overview> findBrowsable(Integer categoryId, Integer areaId) {
        StringBuilder sql = new StringBuilder("SELECT * FROM v_donation_overview WHERE available_quantity > 0"
                + " AND status IN ('AVAILABLE','REQUESTED','ACCEPTED','RECOVERY_PENDING')");
        List<Object> args = new ArrayList<>();
        if (categoryId != null) {
            sql.append(" AND category_id = ?");
            args.add(categoryId);
        }
        if (areaId != null) {
            sql.append(" AND area_id = ?");
            args.add(areaId);
        }
        sql.append(" ORDER BY created_at DESC, donation_id DESC");
        return jdbc.query(sql.toString(), OVERVIEW_MAPPER, args.toArray());
    }

    /** True if any NGO other than the given one currently holds quantity (used for non-splittable donations). */
    public boolean hasHoldingRequestFromOtherNgo(long donationId, long ngoId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM donation_requests WHERE donation_id = ?"
                + " AND ngo_id <> ? AND status IN ('PENDING','ACCEPTED')", Integer.class, donationId, ngoId);
        return n != null && n > 0;
    }

    public boolean anyPlanCollected(long donationId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM pickup_plans WHERE donation_id = ?"
                + " AND collected_at IS NOT NULL", Integer.class, donationId);
        return n != null && n > 0;
    }
}
