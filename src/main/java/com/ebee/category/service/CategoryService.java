package com.ebee.category.service;

import com.ebee.category.dto.CategoryRequest;
import com.ebee.category.dto.CategoryResponse;
import com.ebee.category.entity.Category;
import com.ebee.category.repository.CategoryRepository;
import com.ebee.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class CategoryService {

    private final CategoryRepository categoryRepository;
    private final SubCategoryService subCategoryService;

    @Transactional
    public CategoryResponse createCategory(CategoryRequest request) {
        String name = request.getName().trim();

        return categoryRepository.findByNameIgnoreCase(name)
                .map(existing -> {
                    if (Boolean.FALSE.equals(existing.getIsActive())) {
                        existing.setIsActive(true);
                        rename(existing, name);
                        applySubCategories(existing, request);
                        return toResponse(existing);
                    }
                    throw new IllegalArgumentException("Category already exists: " + name);
                })
                .orElseGet(() -> {
                    Category category = categoryRepository.saveAndFlush(Category.builder().name(name).build());
                    applySubCategories(category, request);
                    return toResponse(category);
                });
    }

    public List<CategoryResponse> getAllCategories() {
        Map<String, Long> productCounts = categoryRepository.countActiveProductsByCategory().stream()
                .collect(Collectors.toMap(
                        row -> (String) row[0],
                        row -> ((Number) row[1]).longValue()));
        return categoryRepository.findByIsActiveTrueOrderByName().stream()
                .map(c -> toResponse(c, productCounts.getOrDefault(c.getName(), 0L)))
                .toList();
    }

    public CategoryResponse getCategoryById(UUID id) {
        Category category = categoryRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Category", "id", id));
        return toResponse(category);
    }

    @Transactional
    public CategoryResponse updateCategory(UUID id, CategoryRequest request) {
        Category category = categoryRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Category", "id", id));

        String newName = request.getName().trim();
        if (!category.getName().equalsIgnoreCase(newName) &&
            categoryRepository.existsByNameIgnoreCaseAndIdNot(newName, id)) {
            throw new IllegalArgumentException("Category already exists: " + newName);
        }

        category.setIsActive(true);
        rename(category, newName);
        applySubCategories(category, request);
        return toResponse(category);
    }

    private void rename(Category category, String newName) {
        String oldName = category.getName();
        category.setName(newName);
        categoryRepository.saveAndFlush(category);
        if (!oldName.equals(newName)) {
            categoryRepository.renameOnProducts(oldName, newName);
        }
    }

    private void applySubCategories(Category category, CategoryRequest request) {
        if (request.getSubCategories() != null) {
            subCategoryService.replace(category.getId(), category.getName(), request.getSubCategories());
        }
    }

    /** A product's sub-category must be one of its category's. */
    public void requireSubCategory(String categoryName, String subCategory) {
        if (!subCategoryService.belongsTo(categoryName, subCategory)) {
            throw new IllegalArgumentException("'" + subCategory + "' is not a sub-category of " + categoryName);
        }
    }

    @Transactional
    public void deleteCategory(UUID id) {
        Category category = categoryRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Category", "id", id));

        if (Boolean.FALSE.equals(category.getIsActive())) {
            throw new IllegalArgumentException("Category is already deleted");
        }

        category.setIsActive(false);
        categoryRepository.save(category);
    }

    public Category findByNameOrThrow(String name) {
        return categoryRepository.findByNameIgnoreCaseAndIsActiveTrue(name.trim())
                .orElseThrow(() -> new IllegalArgumentException("Category not found: " + name));
    }

    private CategoryResponse toResponse(Category category) {
        return toResponse(category, 0L);
    }

    private CategoryResponse toResponse(Category category, long productCount) {
        CategoryResponse response = new CategoryResponse();
        response.setId(category.getId());
        response.setName(category.getName());
        response.setActive(Boolean.TRUE.equals(category.getIsActive()));
        response.setProductCount(productCount);
        response.setSubCategories(subCategoryService.namesOf(category.getId()));
        return response;
    }
}
