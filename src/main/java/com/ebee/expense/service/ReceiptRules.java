package com.ebee.expense.service;

import com.ebee.expense.enums.ExpenseCategory;
import org.springframework.web.multipart.MultipartFile;

/** Which expenses must come with a receipt photo, and what counts as one. */
public final class ReceiptRules {

    private static final long MAX_BYTES = 10L * 1024 * 1024;

    private ReceiptRules() {
    }

    /** Money spent on the road is proven by a bill. "Other" and office claims are not forced. */
    public static boolean requiresReceipt(ExpenseCategory category) {
        return category == ExpenseCategory.PETROL
                || category == ExpenseCategory.TOLL
                || category == ExpenseCategory.PARKING
                || category == ExpenseCategory.MAINTENANCE;
    }

    public static void checkImage(MultipartFile receipt) {
        if (receipt == null || receipt.isEmpty()) {
            return;
        }
        String type = receipt.getContentType();
        if (type == null || !type.toLowerCase().startsWith("image/")) {
            throw new IllegalStateException("The receipt must be a photo");
        }
        if (receipt.getSize() > MAX_BYTES) {
            throw new IllegalStateException("The receipt photo is too large (10 MB at most)");
        }
    }
}
