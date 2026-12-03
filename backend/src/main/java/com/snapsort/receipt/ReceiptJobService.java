package com.snapsort.receipt;

import com.snapsort.category.Classifier;
import com.snapsort.common.BadRequestException;
import com.snapsort.common.ConflictException;
import com.snapsort.config.AppProperties;
import com.snapsort.receipt.ReceiptJobRepository.Job;
import com.snapsort.receipt.ReceiptJobRepository.JobReceipt;
import com.snapsort.storage.ImageStorage;
import com.snapsort.storage.StorageException;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
class ReceiptJobService {

    private static final Logger log = LoggerFactory.getLogger(ReceiptJobService.class);
    private static final BigDecimal MONEY_LIMIT = new BigDecimal("99999999.995");
    private static final BigDecimal QUANTITY_LIMIT = new BigDecimal("9999999.9995");

    private final ReceiptJobRepository jobs;
    private final ReceiptRepository receipts;
    private final Classifier classifier;
    private final ImageStorage storage;
    private final ObjectMapper mapper;
    private final TransactionTemplate tx;
    private final AppProperties.ReceiptQueue config;

    ReceiptJobService(ReceiptJobRepository jobs,
                      ReceiptRepository receipts, Classifier classifier,
                      ImageStorage storage, ObjectMapper mapper, TransactionTemplate tx, AppProperties props) {
        this.jobs = jobs;
        this.receipts = receipts;
        this.classifier = classifier;
        this.storage = storage;
        this.mapper = mapper;
        this.tx = tx;
        this.config = props.receiptQueue();
    }

    Optional<ReceiptJobRepository.Claim> start(long jobId, int attempt) {
        return jobs.start(jobId, attempt, UUID.randomUUID(), config.leaseSeconds(),
                config.attemptTimeoutSeconds(), config.heartbeatSeconds());
    }

    void heartbeat(long jobId, UUID token) {
        if (!jobs.renew(jobId, token, config.leaseSeconds())) {
            throw staleClaim();
        }
    }

    @Transactional
    public void complete(long jobId, UUID token, ReceiptJobResult result) {
        var ref = jobs.lockReceipt(jobId).orElseThrow(ReceiptJobService::staleClaim);
        var job = jobs.lockJob(jobId).orElseThrow(ReceiptJobService::staleClaim);
        if ("COMPLETED".equals(job.status()) && token.equals(job.leaseToken())) {
            return;
        }
        requireActive(ref, job, token);
        validate(result);

        var extraction = result.receipt();
        receipts.saveExtraction(ref.id(), extraction, mapper.writeValueAsString(extraction), result.model(),
                result.totalsMatch(), result.extractionMs());
        receipts.deleteItems(ref.id());
        receipts.setEmbeddingMs(ref.id(), extraction.items().isEmpty() ? null : result.embeddingMs());
        for (int i = 0; i < extraction.items().size(); i++) {
            float[] vector = result.vectors().get(i);
            var prediction = classifier.classify(ref.userId(), vector);
            receipts.insertItem(ref.id(), i + 1, extraction.items().get(i), vector, result.embeddingModel(), prediction);
        }
        receipts.setStatus(ref.id(), ReceiptStatus.NEEDS_REVIEW, null);
        jobs.finish(jobId, "COMPLETED", null);
        log.info("Completed receipt job {} attempt {} with {} items, extraction {} ms, embedding {} ms",
                jobId, job.attempts(), extraction.items().size(), result.extractionMs(), result.embeddingMs());
    }

    @Transactional
    public void fail(long jobId, UUID token, boolean retryable, String error) {
        var ref = jobs.lockReceipt(jobId).orElseThrow(ReceiptJobService::staleClaim);
        var job = jobs.lockJob(jobId).orElseThrow(ReceiptJobService::staleClaim);
        requireActive(ref, job, token);
        retryOrFail(ref, job, retryable, error);
    }

    @Scheduled(fixedDelayString = "${snapsort.receipt-queue.recovery-interval-ms}")
    void recoverExpiredLeases() {
        for (long jobId : jobs.expiredIds()) {
            tx.executeWithoutResult(status -> {
                var ref = jobs.lockReceipt(jobId).orElse(null);
                if (ref == null) {
                    return;
                }
                jobs.lockJob(jobId).filter(job -> "RUNNING".equals(job.status()) && !job.leaseValid())
                        .ifPresent(job -> retryOrFail(ref, job, true,
                                "The receipt worker did not finish before its processing lease expired."));
            });
        }
    }

