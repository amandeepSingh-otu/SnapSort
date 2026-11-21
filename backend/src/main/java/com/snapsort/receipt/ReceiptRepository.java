package com.snapsort.receipt;

import com.pgvector.PGvector;
import com.snapsort.category.Classifier.Prediction;
import com.snapsort.model.ExtractResponse.Item;
import com.snapsort.model.ExtractResponse.Receipt;
import com.snapsort.receipt.ReceiptDtos.EditReceipt;
import com.snapsort.receipt.ReceiptDtos.ItemView;
import com.snapsort.receipt.ReceiptDtos.ReceiptView;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Receipt and item rows. Every read and write that comes from a request is filtered by user_id. */
@Repository
public class ReceiptRepository {

    /** Just what the background job needs to (re-)process a receipt. */
    public record ProcessingRef(long id, long userId, String imageKey, ReceiptStatus status) {
    }

    private static final String VIEW_COLUMNS = """
            r.id, r.status, r.merchant_name, r.purchase_date, r.currency, r.subtotal, r.tax, r.total,
            r.totals_match, r.extraction_ms, r.embedding_ms, r.error_message, r.extraction_model,
            r.created_at, r.confirmed_at,
            (SELECT COUNT(*)::int FROM receipt_items i WHERE i.receipt_id = r.id) AS item_count,
            (SELECT COUNT(*)::int FROM receipt_items i WHERE i.receipt_id = r.id AND i.needs_review) AS review_count
            """;

    private final JdbcClient jdbc;

    public ReceiptRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ---- receipts -------------------------------------------------------------------------------

    public long create(long userId) {
        return jdbc.sql("INSERT INTO receipts (user_id, image_key) VALUES (:uid, '') RETURNING id")
                .param("uid", userId).query(Long.class).single();
    }

    public void startProcessing(long id, String imageKey) {
        jdbc.sql("""
                UPDATE receipts SET image_key = :key, status = 'PROCESSING', error_message = NULL
                WHERE id = :id""")
                .param("key", imageKey).param("id", id).update();
    }

    /** Moves a receipt to PROCESSING only if it's in a state that allows it. Returns false otherwise. */
    public boolean markReprocessing(long userId, long id) {
        return jdbc.sql("""
                UPDATE receipts SET status = 'PROCESSING', error_message = NULL, confirmed_at = NULL
                WHERE id = :id AND user_id = :uid AND status IN ('FAILED', 'NEEDS_REVIEW')""")
                .param("id", id).param("uid", userId).update() > 0;
    }

    public void setStatus(long id, ReceiptStatus status, String error) {
        jdbc.sql("UPDATE receipts SET status = :status, error_message = :error WHERE id = :id")
                .param("status", status.name()).param("error", error).param("id", id).update();
    }

    /** After a crash or restart, receipts that were mid-way can't finish: mark them failed so they can be retried. */
    public int failInterrupted() {
        return jdbc.sql("""
                UPDATE receipts SET status = 'FAILED',
                       error_message = 'Processing was interrupted by a server restart. Retry it.'
                WHERE status IN ('UPLOADED', 'PROCESSING')""").update();
    }

    public void saveExtraction(long id, Receipt r, String json, String model, Boolean totalsMatch, int ms) {
        jdbc.sql("""
                UPDATE receipts SET merchant_name = :merchant, purchase_date = :date,
                       currency = COALESCE(:currency, currency),
                       subtotal = :subtotal, tax = :tax, total = :total, extraction_json = CAST(:json AS jsonb),
                       extraction_model = :model, totals_match = :tm, extraction_ms = :ms
                WHERE id = :id""")
                .param("merchant", r.merchant()).param("date", parseDate(r.date()))
                .param("currency", normalizeCurrency(r.currency())).param("subtotal", r.subtotal())
                .param("tax", r.tax()).param("total", r.total()).param("json", json).param("model", model)
                .param("tm", totalsMatch).param("ms", ms).param("id", id).update();
    }

