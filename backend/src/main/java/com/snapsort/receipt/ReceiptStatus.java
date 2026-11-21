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
    FAILED;

    public boolean isBusy() {
        return this == UPLOADED || this == PROCESSING;
    }

    /** A receipt can be (re-)read by the model unless it is already being read or has been confirmed. */
    public boolean canReprocess() {
        return this == FAILED || this == NEEDS_REVIEW;
    }
}
