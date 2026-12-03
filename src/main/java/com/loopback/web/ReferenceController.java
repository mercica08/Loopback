package com.loopback.web;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.loopback.model.Area;
import com.loopback.model.Category;
import com.loopback.repository.ReferenceRepository;
import com.loopback.security.PublicEndpoint;

/** Lists the registration form needs (areas, categories); public because they contain no private data. */
@RestController
@RequestMapping("/api/reference")
public class ReferenceController {

    private final ReferenceRepository reference;

    public ReferenceController(ReferenceRepository reference) {
        this.reference = reference;
    }

    @PublicEndpoint
    @GetMapping("/areas")
    public List<Area> areas() {
        return reference.findAreas();
    }

    @PublicEndpoint
    @GetMapping("/categories")
    public List<Category> categories() {
        return reference.findCategories();
    }
}
