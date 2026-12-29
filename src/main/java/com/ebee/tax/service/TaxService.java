package com.ebee.tax.service;

import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.tax.dto.BusinessSettingsRequest;
import com.ebee.tax.dto.TaxRateRequest;
import com.ebee.tax.entity.BusinessSettings;
import com.ebee.tax.entity.TaxRate;
import com.ebee.tax.repository.BusinessSettingsRepository;
import com.ebee.tax.repository.TaxRateRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Tax rates and the business-wide VAT switch. */
@Service
public class TaxService {

    private final TaxRateRepository taxRateRepository;
    private final BusinessSettingsRepository settingsRepository;
    private final AuditLogService auditLogService;

    public TaxService(TaxRateRepository taxRateRepository, BusinessSettingsRepository settingsRepository,
                      AuditLogService auditLogService) {
        this.taxRateRepository = taxRateRepository;
        this.settingsRepository = settingsRepository;
        this.auditLogService = auditLogService;
    }

    // ── settings ───────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public BusinessSettings getSettings() {
        return settingsRepository.findById(BusinessSettings.SINGLETON_ID).orElseGet(BusinessSettings::new);
    }

    @Transactional
    public BusinessSettings updateSettings(BusinessSettingsRequest request) {
        BusinessSettings s = settingsRepository.findById(BusinessSettings.SINGLETON_ID).orElseGet(BusinessSettings::new);
        boolean wasRegistered = s.isVatRegistered();
        boolean hadInclusive = s.isPricesIncludeTax();
        String hadNumber = s.getVatRegistrationNumber();
        if (request.vatRegistered() != null) {
            s.setVatRegistered(request.vatRegistered());
        }
        if (request.vatRegistrationNumber() != null) {
            String v = request.vatRegistrationNumber().trim();
            s.setVatRegistrationNumber(v.isEmpty() ? null : v);
        }
        if (request.pricesIncludeTax() != null) {
            s.setPricesIncludeTax(request.pricesIncludeTax());
        }
        if (s.isVatRegistered() && (s.getVatRegistrationNumber() == null)) {
            throw new IllegalArgumentException("A VAT registration number is required to turn VAT on");
        }
        BusinessSettings saved = settingsRepository.save(s);
        List<String> changes = new java.util.ArrayList<>();
        if (wasRegistered != saved.isVatRegistered()) {
            changes.add("VAT registered: " + wasRegistered + " -> " + saved.isVatRegistered());
        }
        if (hadInclusive != saved.isPricesIncludeTax()) {
            changes.add("Prices include VAT: " + hadInclusive + " -> " + saved.isPricesIncludeTax()
                    + " (catalog prices are now read the other way)");
        }
        if (!Objects.equals(hadNumber, saved.getVatRegistrationNumber())) {
            changes.add("VAT registration number: " + hadNumber + " -> " + saved.getVatRegistrationNumber());
        }
        if (!changes.isEmpty()) {
            auditLogService.record(AuditAction.UPDATE, "BusinessSettings", null, String.join("; ", changes));
        }
        return saved;
    }

    /** Effective VAT rate for a product's tax rate id, or null when VAT is off / product is exempt. */
    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> effectiveRates(Collection<UUID> taxRateIds) {
        Map<UUID, BigDecimal> rates = new HashMap<>();
        if (!getSettings().isVatRegistered()) {
            return rates;
        }
        List<UUID> ids = taxRateIds.stream().filter(Objects::nonNull).distinct().toList();
        taxRateRepository.findAllById(ids).forEach(r -> {
            if (r.isActive() && r.getRate().signum() > 0) {
                rates.put(r.getId(), r.getRate());
            }
        });
        return rates;
    }

    // ── rates ──────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<TaxRate> listRates() {
        return taxRateRepository.findAllByOrderByRateDesc();
    }

    @Transactional(readOnly = true)
    public TaxRate requireRate(UUID id) {
        return taxRateRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("TaxRate", "id", id));
    }

    @Transactional
    public TaxRate createRate(TaxRateRequest request) {
        if (taxRateRepository.existsByNameIgnoreCase(request.name().trim())) {
            throw new IllegalArgumentException("A tax rate named '" + request.name() + "' already exists");
        }
        return taxRateRepository.save(new TaxRate(request.name().trim(), request.rate()));
    }

    @Transactional
    public TaxRate updateRate(UUID id, TaxRateRequest request) {
        TaxRate rate = requireRate(id);
        String before = describe(rate);
        if (rate.isActive() && Boolean.FALSE.equals(request.active())) {
            // An inactive rate charges nothing, so its products would be sold without VAT.
            long products = taxRateRepository.countProductsUsing(id);
            if (products > 0) {
                throw new IllegalStateException(products + (products == 1 ? " product uses" : " products use")
                        + " this rate and would be sold without VAT. Give them another rate first.");
            }
        }
        rate.setName(request.name().trim());
        rate.setRate(request.rate());
        if (request.active() != null) {
            rate.setActive(request.active());
        }
        if (!before.equals(describe(rate))) {
            auditLogService.record(AuditAction.UPDATE, "TaxRate", id, before + " -> " + describe(rate));
        }
        return taxRateRepository.save(rate);
    }

    private static String describe(TaxRate rate) {
        return rate.getName() + " " + rate.getRate().stripTrailingZeros().toPlainString() + "%" + (rate.isActive() ? "" : " (inactive)");
    }

    // ── shop prices ────────────────────────────────────────────────────

    /** What a shopper pays per unit for a product priced at {@code price}: VAT added when prices are kept without it. */
    @Transactional(readOnly = true)
    public ShopPrices shopPrices(Collection<UUID> taxRateIds) {
        return new ShopPrices(getSettings().isPricesIncludeTax() ? Map.of() : effectiveRates(taxRateIds));
    }

    /** The rates to add to shop prices; none when VAT is off or already in the prices. */
    public record ShopPrices(Map<UUID, BigDecimal> rates) {
        public BigDecimal of(BigDecimal price, UUID taxRateId) {
            BigDecimal rate = taxRateId == null ? null : rates.get(taxRateId);
            return price == null || rate == null ? price : TaxCalculator.forUnit(price, rate, false).grossUnitPrice();
        }
    }
}
