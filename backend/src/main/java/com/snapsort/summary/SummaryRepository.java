package com.snapsort.summary;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Spending numbers. Only CONFIRMED receipts count; category amounts are item totals before tax. */
@Repository
public class SummaryRepository {

    public record Totals(int confirmedReceipts, int items, BigDecimal spent, BigDecimal tax, int pendingReview,
                         int processing, int failed) {
    }

    public record CategoryTotal(Long categoryId, String category, String color, BigDecimal amount, int items) {
    }

    public record MonthTotal(String month, BigDecimal amount, int receipts) {
    }

    public record MerchantTotal(String merchant, BigDecimal amount, int receipts) {
    }

    public record ExportRow(LocalDate date, String merchant, String item, String rawText, String category,
                            BigDecimal quantity, BigDecimal amount) {
    }

    /** Appended to every query: confirmed receipts of this user, optionally within [from, to]. */
    private static final String CONFIRMED_IN_RANGE = """
            r.user_id = :uid AND r.status = 'CONFIRMED'
              AND (CAST(:from AS date) IS NULL OR r.purchase_date >= CAST(:from AS date))
              AND (CAST(:to AS date) IS NULL OR r.purchase_date <= CAST(:to AS date))
            """;

    private final JdbcClient jdbc;

    public SummaryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Totals totals(long uid, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT
                  (SELECT COUNT(*)::int FROM receipts r WHERE %1$s) AS confirmed_receipts,
                  (SELECT COUNT(*)::int FROM receipt_items i JOIN receipts r ON r.id = i.receipt_id WHERE %1$s) AS items,
                  (SELECT COALESCE(SUM(r.total), 0) FROM receipts r WHERE %1$s) AS spent,
                  (SELECT COALESCE(SUM(r.tax), 0) FROM receipts r WHERE %1$s) AS tax,
                  (SELECT COUNT(*)::int FROM receipts WHERE user_id = :uid AND status = 'NEEDS_REVIEW') AS pending_review,
                  (SELECT COUNT(*)::int FROM receipts WHERE user_id = :uid AND status IN ('UPLOADED', 'PROCESSING')) AS processing,
                  (SELECT COUNT(*)::int FROM receipts WHERE user_id = :uid AND status = 'FAILED') AS failed
                """.formatted(CONFIRMED_IN_RANGE))
                .param("uid", uid).param("from", from).param("to", to)
                .query(Totals.class).single();
    }

    public List<CategoryTotal> byCategory(long uid, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT c.id AS category_id, COALESCE(c.name, 'Uncategorized') AS category, c.color,
                       SUM(i.line_total) AS amount, COUNT(*)::int AS items
                FROM receipt_items i JOIN receipts r ON r.id = i.receipt_id
                LEFT JOIN categories c ON c.id = i.category_id
                WHERE %s
                GROUP BY c.id, c.name, c.color ORDER BY amount DESC""".formatted(CONFIRMED_IN_RANGE))
                .param("uid", uid).param("from", from).param("to", to).query(CategoryTotal.class).list();
    }

    public List<MonthTotal> byMonth(long uid, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT to_char(r.purchase_date, 'YYYY-MM') AS month, COALESCE(SUM(r.total), 0) AS amount,
                       COUNT(*)::int AS receipts
                FROM receipts r
                WHERE %s AND r.purchase_date IS NOT NULL
                GROUP BY 1 ORDER BY 1""".formatted(CONFIRMED_IN_RANGE))
                .param("uid", uid).param("from", from).param("to", to).query(MonthTotal.class).list();
    }

    public List<MerchantTotal> topMerchants(long uid, LocalDate from, LocalDate to, int limit) {
        return jdbc.sql("""
                SELECT COALESCE(NULLIF(trim(r.merchant_name), ''), 'Unknown') AS merchant,
                       COALESCE(SUM(r.total), 0) AS amount, COUNT(*)::int AS receipts
                FROM receipts r
                WHERE %s
                GROUP BY 1 ORDER BY amount DESC LIMIT :limit""".formatted(CONFIRMED_IN_RANGE))
                .param("uid", uid).param("from", from).param("to", to).param("limit", limit)
                .query(MerchantTotal.class).list();
    }

    public void export(long uid, LocalDate from, LocalDate to, Consumer<ExportRow> sink) {
        try (var rows = jdbc.sql("""
                SELECT r.purchase_date AS date, r.merchant_name AS merchant,
                       COALESCE(i.normalized_name, i.raw_text) AS item, i.raw_text, c.name AS category,
                       i.quantity, i.line_total AS amount
                FROM receipt_items i JOIN receipts r ON r.id = i.receipt_id
                LEFT JOIN categories c ON c.id = i.category_id
                WHERE %s
                ORDER BY r.purchase_date NULLS LAST, r.id, i.line_no""".formatted(CONFIRMED_IN_RANGE))
                .param("uid", uid).param("from", from).param("to", to)
                .query(ExportRow.class).stream()) {  // streamed: the export never sits in memory twice
            rows.forEach(sink);
        }
    }
}
