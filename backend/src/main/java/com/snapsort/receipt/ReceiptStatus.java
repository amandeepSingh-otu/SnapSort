package com.snapsort.receipt;

/**
 * Lifecycle of a receipt: {@code UPLOADED -> PROCESSING -> NEEDS_REVIEW -> CONFIRMED}, or {@code FAILED}
 * (which can be retried). Matches the CHECK constraint on receipts.status.
 */
public enum ReceiptStatus {
    UPLOADED,
    PROCESSING,
    NEEDS_REVIEW,
    CONFIRMED,
    FAILED
}
