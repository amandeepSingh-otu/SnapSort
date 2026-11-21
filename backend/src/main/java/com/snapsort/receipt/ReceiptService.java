package com.snapsort.receipt;

import com.snapsort.category.CategoryService;
import com.snapsort.common.BadRequestException;
import com.snapsort.common.ConflictException;
import com.snapsort.common.NotFoundException;
import com.snapsort.config.AppProperties;
import com.snapsort.receipt.ReceiptDtos.EditItem;
import com.snapsort.receipt.ReceiptDtos.EditReceipt;
import com.snapsort.receipt.ReceiptDtos.ReceiptDetail;
import com.snapsort.receipt.ReceiptDtos.ReceiptView;
import com.snapsort.storage.ImageStorage;
import com.snapsort.storage.ImageType;
import com.snapsort.storage.StorageException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReceiptService {

    private static final Logger log = LoggerFactory.getLogger(ReceiptService.class);

    public record Image(byte[] bytes, ImageType type) {
    }

    private final ReceiptRepository receipts;
    private final CategoryService categories;
    private final ImageStorage storage;
    private final ReceiptProcessor processor;
    private final double similarityThreshold;

    public ReceiptService(ReceiptRepository receipts, CategoryService categories, ImageStorage storage,
                          ReceiptProcessor processor, AppProperties props) {
        this.receipts = receipts;
        this.categories = categories;
        this.storage = storage;
        this.processor = processor;
        this.similarityThreshold = props.classification().similarityThreshold();
    }

    /**
     * Step 1: save the photo, create the row, start processing in the background, return at once.
     * Deliberately not one transaction: the background job must be able to see the committed row.
     */
    public long upload(long userId, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new BadRequestException("The file is empty");
        }
        if (ImageType.detect(bytes).isEmpty()) {
            throw new BadRequestException("Please upload a JPEG, PNG or WebP photo");
        }
        long id = receipts.create(userId);
        String key = ImageStorage.keyFor(userId, id);
        try {
            storage.save(key, bytes);
        } catch (StorageException e) {
            receipts.delete(userId, id);
            throw e;
        }
        receipts.startProcessing(id, key);
        processor.process(id);
        return id;
    }

    public List<ReceiptView> list(long userId) {
        return receipts.list(userId);
    }

    @Transactional(readOnly = true)
    public ReceiptDetail get(long userId, long id) {
        var r = receipts.find(userId, id).orElseThrow(() -> new NotFoundException("Receipt", id));
        return new ReceiptDetail(r, receipts.items(id), similarityThreshold);
    }

    public Image image(long userId, long id) {
        String key = receipts.imageKey(userId, id).orElseThrow(() -> new NotFoundException("Receipt", id));
        byte[] bytes = storage.load(key);
        return new Image(bytes, ImageType.detect(bytes).orElse(ImageType.JPEG));
    }

    @Transactional
    public void edit(long userId, long id, EditReceipt body) {
        if (!receipts.updateFields(userId, id, body)) {
            throw new NotFoundException("Receipt", id);
        }
        receipts.recomputeTotalsMatch(id);
    }

    @Transactional
    public void confirm(long userId, long id) {
        if (receipts.confirm(userId, id) == 0) {
            receipts.find(userId, id).orElseThrow(() -> new NotFoundException("Receipt", id));
            throw new ConflictException("Only a receipt that is waiting for review can be confirmed");
        }
    }

    /** Re-reads a FAILED (or not yet confirmed) receipt from its saved photo, without re-uploading. */
    public void retry(long userId, long id) {
        if (!receipts.markReprocessing(userId, id)) {
            var r = receipts.find(userId, id).orElseThrow(() -> new NotFoundException("Receipt", id));
            throw new ConflictException("A receipt that is " + r.status() + " can't be re-read");
        }
        processor.process(id);
    }

    public void delete(long userId, long id) {
        String key = receipts.delete(userId, id).orElseThrow(() -> new NotFoundException("Receipt", id));
        if (!key.isEmpty()) {
            try {
                storage.delete(key);
            } catch (StorageException e) {
                log.warn("Receipt {} deleted but its photo could not be removed", id, e);
            }
        }
    }

    /** Fixing a category also saves the item as a new example for that category: the "learning" step. */
    @Transactional
    public void editItem(long userId, long itemId, EditItem body) {
        long receiptId = receipts.receiptOfItem(userId, itemId)
                .orElseThrow(() -> new NotFoundException("Item", itemId));
        if (body.normalizedName() != null || body.lineTotal() != null) {
            receipts.updateItemText(itemId, body.normalizedName() == null ? null : body.normalizedName().trim(),
                    body.lineTotal());
            if (body.lineTotal() != null) {
                receipts.recomputeTotalsMatch(receiptId);
            }
        }
        if (body.categoryId() != null) {
            long cid = body.categoryId();
            categories.requireOwned(userId, cid);
            receipts.setItemCategory(itemId, cid);
            receipts.replaceCorrectionExample(userId, itemId, cid);
        }
    }
}
