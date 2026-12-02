package com.ebee.product.service;

import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.product.dto.VariationDtos.TemplateResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Reusable sets of variation values (Size: S, M, L). */
@Service
public class TemplateService {

    private final JdbcTemplate jdbc;

    public TemplateService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<TemplateResponse> list() {
        return jdbc.query("SELECT id, name FROM variation_templates ORDER BY name",
                (rs, i) -> new TemplateResponse(rs.getObject("id", UUID.class), rs.getString("name"), List.of()))
                .stream().map(t -> new TemplateResponse(t.id(), t.name(), values(t.id()))).toList();
    }

    @Transactional
    public TemplateResponse create(String name, List<String> values) {
        String n = name.trim();
        if (exists(n, null)) {
            throw new IllegalArgumentException("A template named '" + n + "' already exists");
        }
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO variation_templates (id, name) VALUES (?, ?)", id, n);
        replaceValues(id, values);
        return new TemplateResponse(id, n, values(id));
    }

    @Transactional
    public TemplateResponse update(UUID id, String name, List<String> values) {
        requireExists(id);
        String n = name.trim();
        if (exists(n, id)) {
            throw new IllegalArgumentException("A template named '" + n + "' already exists");
        }
        jdbc.update("UPDATE variation_templates SET name = ? WHERE id = ?", n, id);
        replaceValues(id, values);
        return new TemplateResponse(id, n, values(id));
    }

    @Transactional
    public void delete(UUID id) {
        requireExists(id);
        jdbc.update("DELETE FROM variation_templates WHERE id = ?", id);
    }

    private void replaceValues(UUID id, List<String> values) {
        Set<String> clean = new LinkedHashSet<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String v : values) {
            String t = v.trim();
            if (!t.isEmpty() && seen.add(t.toLowerCase(Locale.ROOT))) {
                clean.add(t);
            }
        }
        if (clean.isEmpty()) {
            throw new IllegalArgumentException("Add at least one value");
        }
        jdbc.update("DELETE FROM variation_template_values WHERE template_id = ?", id);
        int order = 0;
        for (String v : new ArrayList<>(clean)) {
            jdbc.update("INSERT INTO variation_template_values (id, template_id, value, sort_order) VALUES (?, ?, ?, ?)",
                    UUID.randomUUID(), id, v, order++);
        }
    }

    private List<String> values(UUID id) {
        return jdbc.queryForList("SELECT value FROM variation_template_values WHERE template_id = ? ORDER BY sort_order",
                String.class, id);
    }

    private boolean exists(String name, UUID exceptId) {
        Integer n = exceptId == null
                ? jdbc.queryForObject("SELECT COUNT(*) FROM variation_templates WHERE LOWER(name) = LOWER(?)", Integer.class, name)
                : jdbc.queryForObject("SELECT COUNT(*) FROM variation_templates WHERE LOWER(name) = LOWER(?) AND id <> ?", Integer.class, name, exceptId);
        return n != null && n > 0;
    }

    private void requireExists(UUID id) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM variation_templates WHERE id = ?", Integer.class, id);
        if (n == null || n == 0) {
            throw new ResourceNotFoundException("VariationTemplate", "id", id);
        }
    }
}
