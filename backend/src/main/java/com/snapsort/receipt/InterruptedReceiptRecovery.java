package com.snapsort.receipt;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Background jobs live in memory, so a restart loses any receipt that was being read. Without this they
 * would show "PROCESSING" forever; instead they become FAILED and the user can press Retry.
 */
@Component
class InterruptedReceiptRecovery {

    private static final Logger log = LoggerFactory.getLogger(InterruptedReceiptRecovery.class);

    private final ReceiptRepository receipts;

    InterruptedReceiptRecovery(ReceiptRepository receipts) {
        this.receipts = receipts;
    }

    @EventListener(ApplicationReadyEvent.class)
    void failInterrupted() {
        int n = receipts.failInterrupted();
        if (n > 0) {
            log.warn("Marked {} interrupted receipt(s) as FAILED so they can be retried", n);
        }
    }
}
