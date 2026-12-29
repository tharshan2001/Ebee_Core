package com.ebee.adjustment.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** Request and response records for stock adjustment documents. */
public final class AdjustmentDtos {

    private AdjustmentDtos() {
    }

    public enum Type { NORMAL, ABNORMAL }

    public enum Direction { INCREASE, DECREASE }

    /** unitCost, lotNumber and expiryDate only apply to INCREASE lines; a DECREASE takes the oldest batches. */
    public record LineRequest(@NotNull UUID productId,
                              @NotNull Direction direction,
                              @NotNull @DecimalMin("0.001") @Digits(integer = 11, fraction = 3) BigDecimal quantity,
                              @DecimalMin("0") BigDecimal unitCost,
                              @Size(max = 50) String lotNumber,
                              LocalDate expiryDate) {
    }

    /**
     * locationId empty = the default location; adjustmentDate empty = today. recoveredAccountId is where the
     * recovered money went; empty = the default account for bank transfers.
     */
    public record CreateRequest(UUID locationId,
                                LocalDate adjustmentDate,
                                @NotNull Type type,
                                @NotBlank @Size(max = 1000) String reason,
                                @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal amountRecovered,
                                UUID recoveredAccountId,
                                @NotEmpty @Size(max = 200) List<@Valid LineRequest> lines) {
        public CreateRequest(UUID locationId, LocalDate adjustmentDate, Type type, String reason,
                             BigDecimal amountRecovered, List<LineRequest> lines) {
            this(locationId, adjustmentDate, type, reason, amountRecovered, null, lines);
        }
    }

    public record LineResponse(UUID productId, String productName, String productItemCode, Direction direction,
                               BigDecimal quantity, BigDecimal unitCost, BigDecimal value, String lotNumber, LocalDate expiryDate) {
    }

    /** netLoss = value taken out minus value put in (negative when the adjustment added stock overall). */
    public record Summary(UUID id, String refNo, LocalDate adjustmentDate, UUID locationId, String locationName, Type type,
                          String reason, BigDecimal amountRecovered, int itemCount, BigDecimal netLoss, LocalDateTime createdAt) {
    }

    public record Detail(Summary summary, List<LineResponse> lines) {
    }
}