    @Scheduled(fixedDelay = 60_000)
    void reconcileUploads() {
        for (long receiptId : receipts.abandonedUploadIds()) {
            tx.executeWithoutResult(status -> receipts.lockPendingUpload(receiptId).ifPresent(userId -> {
                try {
                    storage.delete(ImageStorage.keyFor(userId, receiptId));
                    receipts.setStatus(receiptId, ReceiptStatus.FAILED,
                            "The original upload did not finish. Upload the photo again.");
                } catch (StorageException e) {
                    log.warn("Could not clean up abandoned upload {}", receiptId);
                }
            }));
        }
        var queue = jobs.summary();
        if (queue.depth() > 0) {
            log.info("Receipt queue depth {}, oldest queued job {} s", queue.depth(), queue.oldestQueuedSeconds());
        }
    }

    private void retryOrFail(JobReceipt ref, Job job, boolean retryable, String error) {
        String message = error == null || error.isBlank() ? "Could not read the receipt." : error.strip();
        if (message.length() > 500) {
            message = message.substring(0, 500);
        }
        if (ref.status() == ReceiptStatus.PROCESSING && retryable && job.attempts() < config.maxAttempts()) {
            int delay = Math.min(3600, config.backoffSeconds() * (1 << Math.min(job.attempts() - 1, 10)));
            jobs.requeue(job.id(), delay, message);
            log.info("Requeued receipt job {} after attempt {} with {} s backoff", job.id(), job.attempts(), delay);
            return;
        }
        jobs.finish(job.id(), "FAILED", message);
        if (ref.status() == ReceiptStatus.PROCESSING) {
            receipts.setStatus(ref.id(), ReceiptStatus.FAILED, message);
        }
        log.info("Failed receipt job {} after {} attempts", job.id(), job.attempts());
    }

    private static void requireActive(JobReceipt ref, Job job, UUID token) {
        if (ref.status() != ReceiptStatus.PROCESSING || !"RUNNING".equals(job.status())
                || !job.leaseValid() || !token.equals(job.leaseToken())) {
            throw staleClaim();
        }
    }

    private static ConflictException staleClaim() {
        return new ConflictException("This receipt job claim is no longer active");
    }

    private static void validate(ReceiptJobResult result) {
        if (result == null || result.receipt() == null || result.receipt().items() == null
                || result.vectors() == null || result.model() == null || result.model().isBlank()
                || result.embeddingModel() == null || result.embeddingModel().isBlank()
                || result.extractionMs() < 0 || result.embeddingMs() < 0) {
            throw new BadRequestException("Invalid receipt job result");
        }
        var receipt = result.receipt();
        var items = receipt.items();
        if (items.size() > 512 || result.vectors().size() != items.size()) {
            throw new BadRequestException("Expected one embedding for each receipt item");
        }
        validateAmount(receipt.subtotal(), MONEY_LIMIT);
        validateAmount(receipt.tax(), MONEY_LIMIT);
        validateAmount(receipt.total(), MONEY_LIMIT);
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            if (item == null) {
                throw new BadRequestException("Receipt items must be objects");
            }
            validateAmount(item.quantity(), QUANTITY_LIMIT);
            validateAmount(item.unitPrice(), MONEY_LIMIT);
            validateAmount(item.lineTotal(), MONEY_LIMIT);
            float[] vector = result.vectors().get(i);
            if (vector == null || vector.length != 1024) {
                throw new BadRequestException("Each receipt item must have a 1024-dimensional embedding");
            }
            for (float component : vector) {
                if (!Float.isFinite(component)) {
                    throw new BadRequestException("Receipt embeddings must contain finite numbers");
                }
            }
        }
    }

    private static void validateAmount(BigDecimal value, BigDecimal limit) {
        if (value != null && value.abs().compareTo(limit) >= 0) {
            throw new BadRequestException("A receipt amount is outside the supported range");
        }
    }
}
