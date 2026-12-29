package com.ebee.export.controller;

import com.ebee.export.dto.TableFile;
import com.ebee.export.service.ExportService;
import com.ebee.export.service.ExportWriter;
import com.ebee.export.service.ExportWriter.Format;
import com.ebee.product.dto.ProductListFilter;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;
import java.util.function.Supplier;

/** Files behind the Download buttons (/api/exports/...). Admin only; {@code format} is csv (default) or xlsx. */
@RestController
@RequestMapping("/api/exports")
@PreAuthorize("hasRole('ADMIN')")
public class ExportController {

    private final ExportService exports;
    private final ExportWriter writer;

    public ExportController(ExportService exports, ExportWriter writer) {
        this.exports = exports;
        this.writer = writer;
    }

    @GetMapping("/products")
    public ResponseEntity<byte[]> products(@RequestParam(required = false) String format,
                                           @RequestParam(required = false) String search,
                                           @RequestParam(required = false) String category,
                                           @RequestParam(required = false) String stock,
                                           @RequestParam(required = false) String active) {
        ProductListFilter filter = new ProductListFilter(search, category, stock, active);
        return file(format, () -> exports.products(filter));
    }

    @GetMapping("/combos")
    public ResponseEntity<byte[]> combos(@RequestParam(required = false) String format) {
        return file(format, exports::combos);
    }

    @GetMapping("/stock")
    public ResponseEntity<byte[]> stock(@RequestParam(required = false) String format) {
        return file(format, exports::stock);
    }

    @GetMapping("/stock-adjustments")
    public ResponseEntity<byte[]> stockAdjustments(
            @RequestParam(required = false) String format,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID locationId,
            @RequestParam(required = false) String type) {
        return file(format, () -> exports.stockAdjustments(from, to, locationId, type));
    }

    @GetMapping("/production-runs")
    public ResponseEntity<byte[]> productionRuns(
            @RequestParam(required = false) String format,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID recipeId,
            @RequestParam(required = false) UUID locationId) {
        return file(format, () -> exports.productionRuns(from, to, recipeId, locationId));
    }

    @GetMapping("/recipes")
    public ResponseEntity<byte[]> recipes(@RequestParam(required = false) String format) {
        return file(format, exports::recipes);
    }

    @GetMapping("/orders")
    public ResponseEntity<byte[]> orders(
            @RequestParam(required = false) String format,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String search) {
        return file(format, () -> exports.orders(from, to, status, search));
    }

    @GetMapping("/activity")
    public ResponseEntity<byte[]> activity(
            @RequestParam(required = false) String format,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "false") boolean includeGeneric) {
        return file(format, () -> exports.activity(from, to, category, search, includeGeneric));
    }

    private ResponseEntity<byte[]> file(String rawFormat, Supplier<TableFile> table) {
        Format format = Format.parse(rawFormat);
        TableFile t = table.get();
        String filename = t.name() + "-" + LocalDate.now() + "." + format.extension;
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.CONTENT_DISPOSITION)
                .contentType(MediaType.parseMediaType(format.contentType))
                .body(writer.write(t, format));
    }
}
