package com.ebee.category.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Sub-categories of a category (T-shirts under Clothing). Products hold the sub-category by name. */
@Service
public class SubCategoryService {

    private final JdbcTemplate jdbc;

    public SubCategoryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<String> namesOf(UUID categoryId) {
        return jdbc.queryForList("SELECT name FROM sub_categories WHERE category_id = ? ORDER BY name", String.class, categoryId);
    }

    /** Make the category's sub-categories exactly {@code names}; one that products still use cannot be removed. */
    @Transactional
    public void replace(UUID categoryId, String categoryName, List<String> names) {
        Map<String, String> wanted = new LinkedHashMap<>();
        for (String n : names) {
            String t = n == null ? "" : n.trim();
            if (t.length() > 100) {
                throw new IllegalArgumentException("A sub-category name can be at most 100 characters");
            }
            if (!t.isEmpty()) {
                wanted.putIfAbsent(t.toLowerCase(Locale.ROOT), t);
            }
        }
        List<String> existing = namesOf(categoryId);
        for (String old : existing) {
            if (wanted.containsKey(old.toLowerCase(Locale.ROOT))) {
                continue;
            }
            Integer used = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM products WHERE category = ? AND LOWER(sub_category) = LOWER(?)", Integer.class, categoryName, old);
            if (used != null && used > 0) {
                throw new IllegalArgumentException("'" + old + "' is used by " + used + " products. Change those products first.");
            }
            jdbc.update("DELETE FROM sub_categories WHERE category_id = ? AND name = ?", categoryId, old);
        }
        List<String> lowerExisting = new ArrayList<>();
        existing.forEach(e -> lowerExisting.add(e.toLowerCase(Locale.ROOT)));
        for (Map.Entry<String, String> e : wanted.entrySet()) {
            if (!lowerExisting.contains(e.getKey())) {
                jdbc.update("INSERT INTO sub_categories (id, category_id, name) VALUES (?, ?, ?)", UUID.randomUUID(), categoryId, e.getValue());
            }
        }
    }

    /** True when {@code subCategory} is one of the sub-categories of the category called {@code categoryName}. */
    @Transactional(readOnly = true)
    public boolean belongsTo(String categoryName, String subCategory) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sub_categories s JOIN categories c ON c.id = s.category_id "
                        + "WHERE LOWER(c.name) = LOWER(?) AND LOWER(s.name) = LOWER(?)", Integer.class, categoryName, subCategory);
        return n != null && n > 0;
    }
}
