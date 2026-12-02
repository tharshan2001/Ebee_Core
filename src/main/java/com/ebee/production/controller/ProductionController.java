package com.ebee.production.controller;

import com.ebee.common.response.ApiResponse;
import com.ebee.production.dto.ProductionDtos.NeedsResponse;
import com.ebee.production.dto.ProductionDtos.RecipeRequest;
import com.ebee.production.dto.ProductionDtos.RecipeResponse;
import com.ebee.production.dto.ProductionDtos.RunDetail;
import com.ebee.production.dto.ProductionDtos.RunRequest;
import com.ebee.production.dto.ProductionDtos.RunSummary;
import com.ebee.production.service.ProductionService;
import com.ebee.production.service.RecipeService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Recipes and production runs (/api/production). Admin only. */
@RestController
@RequestMapping("/api/production")
@PreAuthorize("hasRole('ADMIN')")
public class ProductionController {

    private final RecipeService recipes;
    private final ProductionService production;

    public ProductionController(RecipeService recipes, ProductionService production) {
        this.recipes = recipes;
        this.production = production;
    }

    @GetMapping("/recipes")
    public ResponseEntity<ApiResponse<List<RecipeResponse>>> recipes() {
        return ResponseEntity.ok(ApiResponse.success("Recipes", recipes.list()));
    }

    @GetMapping("/recipes/{id}")
    public ResponseEntity<ApiResponse<RecipeResponse>> recipe(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success("Recipe", recipes.get(id)));
    }

    @PostMapping("/recipes")
    public ResponseEntity<ApiResponse<RecipeResponse>> createRecipe(@Valid @RequestBody RecipeRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Recipe saved", recipes.create(r)));
    }

    @PutMapping("/recipes/{id}")
    public ResponseEntity<ApiResponse<RecipeResponse>> updateRecipe(@PathVariable UUID id, @Valid @RequestBody RecipeRequest r) {
        return ResponseEntity.ok(ApiResponse.success("Recipe saved", recipes.update(id, r)));
    }

    @DeleteMapping("/recipes/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteRecipe(@PathVariable UUID id) {
        recipes.delete(id);
        return ResponseEntity.ok(ApiResponse.success("Recipe removed"));
    }

    /** What {@code batches} of the recipe would use, against stock at the location. */
    @GetMapping("/recipes/{id}/needs")
    public ResponseEntity<ApiResponse<NeedsResponse>> needs(@PathVariable UUID id, @RequestParam BigDecimal batches,
                                                            @RequestParam(required = false) UUID locationId) {
        if (batches == null || batches.signum() <= 0) {
            throw new IllegalArgumentException("Batches must be above 0");
        }
        return ResponseEntity.ok(ApiResponse.success("Needs", production.needs(id, batches, locationId)));
    }

    @PostMapping("/runs")
    public ResponseEntity<ApiResponse<RunDetail>> createRun(@Valid @RequestBody RunRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Production run saved", production.create(r)));
    }

    @GetMapping("/runs")
    public ResponseEntity<ApiResponse<Page<RunSummary>>> runs(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID recipeId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(ApiResponse.success("Production runs",
                production.list(from, to, recipeId, PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200)))));
    }

    @GetMapping("/runs/{id}")
    public ResponseEntity<ApiResponse<RunDetail>> run(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success("Production run", production.get(id)));
    }
}