    public void setEmbeddingMs(long id, int ms) {
        jdbc.sql("UPDATE receipts SET embedding_ms = :ms WHERE id = :id").param("ms", ms).param("id", id).update();
    }

    public List<ReceiptView> list(long userId) {
        return jdbc.sql("SELECT " + VIEW_COLUMNS + " FROM receipts r WHERE r.user_id = :uid ORDER BY r.created_at DESC, r.id DESC")
                .param("uid", userId).query(ReceiptView.class).list();
    }

    public Optional<ReceiptView> find(long userId, long id) {
        return jdbc.sql("SELECT " + VIEW_COLUMNS + " FROM receipts r WHERE r.user_id = :uid AND r.id = :id")
                .param("uid", userId).param("id", id).query(ReceiptView.class).optional();
    }

    public Optional<ProcessingRef> processingRef(long id) {
        return jdbc.sql("SELECT id, user_id, image_key, status FROM receipts WHERE id = :id")
                .param("id", id).query(ProcessingRef.class).optional();
    }

    public Optional<String> imageKey(long userId, long id) {
        return jdbc.sql("SELECT image_key FROM receipts WHERE id = :id AND user_id = :uid AND image_key <> ''")
                .param("id", id).param("uid", userId).query(String.class).optional();
    }

    /** Only the fields that were sent change (PATCH). */
    public boolean updateFields(long userId, long id, EditReceipt e) {
        return jdbc.sql("""
                UPDATE receipts SET merchant_name = COALESCE(:merchant, merchant_name),
                       purchase_date = COALESCE(CAST(:date AS date), purchase_date),
                       subtotal = COALESCE(:subtotal, subtotal), tax = COALESCE(:tax, tax),
                       total = COALESCE(:total, total)
                WHERE id = :id AND user_id = :uid""")
                .param("merchant", e.merchant() == null ? null : e.merchant().trim())
                .param("date", e.date()).param("subtotal", e.subtotal())
                .param("tax", e.tax()).param("total", e.total()).param("id", id).param("uid", userId)
                .update() > 0;
    }

    /**
     * Re-checks the totals after a manual edit, with the same rule as model-service/parsing.py totals_match:
     * if a subtotal is known, items = subtotal AND subtotal + tax = total (when a total is known);
     * else items + tax = total. All within 5 cents.
     */
    public void recomputeTotalsMatch(long id) {
        jdbc.sql("""
                UPDATE receipts r SET totals_match = CASE
                    WHEN s.items IS NULL THEN NULL
                    WHEN r.subtotal IS NOT NULL THEN abs(s.items - r.subtotal) <= 0.05
                         AND (r.total IS NULL OR abs(r.subtotal + COALESCE(r.tax, 0) - r.total) <= 0.05)
                    WHEN r.total IS NOT NULL THEN abs(s.items + COALESCE(r.tax, 0) - r.total) <= 0.05
                    ELSE NULL END
                FROM (SELECT SUM(line_total) AS items FROM receipt_items WHERE receipt_id = :id) s
                WHERE r.id = :id""").param("id", id).update();
    }

    public int confirm(long userId, long id) {
        return jdbc.sql("""
                UPDATE receipts SET status = 'CONFIRMED', confirmed_at = now()
                WHERE id = :id AND user_id = :uid AND status = 'NEEDS_REVIEW'""")
                .param("id", id).param("uid", userId).update();
    }

    /** Returns the image key of the deleted receipt so the photo can be removed too. */
    public Optional<String> delete(long userId, long id) {
        return jdbc.sql("DELETE FROM receipts WHERE id = :id AND user_id = :uid RETURNING image_key")
                .param("id", id).param("uid", userId).query(String.class).optional();
    }

    // ---- items ----------------------------------------------------------------------------------

    public void deleteItems(long receiptId) {
        jdbc.sql("DELETE FROM receipt_items WHERE receipt_id = :id").param("id", receiptId).update();
    }

