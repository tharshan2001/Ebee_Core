package com.ebee.checkout.service;

import com.ebee.checkout.dto.CheckoutDtos;
import com.ebee.checkout.entity.Voucher;
import com.ebee.checkout.repository.VoucherRepository;
import com.ebee.common.enums.DiscountType;
import com.ebee.common.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.Locale;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class VoucherService {

    private final VoucherRepository vouchers;

    public VoucherService(VoucherRepository vouchers) {
        this.vouchers = vouchers;
    }

    /** A code that may be used: how much it takes off goods worth {@code itemsTotal}. */
    public record Applied(String code, BigDecimal discount) {
    }

    /**
     * @param phone  null when the customer has not proved a number yet
     * @param redeem true when an order is being placed: the voucher is locked until it is saved
     */
    @Transactional
    public Applied apply(String code, BigDecimal itemsTotal, String phone, boolean redeem) {
        String wanted = normalise(code);
        Voucher voucher = (redeem ? vouchers.lockByCode(wanted) : vouchers.findByCode(wanted))
                .orElseThrow(() -> new IllegalArgumentException("That code does not exist"));
        LocalDateTime now = LocalDateTime.now();
        if (!voucher.isActive() || (voucher.getStartsAt() != null && now.isBefore(voucher.getStartsAt()))) {
            throw new IllegalArgumentException("That code cannot be used now");
        }
        if (voucher.getEndsAt() != null && !now.isBefore(voucher.getEndsAt())) {
            throw new IllegalArgumentException("That code has expired");
        }
        if (voucher.getMinOrder() != null && itemsTotal.compareTo(voucher.getMinOrder()) < 0) {
            throw new IllegalArgumentException(
                    "That code needs goods worth LKR " + NumberFormat.getNumberInstance(Locale.US).format(voucher.getMinOrder()));
        }
        if (voucher.getMaxUses() != null && vouchers.uses(wanted) >= voucher.getMaxUses()) {
            throw new IllegalArgumentException("That code has been used up");
        }
        if (phone != null && vouchers.usesBy(wanted, phone) > 0) {
            throw new IllegalArgumentException("You have already used that code");
        }
        BigDecimal discount = voucher.getDiscountType() == DiscountType.PERCENTAGE
                ? itemsTotal.multiply(voucher.getDiscountValue()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
                : voucher.getDiscountValue();
        return new Applied(wanted, discount.min(itemsTotal));
    }

    @Transactional(readOnly = true)
    public List<CheckoutDtos.VoucherResponse> list() {
        return vouchers.findAllByOrderByCreatedAtDesc().stream().map(this::response).toList();
    }

    @Transactional
    public CheckoutDtos.VoucherResponse create(CheckoutDtos.VoucherRequest request) {
        if (vouchers.findByCode(normalise(request.code())).isPresent()) {
            throw new IllegalStateException("There is already a voucher with that code");
        }
        return save(new Voucher(), request);
    }

    /** The code itself stays: orders remember it, and uses are counted by it. */
    @Transactional
    public CheckoutDtos.VoucherResponse update(UUID id, CheckoutDtos.VoucherRequest request) {
        Voucher voucher = vouchers.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Voucher", "id", id));
        if (!voucher.getCode().equals(normalise(request.code()))) {
            throw new IllegalArgumentException("A code cannot be renamed. Turn it off and make a new one.");
        }
        return save(voucher, request);
    }

    private CheckoutDtos.VoucherResponse save(Voucher voucher, CheckoutDtos.VoucherRequest r) {
        if (r.discountType() == DiscountType.PERCENTAGE && r.discountValue().compareTo(BigDecimal.valueOf(90)) > 0) {
            throw new IllegalArgumentException("A percentage voucher can take off at most 90%");
        }
        if (r.startsAt() != null && r.endsAt() != null && !r.endsAt().isAfter(r.startsAt())) {
            throw new IllegalArgumentException("The end must be after the start");
        }
        voucher.set(normalise(r.code()), r.discountType(), r.discountValue(), r.minOrder(), r.maxUses(),
                r.startsAt(), r.endsAt(), r.active() == null || r.active());
        return response(vouchers.save(voucher));
    }

    private CheckoutDtos.VoucherResponse response(Voucher v) {
        return new CheckoutDtos.VoucherResponse(v.getId(), v.getCode(), v.getDiscountType(), v.getDiscountValue(),
                v.getMinOrder(), v.getMaxUses(), v.getStartsAt(), v.getEndsAt(), v.isActive(), vouchers.uses(v.getCode()));
    }

    private static String normalise(String code) {
        return code.trim().toUpperCase(Locale.ROOT);
    }
}
