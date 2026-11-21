package com.snapsort.receipt;

import com.snapsort.category.Classifier;
import com.snapsort.config.AsyncConfig;
import com.snapsort.model.EmbedResponse;
import com.snapsort.model.ExtractResponse.Item;
import com.snapsort.model.ModelServiceClient;
import com.snapsort.storage.ImageStorage;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Steps 2 and 3 of the receipt lifecycle, run in the background so the upload returns right away:
 * read the receipt (/extract), embed each item (/embed), then pick each item's category.
 *
 * <p>The slow model calls happen outside any transaction; all database writes then happen in one
 * transaction, so a receipt is never left half-saved.
 */
@Component
public class ReceiptProcessor {

    private static final Logger log = LoggerFactory.getLogger(ReceiptProcessor.class);
    private static final int MAX_ERROR_LENGTH = 500;

    private final ReceiptRepository receipts;
    private final ImageStorage storage;
    private final ModelServiceClient models;
    private final Classifier classifier;
    private final TransactionTemplate tx;

    public ReceiptProcessor(ReceiptRepository receipts, ImageStorage storage, ModelServiceClient models,
                            Classifier classifier, TransactionTemplate tx) {
        this.receipts = receipts;
        this.storage = storage;
        this.models = models;
        this.classifier = classifier;
        this.tx = tx;
    }

    /** The caller must have set the receipt to PROCESSING already. */
    @Async(AsyncConfig.RECEIPT_EXECUTOR)
    public void process(long receiptId) {
        var ref = receipts.processingRef(receiptId).orElse(null);
        if (ref == null || ref.status() != ReceiptStatus.PROCESSING) {
            log.info("Receipt {} is gone or no longer PROCESSING, skipping", receiptId);
            return;
        }
        long started = System.nanoTime();
        try {
            var extracted = models.extract(storage.load(ref.imageKey()), "receipt");
            var receipt = extracted.receipt();
            List<Item> items = receipt.itemsOrEmpty();
            EmbedResponse emb = items.isEmpty() ? null
                    : models.embed(items.stream().map(Item::textForEmbedding).toList());

            tx.executeWithoutResult(status -> {
                receipts.saveExtraction(receiptId, receipt, extracted.receiptJson(), extracted.model(),
                        extracted.totalsMatch(), extracted.extractionMs());
                receipts.deleteItems(receiptId);  // makes a retry safe
                if (emb != null) {
                    receipts.setEmbeddingMs(receiptId, emb.embeddingMs());
                    for (int i = 0; i < items.size(); i++) {
                        float[] vec = emb.vectors().get(i);
                        var prediction = classifier.classify(ref.userId(), vec);
                        receipts.insertItem(receiptId, i + 1, items.get(i), vec, emb.model(), prediction);
                    }
                }
                receipts.setStatus(receiptId, ReceiptStatus.NEEDS_REVIEW, null);
            });
            log.info("Receipt {} read: {} items in {} ms", receiptId, items.size(),
                    (System.nanoTime() - started) / 1_000_000);
        } catch (Exception e) {
            log.warn("Receipt {} failed", receiptId, e);
            receipts.setStatus(receiptId, ReceiptStatus.FAILED, errorMessage(e));
        }
    }

    static String errorMessage(Exception e) {
        String msg = e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage();
        return msg.length() > MAX_ERROR_LENGTH ? msg.substring(0, MAX_ERROR_LENGTH) : msg;
    }
}
