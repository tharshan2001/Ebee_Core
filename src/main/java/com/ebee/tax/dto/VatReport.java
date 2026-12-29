package com.ebee.tax.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * VAT return for a period. Credit note and purchase return figures are negative.
 * vatPayable = outputTax − inputTax (negative = refundable). A payment settles the oldest VAT first, on
 * whatever day it is made: broughtForward is what earlier periods still leave open, vatPaid the part of
 * this period settled so far, and balanceDue = broughtForward + vatPayable − vatPaid.
 */
public record VatReport(
        LocalDate from, LocalDate to,
        BigDecimal salesTaxable, BigDecimal salesTax,
        BigDecimal creditNotesTaxable, BigDecimal creditNotesTax,
        BigDecimal outputTax,
        BigDecimal purchasesTaxable, BigDecimal purchasesTax,
        BigDecimal purchaseReturnsTaxable, BigDecimal purchaseReturnsTax,
        BigDecimal inputTax,
        BigDecimal vatPayable,
        BigDecimal broughtForward,
        BigDecimal vatPaid,
        BigDecimal balanceDue) {
}
