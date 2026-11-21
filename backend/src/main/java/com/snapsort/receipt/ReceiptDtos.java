package com.snapsort.receipt;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** Request and response bodies for /api/receipts and /api/items. */
public final class ReceiptDtos {

    private ReceiptDtos() {
    }

    public record ReceiptView(long id, ReceiptStatus status, String merchantName, LocalDate purchaseDate,
                              String currency, BigDecimal subtotal, BigDecimal tax, BigDecimal total,
                              Boolean totalsMatch, Integer extractionMs, Integer embeddingMs, String errorMessage,
                              String extractionModel, OffsetDateTime createdAt, OffsetDateTime confirmedAt,
                              int itemCount, int reviewCount) {
    }

    public record ItemView(long id, int lineNo, String rawText, String normalizedName, BigDecimal quantity,
                           BigDecimal unitPrice, BigDecimal lineTotal, Long predictedCategoryId, Double similarity,
                           Long categoryId, String categoryName, String categoryColor, boolean needsReview) {
    }

    /** similarityThreshold is sent along so the UI labels confidence with the same cut-off the backend uses. */
    public record ReceiptDetail(ReceiptView receipt, List<ItemView> items, double similarityThreshold) {
    }

    public record Accepted(long id, ReceiptStatus status) {
    }

    /** PATCH semantics: fields left out (null) are not changed. */
    public record EditReceipt(
            @Size(max = 120) String merchant,
            LocalDate date,
            @DecimalMin("0") @Digits(integer = 8, fraction = 2) BigDecimal subtotal,
            @DecimalMin("0") @Digits(integer = 8, fraction = 2) BigDecimal tax,
            @DecimalMin("0") @Digits(integer = 8, fraction = 2) BigDecimal total) {
    }

    /** PATCH semantics: fields left out (null) are not changed. */
    public record EditItem(
            @Positive Long categoryId,
            @Size(min = 1, max = 200) String normalizedName,
            @Digits(integer = 8, fraction = 2) BigDecimal lineTotal) {
    }
}