    public void insertItem(long receiptId, int lineNo, Item it, float[] embedding, String model, Prediction p) {
        jdbc.sql("""
                INSERT INTO receipt_items (receipt_id, line_no, raw_text, normalized_name, quantity, unit_price,
                       line_total, embedding, embedding_model, predicted_category_id, similarity,
                       example_count_at_prediction, category_id, needs_review)
                VALUES (:rid, :line, :raw, :norm, COALESCE(:qty, 1), :unit, COALESCE(:total, 0),
                       :emb, :model, :pred, :sim, :count, :pred, :review)""")
                .param("rid", receiptId).param("line", lineNo)
                .param("raw", it.rawText() == null || it.rawText().isBlank() ? "(unreadable)" : it.rawText())
                .param("norm", it.normalizedName()).param("qty", it.quantity()).param("unit", it.unitPrice())
                .param("total", it.lineTotal())
                .param("emb", embedding == null ? null : new PGvector(embedding)).param("model", model)
                .param("pred", p.categoryId()).param("sim", p.similarity())
                .param("count", p.exampleCount()).param("review", p.needsReview())
                .update();
    }

    public List<ItemView> items(long receiptId) {
        return jdbc.sql("""
                SELECT i.id, i.line_no, i.raw_text, i.normalized_name, i.quantity, i.unit_price, i.line_total,
                       i.predicted_category_id, i.similarity, i.category_id, c.name AS category_name,
                       c.color AS category_color, i.needs_review
                FROM receipt_items i LEFT JOIN categories c ON c.id = i.category_id
                WHERE i.receipt_id = :rid ORDER BY i.line_no""")
                .param("rid", receiptId).query(ItemView.class).list();
    }

    /** The receipt an item belongs to, if the item is this user's. */
    public Optional<Long> receiptOfItem(long userId, long itemId) {
        return jdbc.sql("""
                SELECT i.receipt_id FROM receipt_items i JOIN receipts r ON r.id = i.receipt_id
                WHERE i.id = :item AND r.user_id = :uid""")
                .param("item", itemId).param("uid", userId).query(Long.class).optional();
    }

    public void setItemCategory(long itemId, long categoryId) {
        jdbc.sql("UPDATE receipt_items SET category_id = :cid, needs_review = false WHERE id = :item")
                .param("cid", categoryId).param("item", itemId).update();
    }

    /**
     * The correction becomes a new example, reusing the item's stored embedding (no model call).
     * An earlier correction of the same item is replaced, so changing your mind doesn't leave a wrong example.
     */
    public void replaceCorrectionExample(long userId, long itemId, long categoryId) {
        jdbc.sql("DELETE FROM category_examples WHERE item_id = :item AND user_id = :uid AND source = 'CORRECTION'")
                .param("item", itemId).param("uid", userId).update();
        jdbc.sql("""
                INSERT INTO category_examples (user_id, category_id, phrase, embedding, embedding_model, source, item_id)
                SELECT :uid, :cid, COALESCE(i.normalized_name, i.raw_text), i.embedding, i.embedding_model,
                       'CORRECTION', i.id
                FROM receipt_items i WHERE i.id = :item AND i.embedding IS NOT NULL""")
                .param("uid", userId).param("cid", categoryId).param("item", itemId).update();
    }

    public void updateItemText(long itemId, String normalizedName, BigDecimal lineTotal) {
        jdbc.sql("""
                UPDATE receipt_items SET normalized_name = COALESCE(:norm, normalized_name),
                       line_total = COALESCE(:total, line_total)
                WHERE id = :item""")
                .param("norm", normalizedName).param("total", lineTotal).param("item", itemId).update();
    }

    // ---- helpers --------------------------------------------------------------------------------

    static LocalDate parseDate(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(s.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** receipts.currency is CHAR(3): anything that isn't a 3-letter code falls back to the column default. */
    static String normalizeCurrency(String s) {
        if (s == null) {
            return null;
        }
        String c = s.trim().toUpperCase();
        return c.matches("[A-Z]{3}") ? c : null;
    }
}
