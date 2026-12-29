package com.ebee.driver.controller;

import com.ebee.common.response.ApiResponse;
import com.ebee.driver.dto.AvailabilityRequest;
import com.ebee.driver.dto.DriverRequest;
import com.ebee.driver.dto.DriverResponse;
import com.ebee.driver.dto.DriverWithCredentialsResponse;
import com.ebee.driver.enums.DriverAvailability;
import com.ebee.driver.service.DriverService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import com.ebee.common.response.PageResponse;
import com.ebee.common.util.PaginationUtils;
import com.ebee.common.util.SortUtils;
import com.ebee.common.util.SortableFields;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/drivers")
@RequiredArgsConstructor
public class DriverController {

    private final DriverService driverService;

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<DriverWithCredentialsResponse>> createDriver(@Valid @RequestBody DriverRequest request) {
        DriverWithCredentialsResponse response = driverService.createDriver(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Driver created successfully", response));
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<PageResponse<DriverResponse>>> getDrivers(
            @RequestParam(required = false) DriverAvailability availability,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt,desc") String sort,
            @RequestParam(required = false) String search) {
        Pageable pageable = PageRequest.of(PaginationUtils.safePage(page), PaginationUtils.safeSize(size),
                SortUtils.parse(sort, SortableFields.AllowedFor.AGENT));
        Page<DriverResponse> responses = search != null && !search.isBlank()
                ? driverService.searchDrivers(availability, search, pageable)
                : driverService.getDrivers(availability, pageable);
        return ResponseEntity.ok(ApiResponse.success("Drivers retrieved successfully", PageResponse.from(responses)));
    }

    @GetMapping("/counts")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<java.util.Map<DriverAvailability, Long>>> getDriverCounts() {
        return ResponseEntity.ok(ApiResponse.success("Driver counts retrieved successfully", driverService.countByAvailability()));
    }

    @GetMapping("/available")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Page<DriverResponse>>> getAvailableDrivers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        Pageable pageable = PageRequest.of(page, Math.min(size, 100), Sort.by(Sort.Direction.ASC, "user.firstName"));
        Page<DriverResponse> responses = driverService.getDrivers(DriverAvailability.AVAILABLE, pageable);
        return ResponseEntity.ok(ApiResponse.success("Available drivers retrieved successfully", responses));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<DriverResponse>> getDriver(@PathVariable UUID id) {
        DriverResponse response = driverService.getDriver(id);
        return ResponseEntity.ok(ApiResponse.success("Driver retrieved successfully", response));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<DriverResponse>> updateDriver(
            @PathVariable UUID id,
            @Valid @RequestBody DriverRequest request) {
        DriverResponse response = driverService.updateDriver(id, request);
        return ResponseEntity.ok(ApiResponse.success("Driver updated successfully", response));
    }

    /** For the office. Drivers change their own through /api/driver/availability. */
    @PatchMapping("/{id}/availability")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<DriverResponse>> updateAvailability(
            @PathVariable UUID id,
            @Valid @RequestBody AvailabilityRequest request) {
        DriverResponse response = driverService.updateAvailability(id, request);
        return ResponseEntity.ok(ApiResponse.success("Availability updated successfully", response));
    }
}
