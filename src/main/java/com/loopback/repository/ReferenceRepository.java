package com.loopback.repository;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.loopback.model.Area;
import com.loopback.model.Category;

@Repository
public class ReferenceRepository {

    private final JdbcTemplate jdbc;

    public ReferenceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Area> findAreas() {
        return jdbc.query("SELECT area_id, area_name, zone FROM areas ORDER BY area_name",
                (rs, i) -> new Area(rs.getInt("area_id"), rs.getString("area_name"), rs.getString("zone")));
    }

    public List<Category> findCategories() {
        return jdbc.query(
                "SELECT category_id, category_name, description FROM categories WHERE is_accepted = TRUE ORDER BY category_name",
                (rs, i) -> new Category(rs.getInt("category_id"), rs.getString("category_name"), rs.getString("description")));
    }

    public boolean areaExists(int areaId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM areas WHERE area_id = ?", Integer.class, areaId);
        return n != null && n > 0;
    }
}
